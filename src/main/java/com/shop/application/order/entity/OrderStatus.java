package com.shop.application.order.entity;

/**
 * PENDING -> PAYMENT_SUBMITTED -> SUCCESS -> COMPLETED (delivered)
 * PENDING -> SUCCESS (payment detected automatically by the Bakong API)
 * PENDING -> ABANDONED (timeout) | CANCELLED (client or admin)
 * PAYMENT_SUBMITTED -> PENDING (owner rejected) | CANCELLED (admin only)
 */
public enum OrderStatus {
    PENDING,
    PAYMENT_SUBMITTED,
    SUCCESS,
    COMPLETED,
    ABANDONED,
    CANCELLED;

    public boolean canTransitionTo(OrderStatus next) {
        return switch (this) {
            case PENDING -> next == PAYMENT_SUBMITTED || next == SUCCESS || next == ABANDONED || next == CANCELLED;
            case PAYMENT_SUBMITTED -> next == SUCCESS || next == PENDING || next == CANCELLED;
            case SUCCESS -> next == COMPLETED;
            case COMPLETED, ABANDONED, CANCELLED -> false;
        };
    }

    public boolean isPaid() {
        return this == SUCCESS || this == COMPLETED;
    }

    public boolean isClosed() {
        return this == ABANDONED || this == CANCELLED;
    }

    /** Leaving into this status gives the reserved stock back. */
    public boolean releasesStock() {
        return isClosed();
    }
}
