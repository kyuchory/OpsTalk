package com.opstalk.agent.action;

import com.opstalk.agent.action.Proposal.NotProposed;
import com.opstalk.agent.action.Proposal.Proposed;
import com.opstalk.agent.action.ProposalService.Proposer;
import com.opstalk.agent.client.StockClient;
import com.opstalk.agent.client.StockView;
import com.opstalk.agent.config.ActionProperties;
import com.opstalk.agent.config.FollowUpProperties;
import com.opstalk.agent.config.PolicyProperties;
import com.opstalk.agent.conversation.ConversationService;
import com.opstalk.agent.rag.PolicyIngestor;
import com.opstalk.agent.readmodel.ReadModelQueries;
import com.opstalk.agent.readmodel.StockShortOrderRow;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * 후속 제안: 입고(RECEIVE)가 끝나면 그 품목의 보류 주문 재처리 카드를 만듭니다 (docs/08 7.3, docs/05 3장).
 *
 * <ol>
 *   <li>readModel 에서 같은 품목의 STOCK_SHORT 주문을 정책 순서(우선 거래처 → 접수 순)로 조회. 프로젝터 반영 전이어도 보류 주문은 이미
 *       STOCK_SHORT
 *   <li>정책 검색 (재처리 우선순위) → 카드 근거
 *   <li>재고 서비스의 지금 가용 재고 안에서 순서대로 담음. 전량을 채울 수 없는 주문은 건너뜀 (정책 3항 "부분 처리 없음")
 *   <li>{@link ProposalService#proposeRetry} 로 카드 저장 (주문 서비스로 상태를 다시 확인, 경고 계산)
 *   <li>LLM 이 안내 문장을 씀 ({@link FollowUpWriter}, 실패하면 정해 둔 문장)
 *   <li>대화에 SYSTEM_EVENT + 안내(카드) 저장 → 새로고침해도 남음
 * </ol>
 *
 * <p><b>어떤 실패도 확인 응답을 실패시키지 않습니다</b>(입고는 이미 끝남). 저장은 새 트랜잭션(REQUIRES_NEW)이라 여기서 난 예외가 바깥 확인
 * 트랜잭션(멱등성 기록)을 롤백 전용으로 만들지 않습니다.
 *
 * <p>주문 선택은 코드가 하고 LLM 은 문장만 씁니다. LLM 이 주문 번호·수량을 고르면 틀릴 수 있고, 확인 응답이 LLM 도구 호출 반복만큼 늦어지기 때문입니다.
 */
@Slf4j
@Component
public class FollowUpProposer {

    private final ReadModelQueries readModel;
    private final StockClient stockClient;
    private final ProposalService proposals;
    private final PendingActionRepository actions;
    private final ConversationService conversations;
    private final FollowUpWriter writer;
    private final VectorStore vectorStore;
    private final PolicyProperties policyProperties;
    private final FollowUpProperties properties;
    private final ActionProperties actionProperties;
    private final TransactionTemplate tx;

    /** 바깥 확인 트랜잭션을 잠시 떼어 놓음 (조회 SQL 실패가 바깥 트랜잭션을 망가뜨리지 않게) */
    private final TransactionTemplate detached;

    public FollowUpProposer(
            ReadModelQueries readModel,
            StockClient stockClient,
            ProposalService proposals,
            PendingActionRepository actions,
            ConversationService conversations,
            FollowUpWriter writer,
            VectorStore vectorStore,
            PolicyProperties policyProperties,
            FollowUpProperties properties,
            ActionProperties actionProperties,
            PlatformTransactionManager transactionManager) {
        this.readModel = readModel;
        this.stockClient = stockClient;
        this.proposals = proposals;
        this.actions = actions;
        this.conversations = conversations;
        this.writer = writer;
        this.vectorStore = vectorStore;
        this.policyProperties = policyProperties;
        this.properties = properties;
        this.actionProperties = actionProperties;
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.detached = new TransactionTemplate(transactionManager);
        this.detached.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
    }

    /** 고른 주문과 건너뛴 주문 */
    record Selection(List<StockShortOrderRow> chosen, List<StockShortOrderRow> skipped) {}

    /**
     * 실행 결과에 붙일 후속 제안. 입고가 아니거나, 처리할 수 있는 보류 주문이 없거나, 실패하면 null.
     *
     * @param plan 이번에 실행한 항목 (실패 재시도면 실패했던 항목만)
     */
    public FollowUp propose(ExecutionPlan plan, ActionResult result) {
        if (!properties.enabled() || plan.actionType() != ActionType.RECEIVE) {
            return null;
        }
        Map<String, Integer> received = received(plan, result);
        if (received.isEmpty()) {
            return null;
        }
        try {
            return detached.execute(s -> proposeFor(plan, received));
        } catch (RuntimeException e) {
            log.warn("후속 제안 실패 actionId={} (확인 결과는 그대로)", plan.actionId(), e);
            return null;
        }
    }

    private FollowUp proposeFor(ExecutionPlan plan, Map<String, Integer> received) {
        List<StockShortOrderRow> chosen = new ArrayList<>();
        List<StockShortOrderRow> skipped = new ArrayList<>();
        for (String sku : received.keySet()) {
            List<StockShortOrderRow> waiting =
                    readModel.findStockShortOrders(sku, actionProperties.maxItems());
            if (waiting.isEmpty()) {
                continue;
            }
            // 가용 재고는 원본(재고 서비스). readModel 은 입고가 아직 반영되지 않았을 수 있음
            Optional<StockView> stock = stockClient.get(sku);
            if (stock.isEmpty()) {
                continue;
            }
            Selection s = select(waiting, stock.get().available());
            chosen.addAll(s.chosen());
            skipped.addAll(s.skipped());
        }
        if (chosen.isEmpty()) {
            log.info(
                    "후속 제안 없음 actionId={} skus={} skipped={}",
                    plan.actionId(),
                    received.keySet(),
                    skipped.size());
            return null;
        }

        Optional<Document> policy = searchPolicy();
        List<Basis> basis =
                policy.map(
                                d ->
                                        List.of(
                                                new Basis(
                                                        meta(d, PolicyIngestor.TITLE),
                                                        meta(d, PolicyIngestor.SECTION))))
                        .orElse(List.of());

        UUID conversationId =
                actions.findById(plan.actionId())
                        .map(PendingAction::getConversationId)
                        .orElseThrow(() -> new ActionNotFoundException(plan.actionId()));
        Proposal proposal =
                tx.execute(
                        s ->
                                proposals.proposeRetry(
                                        new Proposer(conversationId, plan.operatorId()),
                                        chosen.stream().map(StockShortOrderRow::orderId).toList(),
                                        basis));
        if (!(proposal instanceof Proposed proposed)) {
            log.info(
                    "후속 제안 카드 없음 actionId={} reason={}",
                    plan.actionId(),
                    ((NotProposed) proposal).reason());
            return null;
        }
        ActionCard card = proposed.action().toCard();

        String event = event(received, chosen.size() + skipped.size());
        String message =
                writer.write(
                        new FollowUpWriter.Facts(
                                describe(received),
                                card.items().stream().map(FollowUpProposer::describe).toList(),
                                skipped.stream().map(FollowUpProposer::describeSkipped).toList(),
                                policy.map(d -> meta(d, PolicyIngestor.TITLE)).orElse(null),
                                policy.map(Document::getText).orElse(null)));
        tx.executeWithoutResult(
                s -> conversations.saveFollowUp(conversationId, event, message, card.actionId()));
        log.info(
                "후속 제안 actionId={} followUpActionId={} items={} skipped={}",
                plan.actionId(),
                card.actionId(),
                card.items().size(),
                skipped.size());
        return new FollowUp(message, card);
    }

    /** 정책 순서대로 가용 재고 안에서 전량을 채울 수 있는 주문만 (부분 처리 없음, 정책 3항) */
    static Selection select(List<StockShortOrderRow> waiting, int available) {
        List<StockShortOrderRow> chosen = new ArrayList<>();
        List<StockShortOrderRow> skipped = new ArrayList<>();
        int remaining = available;
        for (StockShortOrderRow o : waiting) {
            if (o.quantity() <= remaining) {
                chosen.add(o);
                remaining -= o.quantity();
            } else {
                skipped.add(o);
            }
        }
        return new Selection(chosen, skipped);
    }

    /** 이번에 입고된 품목 → 수량 (성공한 항목만) */
    private static Map<String, Integer> received(ExecutionPlan plan, ActionResult result) {
        Set<Integer> done =
                result.items().stream()
                        .filter(i -> i.status() == ItemStatus.DONE)
                        .map(ActionResult.Item::itemNo)
                        .collect(Collectors.toSet());
        Map<String, Integer> received = new LinkedHashMap<>();
        for (ItemRun item : plan.items()) {
            ItemParams p = item.params();
            if (done.contains(item.itemNo()) && p.sku() != null && p.qty() != null) {
                received.merge(p.sku(), p.qty(), Integer::sum);
            }
        }
        return received;
    }

    /** 정책 근거. 임베딩 API 가 안 되면 근거 없이 진행 */
    Optional<Document> searchPolicy() {
        SearchRequest request =
                SearchRequest.builder()
                        .query(properties.policyQuery())
                        .topK(1)
                        .similarityThreshold(policyProperties.similarityThreshold())
                        .build();
        try {
            // 임베딩 API 장애 때 Spring AI 재시도가 길어질 수 있어 전체 시간을 제한 (넘으면 작업 스레드는 중단)
            List<Document> found =
                    Mono.fromCallable(() -> vectorStore.similaritySearch(request))
                            .subscribeOn(Schedulers.boundedElastic())
                            .block(properties.policyTimeout());
            return found == null ? Optional.empty() : found.stream().findFirst();
        } catch (RuntimeException e) {
            log.warn("후속 제안 정책 검색 실패, 근거 없이 진행 cause={}", e.toString());
            return Optional.empty();
        }
    }

    private static String meta(Document d, String key) {
        return String.valueOf(d.getMetadata().get(key));
    }

    private static String describe(Map<String, Integer> received) {
        return received.entrySet().stream()
                .map(e -> e.getKey() + " " + e.getValue() + "개")
                .collect(Collectors.joining(", "));
    }

    private static String event(Map<String, Integer> received, int waiting) {
        return "입고 완료(%s), 보류 주문 %d건 존재".formatted(describe(received), waiting);
    }

    private static String describe(ActionItem item) {
        return item.warning() == null
                ? item.displayText()
                : item.displayText() + " (주의: " + item.warning() + ")";
    }

    private static String describeSkipped(StockShortOrderRow o) {
        return "%s · 주문 %d · %s %d개 (가용 재고 부족)"
                .formatted(o.customerName(), o.orderId(), o.sku(), o.quantity());
    }
}
