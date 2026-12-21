package com.opstalk.stock.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 품목 마스터. 시드(Flyway V2)로만 등록하고 등록 API 는 없습니다 (docs/02 3장). */
@Entity
@Table(name = "product")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Product {

    @Id private String sku;

    private String name;

    private Instant createdAt;
}
