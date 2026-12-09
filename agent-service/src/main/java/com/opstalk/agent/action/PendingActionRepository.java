package com.opstalk.agent.action;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PendingActionRepository extends JpaRepository<PendingAction, UUID> {}
