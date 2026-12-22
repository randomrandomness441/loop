package com.example.app;

record ClinicResponse(Long id, String name, String address, String country, String timeZone) {

    static ClinicResponse from(Clinic clinic) {
        return new ClinicResponse(clinic.getId(), clinic.getName(), clinic.getAddress(),
                clinic.getCountry(), clinic.getTimeZone());
    }
}
