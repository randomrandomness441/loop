package com.example.app;

import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * The only class that changes a slot's status.
 * Each method is one transaction: if it throws, everything it changed is rolled back.
 */
@Service
class BookingService {

    private static final DateTimeFormatter DAY_AND_TIME = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH);

    private final SlotRepository slots;
    private final UserService userService;
    private final long holdSeconds;
    private final long paymentSeconds;

    BookingService(SlotRepository slots, UserService userService,
                   @Value("${booking.hold-duration}") Duration holdDuration,
                   @Value("${booking.payment-duration}") Duration paymentDuration) {
        this.slots = slots;
        this.userService = userService;
        this.holdSeconds = holdDuration.toSeconds();
        this.paymentSeconds = paymentDuration.toSeconds();
    }

    /** The steps are numbered as in the "Hold transaction" section of SPEC.md. */
    @Transactional
    SlotResponse hold(long slotId, long userId) {
        userService.lockUser(userId);                                             // 1
        List<Slot> locked = slots.lockRequestedAndActive(slotId, userId);         // 2
        Slot requested = locked.stream().filter(slot -> slot.getId() == slotId).findFirst()
                .orElseThrow(BookingService::slotNotFound);

        List<Slot> overlapping = slots.findOverlappingBookings(slotId, userId);   // 3
        if (!overlapping.isEmpty()) {
            throw conflict("You already have a booking at this time: " + describe(overlapping.getFirst()) + ".");
        }
        if (requested.isActiveFor(userId)) {                                      // 4
            return SlotResponse.from(requested, userId);
        }
        if (locked.stream().anyMatch(slot -> slot.isBeingPaidBy(userId))) {
            throw conflict("You have a payment in progress. Please finish it first.");
        }
        slots.releaseOtherSlot(slotId, userId);                                   // 5
        if (slots.takeSlot(slotId, userId, holdSeconds) == 0) {                   // 6 and 7
            throw conflict(requested.isStarted()
                    ? "This slot has already started."
                    : "This slot was just taken. Please pick another.");
        }
        return SlotResponse.from(load(slotId), userId);
    }

    /** The user clicked Pay now: the hold becomes a payment window with its own deadline. */
    @Transactional
    SlotResponse startPayment(long slotId, long userId) {
        userService.requireUser(userId);
        int changed = slots.startPayment(slotId, userId, paymentSeconds);
        Slot slot = load(slotId);
        // Nothing changed, but a repeated click is fine: the payment is already open, or already done
        if (changed == 0 && !slot.isBeingPaidBy(userId) && !slot.isBookedBy(userId)) {
            throw conflict("Your hold expired. You have not been charged. Please pick a slot again.");
        }
        return SlotResponse.from(slot, userId);
    }

    /** The payment provider answered. A failed payment can be retried until the deadline. */
    @Transactional
    SlotResponse finishPayment(long slotId, long userId, boolean success) {
        userService.requireUser(userId);
        int changed = success ? slots.bookSlot(slotId, userId) : slots.markPaymentFailed(slotId, userId);
        Slot slot = load(slotId);
        // Nothing changed, but if the slot is already booked by this user the answer is still "BOOKED"
        if (changed == 0 && !slot.isBookedBy(userId)) {
            throw conflict(success
                    ? "Your payment arrived too late and the slot was released. You will be refunded."
                    : "Your payment time is up. You have not been charged. Please pick a slot again.");
        }
        return SlotResponse.from(slot, userId);
    }

    /**
     * The user's countdown reached zero, and their browser asks to free the slot.
     * If the time is not really up, or the slot is not theirs, nothing changes and they just get the slot as it is.
     */
    @Transactional
    SlotResponse release(long slotId, long userId) {
        userService.requireUser(userId);
        slots.releaseIfExpired(slotId, userId);
        return SlotResponse.from(load(slotId), userId);
    }

    /**
     * The cleanup job: frees every slot whose time is up, for users who closed the tab or lost their connection.
     * The other methods still check the deadline themselves, so they are correct without this job.
     */
    @Scheduled(cron = "${booking.cleanup-schedule}")
    @Transactional
    void releaseExpired() {
        slots.releaseExpired();
    }

    private Slot load(long slotId) {
        return slots.findWithClinicAndDoctor(slotId).orElseThrow(BookingService::slotNotFound);
    }

    /** For example "Lakeside Clinic, 23 Dec, 12:00 (Asia/Kolkata)", in the clinic's own time zone. */
    private static String describe(Slot slot) {
        Clinic clinic = slot.getClinic();
        String time = slot.getStartsAt().atZone(ZoneId.of(clinic.getTimeZone())).format(DAY_AND_TIME);
        return clinic.getName() + ", " + time + " (" + clinic.getTimeZone() + ")";
    }

    private static ResponseStatusException slotNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Slot not found");
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
