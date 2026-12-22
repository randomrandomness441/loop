package com.example.app;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** SPEC.md test cases 19, 22 and 23 (SQL part): the database itself rejects bad rows. */
@SpringBootTest
class SchemaTest {

    @Autowired
    JdbcClient db;

    TestData data;
    long userId;

    @BeforeEach
    void setUp() {
        data = new TestData(db);
        userId = data.createUser("A");
    }

    @AfterEach
    void cleanUp() {
        data.cleanUp();
    }

    @ParameterizedTest(name = "{0}, user {1}, expiry {2}, payment {3}")
    @CsvSource({
            "AVAILABLE, false, false, ",
            "HELD,      true,  true,  ",
            "PAYING,    true,  true,  ",
            "PAYING,    true,  true,  FAILED",
            "BOOKED,    true,  false, PAID"})
    void case19_validCombinationsAreAccepted(String status, boolean user, boolean expiry, String payment) {
        assertThatCode(() -> insert(status, user, expiry, payment)).doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "{0}, user {1}, expiry {2}, payment {3}")
    @CsvSource({
            "AVAILABLE, true,  false, ",
            "AVAILABLE, false, true,  ",
            "AVAILABLE, false, false, FAILED",
            "HELD,      false, true,  ",
            "HELD,      true,  false, ",
            "HELD,      true,  true,  FAILED",
            "HELD,      true,  true,  PAID",
            "PAYING,    false, true,  ",
            "PAYING,    true,  false, ",
            "PAYING,    true,  true,  PAID",
            "PAYING,    true,  true,  OTHER",
            "BOOKED,    false, false, PAID",
            "BOOKED,    true,  true,  PAID",
            "BOOKED,    true,  false, ",
            "BOOKED,    true,  false, FAILED",
            "OTHER,     false, false, "})
    void case19_disagreeingColumnsAreRejected(String status, boolean user, boolean expiry, String payment) {
        assertRejectedBy("slots_columns_agree", () -> insert(status, user, expiry, payment));
    }

    @Test
    void case22_sameClinicSameTimeIsRejected() {
        data.freeSlot();
        long otherDoctor = data.createDoctor("Test Doctor 2");
        assertRejectedBy("slots_clinic_id_starts_at_key", () -> copySlots(data.clinicId, otherDoctor));
    }

    @Test
    void case22_sameDoctorSameTimeIsRejected() {
        data.freeSlot();
        long otherClinic = data.createClinic("Test Clinic 2", "Europe/London");
        assertRejectedBy("slots_doctor_id_starts_at_key", () -> copySlots(otherClinic, data.doctorId));
    }

    @Test
    void case23_overlappingSlotsOfOneUserAreRejected() {
        data.book(data.freeSlotIn("1 day"), userId);
        long overlapping = data.freeSlotAtOtherClinicIn("1 day 15 minutes");

        assertRejectedBy("slots_no_overlap_per_user", () -> data.book(overlapping, userId));
        assertRejectedBy("slots_no_overlap_per_user", () -> data.hold(overlapping, userId));
        assertThatCode(() -> data.book(overlapping, data.createUser("B"))).doesNotThrowAnyException();
    }

    @Test
    void slotsThatOnlyTouchAreAccepted() {
        data.book(data.freeSlotIn("1 day"), userId);
        data.book(data.freeSlotIn("1 day 30 minutes"), userId);
        data.hold(data.freeSlotIn("1 day 60 minutes"), userId);

        assertThat(data.slotsOf(userId)).isEqualTo(3);
    }

    @Test
    void oneUserCannotHoldOrPayForTwoSlotsAtOnce() {
        data.slotHeldBy(userId);
        assertRejectedBy("slots_one_active_per_user", () -> data.slotHeldBy(userId));
        assertRejectedBy("slots_one_active_per_user", () -> data.slotBeingPaidBy(userId));
    }

    @Test
    void slotThatIsNot30MinutesLongIsRejected() {
        long slotId = data.freeSlot();
        assertRejectedBy("slots_last_30_minutes", () ->
                db.sql("UPDATE slots SET ends_at = ends_at + interval '1 minute' WHERE id = :id")
                        .param("id", slotId).update());
    }

    @Test
    void seedSlotsAreInWorkingHoursOfEachClinic() {
        assertThat(db.sql("""
                SELECT c.time_zone || ' ' || count(*)
                       || ' ' || min((s.starts_at AT TIME ZONE c.time_zone)::time)
                       || ' ' || max((s.starts_at AT TIME ZONE c.time_zone)::time)
                       || ' ' || count(DISTINCT s.doctor_id)
                FROM slots s JOIN clinics c ON c.id = s.clinic_id
                WHERE c.name NOT LIKE 'Test %'
                GROUP BY c.id""").query(String.class).list())
                .containsExactlyInAnyOrder(
                        "Asia/Kolkata 480 09:00:00 16:30:00 1",
                        "Asia/Kathmandu 480 09:00:00 16:30:00 1",
                        "Europe/London 480 09:00:00 16:30:00 1");
    }

    private void assertRejectedBy(String constraint, Runnable change) {
        assertThatThrownBy(change::run)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }

    private void insert(String status, boolean user, boolean expiry, String payment) {
        db.sql("""
                INSERT INTO slots (clinic_id, doctor_id, starts_at, ends_at, status,
                                   user_id, hold_expires_at, payment_status)
                VALUES (:clinicId, :doctorId, now(), now() + interval '30 minutes', :status,
                        CAST(:userId AS bigint), CASE WHEN :expiry THEN now() END, CAST(:payment AS text))""")
                .param("clinicId", data.clinicId).param("doctorId", data.doctorId)
                .param("status", status).param("userId", user ? userId : null)
                .param("expiry", expiry).param("payment", payment)
                .update();
    }

    /** Inserts the test clinic's slots again, at the same times, for the given clinic and doctor. */
    private void copySlots(long clinicId, long doctorId) {
        db.sql("""
                INSERT INTO slots (clinic_id, doctor_id, starts_at, ends_at, status)
                SELECT :clinicId, :doctorId, starts_at, ends_at, 'AVAILABLE' FROM slots WHERE clinic_id = :from""")
                .param("clinicId", clinicId).param("doctorId", doctorId).param("from", data.clinicId)
                .update();
    }
}
