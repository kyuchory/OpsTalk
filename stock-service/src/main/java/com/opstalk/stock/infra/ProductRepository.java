package com.opstalk.stock.infra;

import com.opstalk.stock.domain.Product;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProductRepository extends JpaRepository<Product, String> {

    /** sku 또는 이름 부분 일치 (대소문자 무시) */
    @Query(
            """
            SELECT p FROM Product p
             WHERE lower(p.sku) LIKE lower(concat('%', :q, '%'))
                OR lower(p.name) LIKE lower(concat('%', :q, '%'))
             ORDER BY p.sku
            """)
    List<Product> search(@Param("q") String q, Pageable pageable);
}
