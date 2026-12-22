package com.example.app;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/**
 * The UPDATE queries check the current status in their WHERE clause and return how many rows changed: 1 or 0.
 * They must run inside a transaction. "clearAutomatically" makes Hibernate forget the slots it has loaded,
 * because an UPDATE query changes the row but not the Java object.
 */
interface SlotRepository extends JpaRepository<Slot, Long> {

    /** JOIN FETCH loads the clinic and doctor in the same query, instead of one more query per slot. */
    @Query("""
            SELECT s FROM Slot s JOIN FETCH s.clinic JOIN FETCH s.doctor
            WHERE s.clinic.id = :clinicId AND s.startsAt > CURRENT_TIMESTAMP
            ORDER BY s.startsAt""")
    Slice<Slot> findUpcoming(long clinicId, Pageable pageable);

    /** One slot, with its clinic and doctor. */
    @Query("SELECT s FROM Slot s JOIN FETCH s.clinic JOIN FETCH s.doctor WHERE s.id = :slotId")
    Optional<Slot> findWithClinicAndDoctor(long slotId);

    /**
     * Locks the requested slot and the slot the user is holding or paying for (also if its time is up).
     * Always in id order, so two users who swap slots wait for each other instead of deadlocking.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT s FROM Slot s
            WHERE s.id = :slotId OR (s.userId = :userId AND s.status IN (HELD, PAYING))
            ORDER BY s.id""")
    List<Slot> lockRequestedAndActive(long slotId, long userId);

    /** The user's booked slots that share some time with the requested one, earliest first. */
    @Query("""
            SELECT booked FROM Slot booked, Slot requested
            WHERE requested.id = :slotId
              AND booked.userId = :userId AND booked.status = BOOKED
              AND booked.startsAt < requested.endsAt AND requested.startsAt < booked.endsAt
            ORDER BY booked.startsAt""")
    List<Slot> findOverlappingBookings(long slotId, long userId);

    /** Frees the user's other slot, unless a payment for it is still in progress. */
    @Modifying(clearAutomatically = true)
    @Query(nativeQuery = true, value = """
            UPDATE slots
            SET status = 'AVAILABLE', user_id = NULL, hold_expires_at = NULL, payment_status = NULL
            WHERE user_id = :userId AND id <> :slotId
              AND (status = 'HELD' OR (status = 'PAYING' AND hold_expires_at <= now()))""")
    int releaseOtherSlot(long slotId, long userId);

    /** Takes the slot if it has not started, and is free or its last user's time is up. */
    @Modifying(clearAutomatically = true)
    @Query(nativeQuery = true, value = """
            UPDATE slots
            SET status = 'HELD', user_id = :userId, hold_expires_at = now() + :seconds * interval '1 second',
                payment_status = NULL
            WHERE id = :slotId
              AND starts_at > now()
              AND (status = 'AVAILABLE' OR (status IN ('HELD', 'PAYING') AND hold_expires_at <= now()))""")
    int takeSlot(long slotId, long userId, long seconds);

    /** Turns the user's hold into a payment window, with a new deadline. */
    @Modifying(clearAutomatically = true)
    @Query(nativeQuery = true, value = """
            UPDATE slots
            SET status = 'PAYING', hold_expires_at = now() + :seconds * interval '1 second'
            WHERE id = :slotId AND user_id = :userId AND status = 'HELD' AND hold_expires_at > now()""")
    int startPayment(long slotId, long userId, long seconds);

    /** Payment succeeded: books the slot if this user's payment window is still open. */
    @Modifying(clearAutomatically = true)
    @Query(nativeQuery = true, value = """
            UPDATE slots
            SET status = 'BOOKED', hold_expires_at = NULL, payment_status = 'PAID'
            WHERE id = :slotId AND user_id = :userId AND status = 'PAYING' AND hold_expires_at > now()""")
    int bookSlot(long slotId, long userId);

    /** Payment failed: the user can retry until the same deadline. */
    @Modifying(clearAutomatically = true)
    @Query(nativeQuery = true, value = """
            UPDATE slots
            SET payment_status = 'FAILED'
            WHERE id = :slotId AND user_id = :userId AND status = 'PAYING' AND hold_expires_at > now()""")
    int markPaymentFailed(long slotId, long userId);

    /** Frees this one slot if this user's hold or payment window is over. */
    @Modifying(clearAutomatically = true)
    @Query(nativeQuery = true, value = """
            UPDATE slots
            SET status = 'AVAILABLE', user_id = NULL, hold_expires_at = NULL, payment_status = NULL
            WHERE id = :slotId AND user_id = :userId
              AND status IN ('HELD', 'PAYING') AND hold_expires_at <= now()""")
    int releaseIfExpired(long slotId, long userId);

    /**
     * Frees every slot whose hold or payment window is over.
     * SKIP LOCKED passes over slots that a hold or payment is working on, instead of waiting for them,
     * so this can never be part of a deadlock. The next run frees them if they are still expired.
     */
    @Modifying(clearAutomatically = true)
    @Query(nativeQuery = true, value = """
            UPDATE slots
            SET status = 'AVAILABLE', user_id = NULL, hold_expires_at = NULL, payment_status = NULL
            WHERE id IN (SELECT id FROM slots
                         WHERE status IN ('HELD', 'PAYING') AND hold_expires_at <= now()
                         FOR UPDATE SKIP LOCKED)""")
    int releaseExpired();
}
