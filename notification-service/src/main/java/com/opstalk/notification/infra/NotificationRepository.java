package com.opstalk.notification.infra;

import com.opstalk.notification.domain.Notification;
import java.util.List;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

    /** afterId 보다 뒤의 알림 중 최신 limit 개 (id 내림차순). 호출 측에서 오름차순으로 뒤집음 */
    List<Notification> findByIdGreaterThanOrderByIdDesc(long afterId, Limit limit);
}
