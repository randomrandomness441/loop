package com.example.app;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A patient. */
@Entity
@Table(name = "users")
class User {

    @Id
    private Long id;
    private String name;

    protected User() {} // Hibernate needs it

    Long getId() {
        return id;
    }

    String getName() {
        return name;
    }
}
