package com.example.app;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class BookingController {

    /** Boolean, not boolean: a missing value stays null and is rejected, instead of silently becoming false. */
    record PaymentResult(@NotNull(message = "must be true or false") Boolean success) {}

    private final BookingService bookingService;

    BookingController(BookingService bookingService) {
        this.bookingService = bookingService;
    }

    @PostMapping("/api/slots/{id}/hold")
    SlotResponse hold(@PathVariable long id, @RequestHeader("X-User-Id") long userId) {
        return bookingService.hold(id, userId);
    }

    @PostMapping("/api/slots/{id}/payment/start")
    SlotResponse startPayment(@PathVariable long id, @RequestHeader("X-User-Id") long userId) {
        return bookingService.startPayment(id, userId);
    }

    @PostMapping("/api/slots/{id}/payment/finish")
    SlotResponse finishPayment(@PathVariable long id, @RequestHeader("X-User-Id") long userId,
                               @Valid @RequestBody PaymentResult result) {
        return bookingService.finishPayment(id, userId, result.success());
    }

    @PostMapping("/api/slots/{id}/release")
    SlotResponse release(@PathVariable long id, @RequestHeader("X-User-Id") long userId) {
        return bookingService.release(id, userId);
    }
}
