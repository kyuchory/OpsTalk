package com.opstalk.order.infra;

import com.opstalk.order.domain.Customer;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CustomerRepository extends JpaRepository<Customer, Long> {

    /** 이름 부분 일치 (AI 가 "OO상사" 처럼 이름으로 찾음), 이름순 */
    @Query(
            """
            SELECT c FROM Customer c
             WHERE c.name LIKE concat('%', :name, '%')
             ORDER BY c.name
            """)
    List<Customer> searchByName(@Param("name") String name, Pageable pageable);
}
