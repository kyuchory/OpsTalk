package com.opstalk.agent.rag;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PolicyDocumentRepository extends JpaRepository<PolicyDocument, String> {

    List<PolicyDocument> findAllByOrderByDocIdAsc();
}
