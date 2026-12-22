package com.example.app;

import java.time.OffsetDateTime;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Creates committed rows with plain SQL, so that parallel threads can see them.
 * Everything it creates is named "Test ..." or belongs to such a clinic, and cleanUp() deletes exactly that.
 */
class TestData {

    /** One row of the slots table, as it is stored. */
    record SlotRow(String status, Long userId, OffsetDateTime holdExpiresAt, String paymentStatus) {}

    private final JdbcClient db;
    final long clinicId;
    final long doctorId;
    private int slotsCreated = 0;

    TestData(JdbcClient db) {
        this.db = db;
        cleanUp(); // rows left by a test run that was killed
        clinicId = createClinic("Test Clinic", "Asia/Kathmandu");
        doctorId = createDoctor("Test Doctor");
    }

    void cleanUp() {
        db.sql("DELETE FROM slots WHERE clinic_id IN (SELECT id FROM clinics WHERE name LIKE 'Test %')").update();
        db.sql("DELETE FROM clinics WHERE name LIKE 'Test %'").update();
        db.sql("DELETE FROM doctors WHERE name LIKE 'Test %'").update();
        db.sql("DELETE FROM users WHERE name LIKE 'Test %'").update();
    }

    long createUser(String name) {
        return db.sql("INSERT INTO users (name) VALUES (:name) RETURNING id")
                .param("name", "Test " + name).query(Long.class).single();
    }

    long createClinic(String name, String timeZone) {
        return db.sql("""
                INSERT INTO clinics (name, address, country, time_zone)
                VALUES (:name, '1 Test Street', 'Testland', :timeZone) RETURNING id""")
                .param("name", name).param("timeZone", timeZone).query(Long.class).single();
    }

    long createDoctor(String name) {
        return db.sql("INSERT INTO doctors (name, specialty) VALUES (:name, 'Testing') RETURNING id")
                .param("name", name).query(Long.class).single();
    }

    /** A free slot in the future. Each one is a day later than the one before, so they never overlap. */
    long freeSlot() {
        slotsCreated++;
        return freeSlotIn(slotsCreated + " days");
    }

    /** A free slot that has already started. */
    long startedSlot() {
        return freeSlotIn("-1 minute");
    }

    /** A free slot at the test clinic, for example "2 days 30 minutes" after the current full hour. */
    long freeSlotIn(String interval) {
        return freeSlotIn(interval, clinicId, doctorId);
    }

    /** A free slot at a second clinic, with its own doctor. */
    long freeSlotAtOtherClinicIn(String interval) {
        return freeSlotIn(interval, createClinic("Test Clinic 2", "Europe/London"), createDoctor("Test Doctor 2"));
    }

    private long freeSlotIn(String interval, long clinicId, long doctorId) {
        return db.sql("""
                INSERT INTO slots (clinic_id, doctor_id, starts_at, ends_at, status)
                SELECT :clinicId, :doctorId, starts_at, starts_at + interval '30 minutes', 'AVAILABLE'
                FROM (SELECT date_trunc('hour', now()) + CAST(:interval AS interval) AS starts_at) AS new_slot
                RETURNING id""")
                .param("clinicId", clinicId).param("doctorId", doctorId).param("interval", interval)
                .query(Long.class).single();
    }

    long slotHeldBy(long userId) {
        long slotId = freeSlot();
        hold(slotId, userId);
        return slotId;
    }

    long slotWithExpiredHoldOf(long userId) {
        long slotId = slotHeldBy(userId);
        expire(slotId);
        return slotId;
    }

    long slotBookedBy(long userId) {
        long slotId = freeSlot();
        book(slotId, userId);
        return slotId;
    }

    void hold(long slotId, long userId) {
        db.sql("""
                UPDATE slots SET status = 'HELD', user_id = :userId, hold_expires_at = now() + interval '5 minutes'
                WHERE id = :slotId""")
                .param("userId", userId).param("slotId", slotId).update();
    }

    /** The user has clicked Pay now and the payment window is open. */
    long slotBeingPaidBy(long userId) {
        long slotId = freeSlot();
        startPaying(slotId, userId);
        return slotId;
    }

    void startPaying(long slotId, long userId) {
        db.sql("""
                UPDATE slots SET status = 'PAYING', user_id = :userId, hold_expires_at = now() + interval '2 minutes'
                WHERE id = :slotId""")
                .param("userId", userId).param("slotId", slotId).update();
    }

    void book(long slotId, long userId) {
        db.sql("""
                UPDATE slots SET status = 'BOOKED', user_id = :userId, hold_expires_at = NULL, payment_status = 'PAID'
                WHERE id = :slotId""")
                .param("userId", userId).param("slotId", slotId).update();
    }

    void makeFree(long slotId) {
        db.sql("""
                UPDATE slots SET status = 'AVAILABLE', user_id = NULL, hold_expires_at = NULL, payment_status = NULL
                WHERE id = :slotId""")
                .param("slotId", slotId).update();
    }

    /** Moves the deadline of a hold or a payment window into the past. */
    void expire(long slotId) {
        setDeadline(slotId, -1000);
    }

    /** Expires the hold only if this user still has it. */
    void expireHoldOf(long slotId, long userId) {
        db.sql("""
                UPDATE slots SET hold_expires_at = now() - interval '1 second'
                WHERE id = :slotId AND user_id = :userId AND status = 'HELD'""")
                .param("slotId", slotId).param("userId", userId).update();
    }

    void setDeadline(long slotId, int millisFromNow) {
        db.sql("UPDATE slots SET hold_expires_at = now() + :millis * interval '1 millisecond' WHERE id = :slotId")
                .param("millis", millisFromNow).param("slotId", slotId).update();
    }

    /** Only a slot in PAYING can have a failed payment. */
    void failPayment(long slotId) {
        db.sql("UPDATE slots SET payment_status = 'FAILED' WHERE id = :slotId").param("slotId", slotId).update();
    }

    SlotRow slot(long slotId) {
        return db.sql("SELECT status, user_id, hold_expires_at, payment_status FROM slots WHERE id = :slotId")
                .param("slotId", slotId).query(SlotRow.class).single();
    }

    int slotsOf(long userId) {
        return db.sql("SELECT count(*) FROM slots WHERE user_id = :userId")
                .param("userId", userId).query(Integer.class).single();
    }
}
