package com.shop.application.order.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.shop.application.order.dto.OrderMd5Ref;
import com.shop.application.order.entity.Order;
import com.shop.application.order.entity.OrderStatus;

import jakarta.persistence.LockModeType;

public interface OrderRepository extends JpaRepository<Order, Long>, JpaSpecificationExecutor<Order> {

  boolean existsByOrderNumber(String orderNumber);

  @EntityGraph(attributePaths = "items")
  Optional<Order> findWithItemsByOrderNumber(String orderNumber);

  @EntityGraph(attributePaths = "items")
  Optional<Order> findWithItemsById(Long id);

  Optional<Order> findByOrderNumber(String orderNumber);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select o from Order o where o.id = :id")
  Optional<Order> findByIdForUpdate(Long id);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select o from Order o where o.orderNumber = :orderNumber")
  Optional<Order> findByOrderNumberForUpdate(String orderNumber);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select o from Order o where o.telegramStartToken = :token")
  Optional<Order> findByStartTokenForUpdate(String token);

  Optional<Order> findFirstByTelegramChatIdOrderByCreatedAtDesc(Long chatId);

  Optional<Order> findFirstByTelegramChatIdAndStatusOrderByPaidMarkedAtDesc(Long chatId, OrderStatus status);

  @EntityGraph(attributePaths = "items")
  List<Order> findTop20ByStatusOrderByPaidMarkedAtAsc(OrderStatus status);

  /**
   * PENDING orders past expires_at (OrderPaymentService.expire keeps a short
   * grace period for orders whose
   * payment is checked automatically).
   */
  @Query("""
      select o.id from Order o
      where o.status = com.shop.application.order.entity.OrderStatus.PENDING
        and o.expiresAt < :now
      """)
  List<Long> findIdsToExpire(Instant now);

  /**
   * Orders the Bakong checker should look at: open with a KHQR md5 and no
   * transaction found yet.
   */
  @Query("""
      select new com.shop.application.order.dto.OrderMd5Ref(o.id, o.khqrMd5) from Order o
      where o.khqrMd5 is not null and o.bakongHash is null
        and (o.status in (com.shop.application.order.entity.OrderStatus.PENDING, com.shop.application.order.entity.OrderStatus.PAYMENT_SUBMITTED)
             or (o.status = com.shop.application.order.entity.OrderStatus.ABANDONED and o.expiresAt > :abandonedSince))
        and o.createdAt > :createdSince
      order by o.createdAt desc
      """)
  List<OrderMd5Ref> findOpenMd5(Instant abandonedSince, Instant createdSince,
      Pageable page);

  @EntityGraph(attributePaths = "items")
  List<Order> findTop20ByStatusOrderByConfirmedAtAsc(OrderStatus status);

  @EntityGraph(attributePaths = "items")
  Optional<Order> findFirstByTelegramChatIdAndStatusOrderByCreatedAtDesc(Long chatId, OrderStatus status);

  @Query("""
      select o.id from Order o
      where o.status = com.shop.application.order.entity.OrderStatus.PENDING
        and o.reminderSentAt is null
        and o.telegramChatId is not null
        and o.expiresAt > :now and o.expiresAt <= :until
      """)
  List<Long> findIdsToRemind(Instant now, Instant until);

  @Modifying
  @Query("update Order o set o.ownerAlertMessageId = :refs where o.id = :id")
  int updateOwnerAlertRefs(Long id, String refs);

  @Modifying
  @Query("update Order o set o.clientMessageId = :messageId where o.id = :id")
  int updateClientMessageId(Long id, Long messageId);

  @Modifying
  @Query("update Order o set o.khqrString = :khqr, o.khqrMd5 = :md5 where o.id = :id")
  int updateKhqr(Long id, String khqr, String md5);

  @Modifying
  @Query("update Order o set o.paidAlertRefs = :refs where o.id = :id")
  int updatePaidAlertRefs(Long id, String refs);

  @Modifying
  @Query("update Order o set o.paymentProofObject = :key where o.id = :id")
  int updatePaymentProofObject(Long id, String key);
}
