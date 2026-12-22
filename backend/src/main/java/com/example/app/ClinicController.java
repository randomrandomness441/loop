package com.example.app;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ClinicController {

    private final ClinicService clinicService;

    ClinicController(ClinicService clinicService) {
        this.clinicService = clinicService;
    }

    @GetMapping("/api/clinics")
    PageResponse<ClinicResponse> list(
            @RequestParam(defaultValue = "0") @Min(0) @Max(1_000_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return clinicService.list(page, size);
    }

    @GetMapping("/api/clinics/{id}/slots")
    PageResponse<SlotResponse> listSlots(
            @PathVariable long id,
            @RequestHeader("X-User-Id") long userId,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1_000_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return clinicService.listSlots(id, userId, page, size);
    }

    @GetMapping("/api/slots/{id}")
    SlotResponse getSlot(@PathVariable long id, @RequestHeader("X-User-Id") long userId) {
        return clinicService.getSlot(id, userId);
    }
}
