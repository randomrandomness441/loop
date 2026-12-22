package com.example.app;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The browse API, with SPEC.md test cases 18 (listing), 20 and 24 (browse). */
@SpringBootTest
@AutoConfigureMockMvc
class BrowseApiTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient db;

    TestData data;
    long userA;
    long userB;

    @BeforeEach
    void setUp() {
        data = new TestData(db);
        userA = data.createUser("A");
        userB = data.createUser("B");
    }

    @AfterEach
    void cleanUp() {
        data.cleanUp();
    }

    @Test
    void usersArePaged() throws Exception {
        // 3 seeded users, then the 2 test users
        mvc.perform(get("/api/users?page=1&size=2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[1].name").value("Test A"))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.hasNext").value(true));
        mvc.perform(get("/api/users"))
                .andExpect(jsonPath("$.items.length()").value(5))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    @Test
    void clinicHasExactlyTheFieldsInTheSpec() throws Exception {
        mvc.perform(get("/api/clinics?page=3&size=1"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"items": [{"id": %d, "name": "Test Clinic", "address": "1 Test Street",
                                    "country": "Testland", "timeZone": "Asia/Kathmandu"}],
                         "page": 3, "size": 1, "hasNext": false}""".formatted(data.clinicId),
                        JsonCompareMode.STRICT));
    }

    @Test
    void case20_slotAt10InNepalIsReturnedInUtcWithItsZone() throws Exception {
        long slotId = db.sql("""
                INSERT INTO slots (clinic_id, doctor_id, starts_at, ends_at, status)
                VALUES (:clinicId, :doctorId, timestamp '2099-01-15 10:00' AT TIME ZONE 'Asia/Kathmandu',
                        timestamp '2099-01-15 10:30' AT TIME ZONE 'Asia/Kathmandu', 'AVAILABLE')
                RETURNING id""")
                .param("clinicId", data.clinicId).param("doctorId", data.doctorId).query(Long.class).single();

        listSlots(userA)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"items": [{"id": %d, "clinicId": %d,
                                    "doctor": {"id": %d, "name": "Test Doctor", "specialty": "Testing"},
                                    "startsAt": "2099-01-15T04:15:00Z", "endsAt": "2099-01-15T04:45:00Z",
                                    "timeZone": "Asia/Kathmandu", "status": "AVAILABLE", "mine": false,
                                    "paymentStatus": null, "secondsLeft": null}],
                         "page": 0, "size": 20, "hasNext": false}"""
                        .formatted(slotId, data.clinicId, data.doctorId), JsonCompareMode.STRICT));
    }

    @Test
    void slotsAreListedEarliestFirstAndPaged() throws Exception {
        int last = (int) data.freeSlotIn("3 days");
        int first = (int) data.freeSlotIn("1 day");
        int second = (int) data.freeSlotIn("2 days");

        mvc.perform(get("/api/clinics/{id}/slots?size=2", data.clinicId).header("X-User-Id", userA))
                .andExpect(jsonPath("$.items[*].id", contains(first, second)))
                .andExpect(jsonPath("$.hasNext").value(true));
        mvc.perform(get("/api/clinics/{id}/slots?size=2&page=1", data.clinicId).header("X-User-Id", userA))
                .andExpect(jsonPath("$.items[*].id", contains(last)))
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    @Test
    void case18_startedSlotIsNotListed() throws Exception {
        data.startedSlot();
        int upcoming = (int) data.freeSlot();

        listSlots(userA).andExpect(jsonPath("$.items[*].id", contains(upcoming)));
    }

    @Test
    void holderSeesTheHoldAndOthersSeeOnlyThatItIsHeld() throws Exception {
        data.slotHeldBy(userA);

        listSlots(userA)
                .andExpect(jsonPath("$.items[0].status").value("HELD"))
                .andExpect(jsonPath("$.items[0].mine").value(true))
                .andExpect(jsonPath("$.items[0].paymentStatus", nullValue()))
                .andExpect(jsonPath("$.items[0].secondsLeft", allOf(greaterThan(280), lessThanOrEqualTo(300))));
        listSlots(userB)
                .andExpect(jsonPath("$.items[0].status").value("HELD"))
                .andExpect(jsonPath("$.items[0].mine").value(false))
                .andExpect(jsonPath("$.items[0].paymentStatus", nullValue()))
                .andExpect(jsonPath("$.items[0].secondsLeft", nullValue()));
    }

    @Test
    void failedPaymentIsShownOnlyToThePayer() throws Exception {
        data.failPayment(data.slotBeingPaidBy(userA));

        listSlots(userA)
                .andExpect(jsonPath("$.items[0].status").value("PAYING"))
                .andExpect(jsonPath("$.items[0].mine").value(true))
                .andExpect(jsonPath("$.items[0].paymentStatus").value("FAILED"))
                .andExpect(jsonPath("$.items[0].secondsLeft", allOf(greaterThan(100), lessThanOrEqualTo(120))));
        listSlots(userB)
                .andExpect(jsonPath("$.items[0].status").value("PAYING"))
                .andExpect(jsonPath("$.items[0].mine").value(false))
                .andExpect(jsonPath("$.items[0].paymentStatus", nullValue()))
                .andExpect(jsonPath("$.items[0].secondsLeft", nullValue()));
    }

    @Test
    void bookedSlotIsMineOnlyForItsUser() throws Exception {
        data.slotBookedBy(userA);

        listSlots(userA)
                .andExpect(jsonPath("$.items[0].status").value("BOOKED"))
                .andExpect(jsonPath("$.items[0].mine").value(true))
                .andExpect(jsonPath("$.items[0].paymentStatus").value("PAID"))
                .andExpect(jsonPath("$.items[0].secondsLeft", nullValue()));
        listSlots(userB)
                .andExpect(jsonPath("$.items[0].status").value("BOOKED"))
                .andExpect(jsonPath("$.items[0].mine").value(false))
                .andExpect(jsonPath("$.items[0].paymentStatus", nullValue()));
    }

    @Test
    void expiredHoldIsListedAsAvailableEvenForItsOldHolder() throws Exception {
        data.slotWithExpiredHoldOf(userA);

        assertFirstSlotLooksFreeTo(userA);
    }

    @Test
    void expiredPaymentIsListedAsAvailableEvenForItsOldPayer() throws Exception {
        long slotId = data.slotBeingPaidBy(userA);
        data.failPayment(slotId);
        data.expire(slotId);

        assertFirstSlotLooksFreeTo(userA);
    }

    @Test
    void oneSlotCanBeReadAgain() throws Exception {
        long slotId = data.slotBookedBy(userA);

        getSlot(slotId, userA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(slotId))
                .andExpect(jsonPath("$.clinicId").value(data.clinicId))
                .andExpect(jsonPath("$.doctor.name").value("Test Doctor"))
                .andExpect(jsonPath("$.status").value("BOOKED"))
                .andExpect(jsonPath("$.mine").value(true))
                .andExpect(jsonPath("$.paymentStatus").value("PAID"));
        getSlot(slotId, userB)
                .andExpect(jsonPath("$.status").value("BOOKED"))
                .andExpect(jsonPath("$.mine").value(false));
    }

    @Test
    void case24_unknownSlotOrUserWhenReadingOneSlot() throws Exception {
        getSlot(999999999, userA)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Slot not found"));
        getSlot(data.freeSlot(), 999999999)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("User not found"));
    }

    @ParameterizedTest
    @CsvSource({
            "page=-1,         page must be greater than or equal to 0",
            "page=2147483647, page must be less than or equal to 1000000",
            "size=0,          size must be greater than or equal to 1",
            "size=101,        size must be less than or equal to 100",
            "page=abc,        page must be a whole number"})
    void case24_invalidPageIsRejectedByEveryList(String query, String detail) throws Exception {
        for (String path : new String[] {"/api/users", "/api/clinics", "/api/clinics/" + data.clinicId + "/slots"}) {
            mvc.perform(get(path + "?" + query).header("X-User-Id", userA))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value(detail));
        }
    }

    @Test
    void case24_missingUserIsRejected() throws Exception {
        mvc.perform(get("/api/clinics/{id}/slots", data.clinicId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("X-User-Id")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"999999999", "0"})
    void case24_unknownUserIsRejected(String userId) throws Exception {
        mvc.perform(get("/api/clinics/{id}/slots", data.clinicId).header("X-User-Id", userId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("User not found"));
    }

    @Test
    void case24_userIdThatIsNotANumberIsRejected() throws Exception {
        mvc.perform(get("/api/clinics/{id}/slots", data.clinicId).header("X-User-Id", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("X-User-Id must be a whole number"));
    }

    @Test
    void case24_unknownClinicIsNotFound() throws Exception {
        mvc.perform(get("/api/clinics/999999999/slots").header("X-User-Id", userA))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Clinic not found"));
    }

    private void assertFirstSlotLooksFreeTo(long userId) throws Exception {
        listSlots(userId)
                .andExpect(jsonPath("$.items[0].status").value("AVAILABLE"))
                .andExpect(jsonPath("$.items[0].mine").value(false))
                .andExpect(jsonPath("$.items[0].paymentStatus", nullValue()))
                .andExpect(jsonPath("$.items[0].secondsLeft", nullValue()));
    }

    private ResultActions getSlot(long slotId, long userId) throws Exception {
        return mvc.perform(get("/api/slots/{id}", slotId).header("X-User-Id", userId));
    }

    private ResultActions listSlots(long userId) throws Exception {
        return mvc.perform(get("/api/clinics/{id}/slots", data.clinicId).header("X-User-Id", userId));
    }
}
