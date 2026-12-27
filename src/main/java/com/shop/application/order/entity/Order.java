package com.shop.application.order.entity;

import com.shop.common.ApiException;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Entity
@Table(name = "orders")
@Getter
@Setter
@NoArgsConstructor
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_number", nullable = false, updatable = false)
    private String orderNumber;

    @Column(name = "access_token", nullable = false, updatable = false)
    private String accessToken;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SellingMode mode;

    @Column(name = "customer_name", nullable = false)
    private String customerName;

    @Column(nullable = false)
    private String phone;

    private String note;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OrderStatus status = OrderStatus.PENDING;

    @Column(nullable = false)
    private BigDecimal subtotal;

    @Column(nullable = false)
    private BigDecimal discount;

    @Column(nullable = false)
    private BigDecimal total;

    @Column(name = "khqr_string")
    private String khqrString;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "telegram_start_token", nullable = false, updatable = false)
    private String telegramStartToken;

    @Column(name = "telegram_chat_id")
    private Long telegramChatId;

    @Column(name = "telegram_username")
    private String telegramUsername;

    @Column(name = "client_message_id")
    private Long clientMessageId;

    @Column(name = "payment_proof_file_id")
    private String paymentProofFileId;

    /** "chatId:messageId,chatId:messageId" */
    @Column(name = "owner_alert_message_id")
    private String ownerAlertMessageId;

    @Column(name = "reminder_sent_at")
    private Instant reminderSentAt;

    @Column(name = "paid_marked_at")
    private Instant paidMarkedAt;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Column(name = "confirmed_by")
    private String confirmedBy;

    @Column(name = "accepted_at")
    private Instant acceptedAt;

    @Column(name = "accepted_by")
    private String acceptedBy;

    @Column(name = "reject_count", nullable = false)
    private int rejectCount;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "khqr_md5")
    private String khqrMd5;

    @Column(name = "bakong_hash")
    private String bakongHash;

    @Column(name = "paid_amount")
    private BigDecimal paidAmount;

    @Column(name = "paid_from_account")
    private String paidFromAccount;

    /** MANUAL (owner/admin confirmed) or BAKONG (detected automatically). */
    @Column(name = "paid_via")
    private String paidVia;

    /** "chatId:messageId" pairs of the paid-order alert (admin channel). */
    @Column(name = "paid_alert_refs")
    private String paidAlertRefs;

    @Column(name = "payment_proof_object")
    private String paymentProofObject;

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id ASC")
    private List<OrderItem> items = new ArrayList<>();

    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }

    public void addItem(OrderItem item) {
        item.setOrder(this);
        items.add(item);
    }

    /** Guarded status change: throws 409 INVALID_STATUS for transitions not allowed by the state machine. */
    public void transitionTo(OrderStatus next) {
        if (!status.canTransitionTo(next)) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_STATUS",
                    "Order " + orderNumber + " is " + status + " and cannot become " + next,
                    Map.of("status", status.name()));
        }
        status = next;
    }

    public int itemCount() {
        return items.stream().mapToInt(OrderItem::getQty).sum();
    }

    public boolean isExpired(Instant now) {
        return status == OrderStatus.PENDING && expiresAt.isBefore(now);
    }

    /** Parses owner_alert_message_id into chatId -> messageId. */
    public Map<Long, Long> ownerAlertRefs() {
        return parseRefs(ownerAlertMessageId);
    }

    /** Parses paid_alert_refs into chatId -> messageId. */
    public Map<Long, Long> paidAlertRefMap() {
        return parseRefs(paidAlertRefs);
    }

    public boolean hasProof() {
        return paymentProofFileId != null || paymentProofObject != null;
    }

    static Map<Long, Long> parseRefs(String value) {
        Map<Long, Long> refs = new LinkedHashMap<>();
        if (value == null || value.isBlank()) return refs;
        for (String pair : value.split(",")) {
            String[] kv = pair.trim().split(":");
            if (kv.length == 2) {
                try {
                    refs.put(Long.parseLong(kv[0]), Long.parseLong(kv[1]));
                } catch (NumberFormatException ignored) {
                    // skip malformed entry
                }
            }
        }
        return refs;
    }

    public static String formatOwnerAlertRefs(Map<Long, Long> refs) {
        return String.join(",", refs.entrySet().stream().map(e -> e.getKey() + ":" + e.getValue()).toList());
    }
}
