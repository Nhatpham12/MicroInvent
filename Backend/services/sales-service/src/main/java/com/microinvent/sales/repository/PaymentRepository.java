package com.microinvent.sales.repository;

import com.microinvent.sales.domain.Payment;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface PaymentRepository extends JpaRepository<Payment, Long> {

    List<Payment> findByRefTypeAndRefIdOrderByPaidAtAscIdAsc(Payment.RefType refType, Integer refId);

    Optional<Payment> findByIdempotencyKey(String idempotencyKey);

    boolean existsByRefTypeAndRefIdAndDirectionAndBankRefIgnoreCase(Payment.RefType refType, Integer refId,
            Payment.Direction direction, String bankRef);

    List<Payment> findByRefTypeAndRefIdIn(Payment.RefType refType, Collection<Integer> refIds);

    @Query("""
            SELECT p FROM Payment p
            WHERE (:refType IS NULL OR p.refType = :refType)
              AND (:refId IS NULL OR p.refId = :refId)
              AND (:direction IS NULL OR p.direction = :direction)
              AND (:method IS NULL OR p.method = :method)
              AND (:from IS NULL OR p.paidAt >= :from)
              AND (:to IS NULL OR p.paidAt < :to)
            """)
    Page<Payment> search(Payment.RefType refType, Integer refId, Payment.Direction direction, Payment.Method method,
            LocalDateTime from, LocalDateTime to, Pageable pageable);
}
