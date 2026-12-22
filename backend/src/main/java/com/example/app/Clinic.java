package com.example.app;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A clinic. Its timeZone is a name such as Asia/Kolkata. */
@Entity
@Table(name = "clinics")
class Clinic {

    @Id
    private Long id;
    private String name;
    private String address;
    private String country;
    private String timeZone;

    protected Clinic() {} // Hibernate needs it

    Long getId() {
        return id;
    }

    String getName() {
        return name;
    }

    String getAddress() {
        return address;
    }

    String getCountry() {
        return country;
    }

    String getTimeZone() {
        return timeZone;
    }
}
