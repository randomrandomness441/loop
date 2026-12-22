package com.example.app;

import java.time.Instant;

/** A slot as one user sees it. Nothing here tells them who another holder is. */
record SlotResponse(Long id, Long clinicId, DoctorResponse doctor, Instant startsAt, Instant endsAt, String timeZone,
                    SlotStatus status, boolean mine, PaymentStatus paymentStatus, Long secondsLeft) {

    record DoctorResponse(Long id, String name, String specialty) {}

    static SlotResponse from(Slot slot, long userId) {
        Clinic clinic = slot.getClinic();
        Doctor doctor = slot.getDoctor();
        boolean mine = slot.isActiveFor(userId) || slot.isBookedBy(userId);
        return new SlotResponse(
                slot.getId(),
                clinic.getId(),
                new DoctorResponse(doctor.getId(), doctor.getName(), doctor.getSpecialty()),
                slot.getStartsAt(),
                slot.getEndsAt(),
                clinic.getTimeZone(),
                slot.isExpired() ? SlotStatus.AVAILABLE : slot.getStatus(),
                mine,
                mine ? slot.getPaymentStatus() : null,
                mine ? slot.getSecondsLeft() : null);
    }
}
