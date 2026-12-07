package com.opstalk.order.domain;

import com.opstalk.common.event.type.CustomerGrade;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 거래처. 시드(V2)로만 등록하고 등록 API는 없습니다. 등급은 재처리 우선순위 판단에 쓰입니다 (docs/02 3장). */
@Entity
@Table(name = "customer")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Customer {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long customerId;

    private String name;

    @Enumerated(EnumType.STRING)
    private CustomerGrade grade;

    private Instant createdAt;

    public static Customer create(String name, CustomerGrade grade, Instant now) {
        Customer customer = new Customer();
        customer.name = name;
        customer.grade = grade;
        customer.createdAt = now;
        return customer;
    }
}
