package com.opstalk.agent.tools;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.opstalk.agent.action.ActionCard;
import com.opstalk.agent.action.ActionItem;
import com.opstalk.agent.action.Basis;
import com.opstalk.agent.action.Proposal;
import com.opstalk.agent.action.Proposal.Excluded;
import com.opstalk.agent.action.Proposal.NotProposed;
import com.opstalk.agent.action.Proposal.Proposed;
import com.opstalk.agent.action.ProposalService;
import com.opstalk.agent.action.ProposalService.OrderLine;
import com.opstalk.agent.action.ProposalService.Proposer;
import com.opstalk.agent.chat.ChatStreamSink;
import com.opstalk.agent.chat.ToolContextKeys;
import com.opstalk.agent.client.CustomerView;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/**
 * 제안 도구 (docs/08 7.1). <b>실행하지 않습니다.</b> 원본을 다시 확인해 확인 카드를 저장하고 화면에 보낸 뒤, LLM 에는 요약만 돌려줍니다. 운영자가
 * 카드에서 확인해야 실행됩니다 (22b).
 */
@Component
@RequiredArgsConstructor
public class ProposalTools implements AgentTools {

    static final String LABEL = "확인 카드 준비 중";

    private static final String BASIS =
            "근거로 삼은 정책 문서 출처. search_policy 결과의 title 과 section 을 넣는다. 정책을 찾아보지 않았으면 비운다.";

    private static final String INSTRUCTION =
            "화면에 확인 카드를 띄웠다. 아직 실행되지 않았다. 사용자가 카드에서 확인을 눌러야 실행된다. "
                    + "카드 내용을 짧게 요약하고 \"아래 내용으로 진행할까요?\"라고 묻는다. 제외된 대상이 있으면 이유를 알린다.";

    private final ProposalService proposals;

    /** propose_order 의 품목 한 줄 */
    public record OrderLineParam(
            @JsonPropertyDescription("품목 코드, 예: A-100") String sku,
            @JsonPropertyDescription("수량 (1 이상)") Integer qty) {}

    /** 카드를 만들었을 때 LLM 에 돌려주는 요약 */
    public record ProposalSummary(
            String status,
            UUID actionId,
            String preview,
            List<String> items,
            List<Excluded> excluded,
            String instruction) {}

    /** 카드를 만들지 않았을 때. LLM 이 이유를 설명하거나 되묻게 함 */
    public record NotProposedResult(
            boolean proposed,
            String reason,
            List<Excluded> excluded,
            List<CustomerView> candidates) {}

    @Tool(
            name = "propose_order",
            description =
                    """
                    거래처의 주문 등록을 운영자에게 제안한다. 이 도구는 실행하지 않는다.
                    화면에 확인 카드가 표시되고, 운영자가 확인해야 등록된다.
                    거래처·품목·수량이 모두 분명할 때만 부른다. 품목이 여러 개면 items 에 모두 넣는다.\
                    """)
    public Object proposeOrder(
            @ToolParam(description = "거래처 이름, 예: OO상사") String customerName,
            @ToolParam(description = "주문할 품목과 수량") List<OrderLineParam> items,
            @ToolParam(required = false, description = BASIS) List<Basis> basis,
            ToolContext ctx) {
        return propose(
                ctx,
                "propose_order",
                p ->
                        proposals.proposeOrder(
                                p,
                                customerName,
                                items == null
                                        ? List.of()
                                        : items.stream()
                                                .filter(Objects::nonNull)
                                                .map(i -> new OrderLine(i.sku(), i.qty()))
                                                .toList(),
                                basis));
    }

    @Tool(
            name = "propose_receive",
            description =
                    """
                    품목 입고를 운영자에게 제안한다. 이 도구는 실행하지 않는다.
                    화면에 확인 카드가 표시되고, 운영자가 확인해야 입고된다.\
                    """)
    public Object proposeReceive(
            @ToolParam(description = "품목 코드, 예: A-100") String sku,
            @ToolParam(description = "입고 수량 (1 이상)") Integer qty,
            @ToolParam(required = false, description = "입고 메모 (200자까지)") String memo,
            @ToolParam(required = false, description = BASIS) List<Basis> basis,
            ToolContext ctx) {
        return propose(
                ctx, "propose_receive", p -> proposals.proposeReceive(p, sku, qty, memo, basis));
    }

    @Tool(
            name = "propose_retry",
            description =
                    """
                    재고 부족으로 보류(STOCK_SHORT)된 주문들의 재처리를 운영자에게 제안한다.
                    이 도구는 실행하지 않는다. 화면에 확인 카드가 표시되고, 운영자가 확인해야 실행된다.
                    정책상 우선순위가 있으면 그 순서대로 orderIds 를 넣는다. 보류가 아닌 주문은 카드에서 빠진다.\
                    """)
    public Object proposeRetry(
            @ToolParam(description = "재처리할 주문 번호 (처리할 순서대로)") List<Long> orderIds,
            @ToolParam(required = false, description = BASIS) List<Basis> basis,
            ToolContext ctx) {
        return propose(ctx, "propose_retry", p -> proposals.proposeRetry(p, orderIds, basis));
    }

    @Tool(
            name = "propose_ship",
            description =
                    """
                    확정(CONFIRMED)된 주문들의 출고를 운영자에게 제안한다. 이 도구는 실행하지 않는다.
                    화면에 확인 카드가 표시되고, 운영자가 확인해야 출고된다. 확정이 아닌 주문은 카드에서 빠진다.\
                    """)
    public Object proposeShip(
            @ToolParam(description = "출고할 주문 번호") List<Long> orderIds,
            @ToolParam(required = false, description = BASIS) List<Basis> basis,
            ToolContext ctx) {
        return propose(ctx, "propose_ship", p -> proposals.proposeShip(p, orderIds, basis));
    }

    @Tool(
            name = "propose_cancel",
            description =
                    """
                    주문 취소를 운영자에게 제안한다. 이 도구는 실행하지 않는다.
                    화면에 확인 카드가 표시되고, 운영자가 확인해야 취소된다.
                    처리 중·보류·확정 주문만 취소할 수 있고, 출고 완료 등은 카드에서 빠진다.\
                    """)
    public Object proposeCancel(
            @ToolParam(description = "취소할 주문 번호") List<Long> orderIds,
            @ToolParam(required = false, description = "취소 사유 메모 (200자까지)") String memo,
            @ToolParam(required = false, description = BASIS) List<Basis> basis,
            ToolContext ctx) {
        return propose(
                ctx, "propose_cancel", p -> proposals.proposeCancel(p, orderIds, memo, basis));
    }

    private Object propose(ToolContext ctx, String name, Function<Proposer, Proposal> body) {
        return ToolCalls.run(
                ctx,
                name,
                LABEL,
                () -> {
                    Proposer proposer = proposer(ctx);
                    if (proposer == null) {
                        return new ToolResults.Failure("대화 정보가 없어 제안할 수 없습니다.");
                    }
                    return switch (body.apply(proposer)) {
                        case Proposed p -> {
                            ActionCard card = p.action().toCard();
                            ChatStreamSink.from(ctx).action(card);
                            yield summary(card, p.excluded());
                        }
                        case NotProposed n ->
                                new NotProposedResult(
                                        false, n.reason(), n.excluded(), n.candidates());
                    };
                });
    }

    private static ProposalSummary summary(ActionCard card, List<Excluded> excluded) {
        List<String> items = card.items().stream().map(ProposalTools::describe).toList();
        return new ProposalSummary(
                "WAITING_FOR_CONFIRMATION",
                card.actionId(),
                card.preview(),
                items,
                excluded,
                INSTRUCTION);
    }

    private static String describe(ActionItem item) {
        return item.warning() == null
                ? item.displayText()
                : item.displayText() + " (주의: " + item.warning() + ")";
    }

    private static Proposer proposer(ToolContext ctx) {
        Object conversationId = ctx.getContext().get(ToolContextKeys.CONVERSATION_ID);
        Object operatorId = ctx.getContext().get(ToolContextKeys.OPERATOR_ID);
        if (conversationId == null || !(operatorId instanceof Number op)) {
            return null;
        }
        UUID id =
                conversationId instanceof UUID uuid
                        ? uuid
                        : UUID.fromString(conversationId.toString());
        return new Proposer(id, op.longValue());
    }
}
