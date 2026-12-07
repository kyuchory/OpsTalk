package com.opstalk.order.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.opstalk.common.event.type.CustomerGrade;
import com.opstalk.common.event.type.OrderChannel;
import com.opstalk.common.event.type.OrderStatus;
import com.opstalk.common.event.type.StockShortReason;
import com.opstalk.common.web.ErrorResponse;
import com.opstalk.common.web.PageResponse;
import com.opstalk.order.PostgresTestContainer;
import com.opstalk.order.api.response.CustomerResponse;
import com.opstalk.order.api.response.OrderResponse;
import com.opstalk.order.domain.Customer;
import com.opstalk.order.domain.Order;
import com.opstalk.order.domain.OrderFixtures;
import com.opstalk.order.infra.CustomerRepository;
import com.opstalk.order.infra.OrderRepository;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** 주문·거래처 조회 API (docs/06 3장). 07a 완료 기준: 조회와 404, 목록 조건 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(PostgresTestContainer.class)
@ActiveProfiles("test")
class OrderApiIntegrationTest {

    private static final ParameterizedTypeReference<PageResponse<OrderResponse>> ORDER_PAGE =
            new ParameterizedTypeReference<>() {};

    @Autowired TestRestTemplate rest;
    @Autowired JdbcTemplate jdbc;
    @Autowired OrderRepository orders;
    @Autowired CustomerRepository customers;

    Customer priority; // OO상사 (V2 시드)
    Customer normal; // △△유통

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM orders");
        priority = customerNamed("OO상사");
        normal = customerNamed("△△유통");
    }

    // ---- 주문 단건 ----

    @Test
    void 주문을_조회하면_원본_필드를_모두_돌려준다() {
        // given: 재고 부족으로 보류된 주문
        Order order = OrderFixtures.pending(priority);
        order.markStockShort(StockShortReason.INSUFFICIENT, OrderFixtures.CREATED_AT);
        long orderId = orders.save(order).getOrderId();

        // when
        ResponseEntity<OrderResponse> res =
                rest.getForEntity("/orders/{id}", OrderResponse.class, orderId);

        // then
        assertThat(res.getStatusCode().value()).isEqualTo(200);
        OrderResponse body = res.getBody();
        assertThat(body.orderId()).isEqualTo(orderId);
        assertThat(body.customerId()).isEqualTo(priority.getCustomerId());
        assertThat(body.customerName()).isEqualTo("OO상사");
        assertThat(body.sku()).isEqualTo("A-100");
        assertThat(body.productName()).isEqualTo("무선 바코드 스캐너");
        assertThat(body.quantity()).isEqualTo(30);
        assertThat(body.status()).isEqualTo(OrderStatus.STOCK_SHORT);
        assertThat(body.shortReason()).isEqualTo(StockShortReason.INSUFFICIENT);
        assertThat(body.retryCount()).isZero();
        assertThat(body.createdBy()).isEqualTo(1L);
        assertThat(body.createdAt()).isEqualTo(OrderFixtures.CREATED_AT);
    }

    @Test
    void 없는_주문을_조회하면_404_ORDER_NOT_FOUND() {
        // when
        ResponseEntity<ErrorResponse> res =
                rest.getForEntity("/orders/{id}", ErrorResponse.class, 999_999);

        // then
        assertThat(res.getStatusCode().value()).isEqualTo(404);
        assertThat(res.getBody().code()).isEqualTo("ORDER_NOT_FOUND");
        assertThat(res.getBody().details()).containsEntry("orderId", 999_999);
        assertThat(res.getBody().traceId()).isNotBlank();
    }

    // ---- 주문 목록 ----

    @Test
    void ids로_여러_주문의_원본_상태를_한_번에_조회한다() {
        // given
        long first = save(priority, "A-100", OrderStatus.PENDING);
        long second = save(normal, "B-200", OrderStatus.CONFIRMED);
        save(normal, "C-300", OrderStatus.PENDING);

        // when
        PageResponse<OrderResponse> page = search("?ids={a},{b}", first, second);

        // then
        assertThat(page.content())
                .extracting(OrderResponse::orderId)
                .containsExactlyInAnyOrder(first, second);
        assertThat(page.totalElements()).isEqualTo(2);
    }

    @Test
    void 상태_품목_거래처_조건을_함께_주면_모두_만족하는_주문만_돌려준다() {
        // given
        long target = save(priority, "A-100", OrderStatus.STOCK_SHORT);
        save(priority, "A-100", OrderStatus.PENDING); // 상태 다름
        save(priority, "B-200", OrderStatus.STOCK_SHORT); // 품목 다름
        save(normal, "A-100", OrderStatus.STOCK_SHORT); // 거래처 다름

        // when
        PageResponse<OrderResponse> page =
                search("?status=STOCK_SHORT&sku=A-100&customerId={c}", priority.getCustomerId());

        // then
        assertThat(page.content()).extracting(OrderResponse::orderId).containsExactly(target);
    }

    @Test
    void 목록은_최신순으로_나눠서_돌려준다() {
        // given: 3건 등록
        long oldest = save(priority, "A-100", OrderStatus.PENDING);
        long middle = save(priority, "A-100", OrderStatus.PENDING);
        long newest = save(priority, "A-100", OrderStatus.PENDING);

        // when: 2건씩
        PageResponse<OrderResponse> first = search("?size=2&page=0");
        PageResponse<OrderResponse> second = search("?size=2&page=1");

        // then: 같은 등록 시각이면 ID 가 큰(나중) 주문부터
        assertThat(first.content())
                .extracting(OrderResponse::orderId)
                .containsExactly(newest, middle);
        assertThat(second.content()).extracting(OrderResponse::orderId).containsExactly(oldest);
        assertThat(first.totalElements()).isEqualTo(3);
        assertThat(first.size()).isEqualTo(2);
    }

    @Test
    void 페이지_크기가_100을_넘으면_400_VALIDATION_FAILED() {
        // when
        ResponseEntity<ErrorResponse> res =
                rest.getForEntity("/orders?size=101", ErrorResponse.class);

        // then
        assertThat(res.getStatusCode().value()).isEqualTo(400);
        assertThat(res.getBody().code()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void 없는_상태_값으로_조회하면_400_VALIDATION_FAILED() {
        // when
        ResponseEntity<ErrorResponse> res =
                rest.getForEntity("/orders?status=SOLD", ErrorResponse.class);

        // then
        assertThat(res.getStatusCode().value()).isEqualTo(400);
        assertThat(res.getBody().code()).isEqualTo("VALIDATION_FAILED");
    }

    // ---- 거래처 ----

    @Test
    void 거래처를_이름_일부로_찾으면_등급과_함께_배열로_돌려준다() {
        // when
        ResponseEntity<List<CustomerResponse>> res =
                rest.exchange(
                        "/customers?name={name}",
                        HttpMethod.GET,
                        null,
                        new ParameterizedTypeReference<>() {},
                        "상사");

        // then
        assertThat(res.getStatusCode().value()).isEqualTo(200);
        assertThat(res.getBody())
                .containsExactly(
                        new CustomerResponse(
                                priority.getCustomerId(), "OO상사", CustomerGrade.PRIORITY));
    }

    @Test
    void 거래처를_ID로_조회한다() {
        // when
        ResponseEntity<CustomerResponse> res =
                rest.getForEntity(
                        "/customers/{id}", CustomerResponse.class, normal.getCustomerId());

        // then
        assertThat(res.getBody())
                .isEqualTo(
                        new CustomerResponse(normal.getCustomerId(), "△△유통", CustomerGrade.NORMAL));
    }

    @Test
    void 없는_거래처를_조회하면_404_CUSTOMER_NOT_FOUND() {
        // when
        ResponseEntity<ErrorResponse> res =
                rest.getForEntity("/customers/{id}", ErrorResponse.class, 999_999);

        // then
        assertThat(res.getStatusCode().value()).isEqualTo(404);
        assertThat(res.getBody().code()).isEqualTo("CUSTOMER_NOT_FOUND");
    }

    private long save(Customer customer, String sku, OrderStatus status) {
        Order order =
                Order.create(
                        customer,
                        sku,
                        "품명-" + sku,
                        10,
                        OrderChannel.MANUAL,
                        1L,
                        OrderFixtures.CREATED_AT);
        switch (status) {
            case CONFIRMED -> order.confirm(OrderFixtures.CREATED_AT);
            case STOCK_SHORT ->
                    order.markStockShort(StockShortReason.INSUFFICIENT, OrderFixtures.CREATED_AT);
            default -> {}
        }
        return orders.save(order).getOrderId();
    }

    private PageResponse<OrderResponse> search(String query, Object... args) {
        ResponseEntity<PageResponse<OrderResponse>> res =
                rest.exchange("/orders" + query, HttpMethod.GET, null, ORDER_PAGE, args);
        assertThat(res.getStatusCode().value()).isEqualTo(200);
        return res.getBody();
    }

    private Customer customerNamed(String name) {
        return customers.findAll().stream()
                .filter(c -> c.getName().equals(name))
                .findFirst()
                .orElseThrow();
    }
}
