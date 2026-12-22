package com.example.app;

import java.time.Instant;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.Formula;

/** One row of the slots table. It has no setters: only the UPDATE queries in SlotRepository change a slot. */
@Entity
@Table(name = "slots")
class Slot {

    @Id
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    private Clinic clinic;

    @ManyToOne(fetch = FetchType.LAZY)
    private Doctor doctor;

    private Instant startsAt;
    private Instant endsAt;

    @Enumerated(EnumType.STRING)
    private SlotStatus status;

    /** Who holds, pays for or booked the slot; null when it is free. */
    private Long userId;

    /** The deadline of the current state: the end of the hold, then the end of the payment window. */
    private Instant holdExpiresAt;

    @Enumerated(EnumType.STRING)
    private PaymentStatus paymentStatus;

    /**
     * Not a column: Hibernate adds this SQL to every SELECT, so the database clock does the calculation.
     * Rounded up, so it is above 0 exactly until the deadline passes. Null when there is no deadline.
     */
    @Formula("ceil(date_part('epoch', hold_expires_at - now()))")
    private Long secondsLeft;

    /** Also calculated by the database clock. */
    @Formula("starts_at <= now()")
    private boolean started;

    protected Slot() {} // Hibernate needs it

    boolean isExpired() {
        return secondsLeft != null && secondsLeft <= 0;
    }

    /** The user holds this slot or is paying for it, and still has time left. */
    boolean isActiveFor(long userId) {
        return (status == SlotStatus.HELD || status == SlotStatus.PAYING) && belongsTo(userId) && !isExpired();
    }

    boolean isBeingPaidBy(long userId) {
        return status == SlotStatus.PAYING && isActiveFor(userId);
    }

    boolean isBookedBy(long userId) {
        return status == SlotStatus.BOOKED && belongsTo(userId);
    }

    private boolean belongsTo(long userId) {
        return this.userId != null && this.userId == userId;
    }

    boolean isStarted() {
        return started;
    }

    Long getId() {
        return id;
    }

    Clinic getClinic() {
        return clinic;
    }

    Doctor getDoctor() {
        return doctor;
    }

    Instant getStartsAt() {
        return startsAt;
    }

    Instant getEndsAt() {
        return endsAt;
    }

    SlotStatus getStatus() {
        return status;
    }

    Long getUserId() {
        return userId;
    }

    Instant getHoldExpiresAt() {
        return holdExpiresAt;
    }

    PaymentStatus getPaymentStatus() {
        return paymentStatus;
    }

    Long getSecondsLeft() {
        return secondsLeft;
    }
}
