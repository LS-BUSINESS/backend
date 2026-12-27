package com.shop.application.order.service;

/**
 * Side effects of order status changes (Telegram messages to the client and the
 * owner).
 * Implementations must run after the transaction commits and must never throw.
 */
public interface OrderNotifier {

    void paymentSubmitted(long orderId);

    void confirmed(long orderId, String actor);

    void rejected(long orderId, String actor);

    /** Admin accepted a paid order for delivery preparation (SUCCESS). */
    default void accepted(long orderId, String actor) {
    }

    void completed(long orderId, String actor);

    void cancelled(long orderId, String actor, boolean byClient);

    void expired(long orderId);

    void reminder(long orderId, long minutesLeft);

    void proofReceived(long orderId, String fileId);

    /** Payment detected by the Bakong API: PENDING/PAYMENT_SUBMITTED -> SUCCESS. */
    void paidByBakong(long orderId);

    /**
     * A Bakong payment was found but amount / currency / account do not match:
     * owner must check.
     */
    void paymentMismatch(long orderId, boolean wasPending);

    /** A Bakong payment arrived after the order was abandoned. */
    void paidAfterExpiry(long orderId);
}
