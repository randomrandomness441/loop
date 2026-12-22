package com.example.app;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A doctor. */
@Entity
@Table(name = "doctors")
class Doctor {

    @Id
    private Long id;
    private String name;
    private String specialty;

    protected Doctor() {} // Hibernate needs it

    Long getId() {
        return id;
    }

    String getName() {
        return name;
    }

    String getSpecialty() {
        return specialty;
    }
}
