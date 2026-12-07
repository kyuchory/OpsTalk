package com.opstalk.order.infra;

import com.opstalk.order.domain.Order;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

/** 주문 조회(JPA·조건 검색) + 변경 전 행 잠금({@link OrderLocking}). */
public interface OrderRepository
        extends JpaRepository<Order, Long>, JpaSpecificationExecutor<Order>, OrderLocking {}
