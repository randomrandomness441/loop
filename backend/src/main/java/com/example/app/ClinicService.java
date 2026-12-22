package com.example.app;

import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
class ClinicService {

    private final ClinicRepository clinics;
    private final SlotRepository slots;
    private final UserService userService;

    ClinicService(ClinicRepository clinics, SlotRepository slots, UserService userService) {
        this.clinics = clinics;
        this.slots = slots;
        this.userService = userService;
    }

    PageResponse<ClinicResponse> list(int page, int size) {
        return PageResponse.from(clinics.findAllByOrderById(PageRequest.of(page, size)).map(ClinicResponse::from));
    }

    PageResponse<SlotResponse> listSlots(long clinicId, long userId, int page, int size) {
        userService.requireUser(userId);
        if (!clinics.existsById(clinicId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Clinic not found");
        }
        return PageResponse.from(slots.findUpcoming(clinicId, PageRequest.of(page, size))
                .map(slot -> SlotResponse.from(slot, userId)));
    }

    SlotResponse getSlot(long slotId, long userId) {
        userService.requireUser(userId);
        return slots.findWithClinicAndDoctor(slotId)
                .map(slot -> SlotResponse.from(slot, userId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Slot not found"));
    }
}
