package com.microinvent.notification.repository;

import com.microinvent.notification.domain.Notification;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface NotificationRepository extends JpaRepository<Notification, Long>,
        JpaSpecificationExecutor<Notification> {

    Optional<Notification> findByIdAndUserId(Long id, Integer userId);

    /** Người nhận đã có cảnh báo mang dedupeKey này. */
    @Query("SELECT n.userId FROM Notification n WHERE n.dedupeKey = :dedupeKey AND n.userId IN :userIds")
    List<Integer> findUserIdsWithDedupeKey(String dedupeKey, Collection<Integer> userIds);

    @Modifying
    @Query("UPDATE Notification n SET n.read = true WHERE n.userId = :userId AND n.read = false")
    int markAllRead(Integer userId);
}
