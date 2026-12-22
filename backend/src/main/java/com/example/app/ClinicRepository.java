package com.example.app;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;

interface ClinicRepository extends JpaRepository<Clinic, Long> {

    Slice<Clinic> findAllByOrderById(Pageable pageable);
}
