package com.example.app;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;

import com.example.app.TestData.SlotRow;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** SPEC.md test cases 1-18, 21 and 23-35 for hold and payment, over HTTP. Names start with the case number. */
@SpringBootTest
@AutoConfigureMockMvc
class BookingApiTest {

    static final String TAKEN = "This slot was just taken. Please pick another.";
    static final String STARTED = "This slot has already started.";
    static final String PAYING = "You have a payment in progress. Please finish it first.";
    static final String REFUND = "Your payment arrived too late and the slot was released. You will be refunded.";
    static final String TIME_UP = "Your payment time is up. You have not been charged. Please pick a slot again.";
    static final String EXPIRED = "Your hold expired. You have not been charged. Please pick a slot again.";

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient db;
    @Autowired
    BookingService bookingService; // only to run the cleanup job, whose schedule is off in tests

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
    void case01_twentyUsersHoldOneFreeSlot() throws Exception {
        assertExactlyOneOfTwentyUsersGets(data.freeSlot());
    }

    @Test
    void case02_twentyUsersHoldOneExpiredSlot() throws Exception {
        assertExactlyOneOfTwentyUsersGets(data.slotWithExpiredHoldOf(userA));
    }

    @Test
    void case02_twentyUsersHoldOneSlotWithAnExpiredPayment() throws Exception {
        long slotId = data.slotBeingPaidBy(userA);
        data.expire(slotId);
        assertExactlyOneOfTwentyUsersGets(slotId);
    }

    @Test
    void case03_activeHoldCannotBeTaken() throws Exception {
        long slotId = data.slotHeldBy(userA);
        SlotRow before = data.slot(slotId);

        assertConflict(hold(userB, slotId), TAKEN);

        assertThat(data.slot(slotId)).isEqualTo(before);
    }

    @Test
    void case04_bookedSlotCannotBeTaken() throws Exception {
        long slotId = data.slotBookedBy(userA);
        SlotRow before = data.slot(slotId);

        assertConflict(hold(userB, slotId), TAKEN);

        assertThat(data.slot(slotId)).isEqualTo(before);
    }

    @Test
    void case05_abandonedSlotIsListedAsAvailableAndCanBeHeld() throws Exception {
        long slotId = data.freeSlot();
        hold(userA, slotId).andExpect(status().isOk());
        data.expire(slotId);

        mvc.perform(get("/api/clinics/{id}/slots", data.clinicId).header("X-User-Id", userB))
                .andExpect(jsonPath("$.items[0].id").value(slotId))
                .andExpect(jsonPath("$.items[0].status").value("AVAILABLE"));
        hold(userB, slotId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("HELD"))
                .andExpect(jsonPath("$.mine").value(true));
        assertThat(data.slot(slotId).userId()).isEqualTo(userB);
    }

    @Test
    void case06_payingAfterTheHoldExpired() throws Exception {
        long slotId = data.slotWithExpiredHoldOf(userA);
        SlotRow before = data.slot(slotId);

        assertConflict(start(userA, slotId), EXPIRED);

        assertThat(data.slot(slotId)).isEqualTo(before);
    }

    @Test
    void case06_finishingAfterThePaymentWindowExpired() throws Exception {
        long slotId = data.slotBeingPaidBy(userA);
        data.expire(slotId);
        SlotRow before = data.slot(slotId);

        assertConflict(start(userA, slotId), EXPIRED);
        assertConflict(finish(userA, slotId, true), REFUND);
        assertConflict(finish(userA, slotId, false), TIME_UP);

        assertThat(data.slot(slotId)).isEqualTo(before);
    }

    @Test
    void case07_latePaymentAfterTheSlotWasTakenOver() throws Exception {
        long slotId = data.slotWithExpiredHoldOf(userA);
        hold(userB, slotId).andExpect(status().isOk());
        SlotRow holdOfB = data.slot(slotId);

        assertConflict(start(userA, slotId), EXPIRED);

        assertThat(holdOfB.userId()).isEqualTo(userB);
        assertThat(data.slot(slotId)).isEqualTo(holdOfB);
    }

    @Test
    void case08_payingForSomeoneElsesSlot() throws Exception {
        long slotId = data.slotHeldBy(userA);
        SlotRow held = data.slot(slotId);
        assertConflict(start(userB, slotId), EXPIRED);
        assertConflict(finish(userB, slotId, true), REFUND);
        assertThat(data.slot(slotId)).isEqualTo(held);

        data.startPaying(slotId, userA);
        SlotRow paying = data.slot(slotId);
        assertConflict(start(userB, slotId), EXPIRED);
        assertConflict(finish(userB, slotId, true), REFUND);
        assertConflict(finish(userB, slotId, false), TIME_UP);
        assertThat(data.slot(slotId)).isEqualTo(paying);
    }

    @Test
    void case09_payingWithoutAHold() throws Exception {
        long slotId = data.freeSlot();

        assertConflict(start(userA, slotId), EXPIRED);
        assertConflict(finish(userA, slotId, true), REFUND);

        assertThat(data.slot(slotId).status()).isEqualTo("AVAILABLE");
    }

    @Test
    void case10_doubleClickOnPayment() throws Exception {
        long slotId = data.slotBeingPaidBy(userA);

        List<MockHttpServletResponse> responses = Parallel.run(List.of(
                () -> response(finish(userA, slotId, true)),
                () -> response(finish(userA, slotId, true))));

        for (MockHttpServletResponse response : responses) {
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(response.getContentAsString()).contains("\"BOOKED\"");
        }
        assertThat(data.slot(slotId)).isEqualTo(new SlotRow("BOOKED", userA, null, "PAID"));
        assertThat(data.slotsOf(userA)).isEqualTo(1);
    }

    @Test
    void case10_payingAgainReturnsTheBookingWhateverTheBodySays() throws Exception {
        long slotId = data.slotBookedBy(userA);

        for (ResultActions result : List.of(start(userA, slotId), finish(userA, slotId, false))) {
            result.andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("BOOKED"))
                    .andExpect(jsonPath("$.paymentStatus").value("PAID"));
        }
        assertThat(data.slot(slotId)).isEqualTo(new SlotRow("BOOKED", userA, null, "PAID"));
    }

    @Test
    void case11_doubleClickOnHoldDoesNotExtendIt() throws Exception {
        long slotId = data.freeSlot();
        hold(userA, slotId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(slotId))
                .andExpect(jsonPath("$.status").value("HELD"))
                .andExpect(jsonPath("$.mine").value(true))
                .andExpect(jsonPath("$.paymentStatus", nullValue()))
                .andExpect(jsonPath("$.secondsLeft", allOf(greaterThan(460), lessThanOrEqualTo(480))));
        SlotRow firstHold = data.slot(slotId);

        List<MockHttpServletResponse> responses = Parallel.run(List.of(
                () -> response(hold(userA, slotId)),
                () -> response(hold(userA, slotId))));

        assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactly(200, 200);
        assertThat(data.slot(slotId)).isEqualTo(firstHold);
    }

    @Test
    void case12_failedPaymentCanBeRetriedWithTheTimeLeft() throws Exception {
        long slotId = data.slotHeldBy(userA);
        start(userA, slotId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAYING"))
                .andExpect(jsonPath("$.mine").value(true))
                .andExpect(jsonPath("$.paymentStatus", nullValue()))
                .andExpect(jsonPath("$.secondsLeft", allOf(greaterThan(160), lessThanOrEqualTo(180))));
        SlotRow paying = data.slot(slotId);

        finish(userA, slotId, false)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAYING"))
                .andExpect(jsonPath("$.mine").value(true))
                .andExpect(jsonPath("$.paymentStatus").value("FAILED"));
        assertThat(data.slot(slotId)).isEqualTo(new SlotRow("PAYING", userA, paying.holdExpiresAt(), "FAILED"));

        assertConflict(hold(userB, slotId), TAKEN);

        finish(userA, slotId, true)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("BOOKED"))
                .andExpect(jsonPath("$.secondsLeft", nullValue()));
        assertThat(data.slot(slotId)).isEqualTo(new SlotRow("BOOKED", userA, null, "PAID"));
    }

    @Test
    void case13_oneUserHoldsTwoSlotsAtOnce() throws Exception {
        long slot1 = data.freeSlot();
        long slot2 = data.freeSlot();

        List<MockHttpServletResponse> responses = Parallel.run(List.of(
                () -> response(hold(userA, slot1)),
                () -> response(hold(userA, slot2))));

        assertThat(responses).extracting(MockHttpServletResponse::getStatus).isSubsetOf(200, 409).contains(200);
        assertThat(data.slotsOf(userA)).isEqualTo(1);
    }

    @Test
    void case14_userBooksSeveralSlotsThatDoNotOverlap() throws Exception {
        long at10 = data.freeSlotIn("1 day 10 hours");
        long at16 = data.freeSlotIn("1 day 16 hours");
        long at1030 = data.freeSlotIn("1 day 10 hours 30 minutes");

        for (long slotId : new long[] {at10, at16, at1030}) {
            hold(userA, slotId).andExpect(status().isOk());
            start(userA, slotId).andExpect(status().isOk());
            finish(userA, slotId, true).andExpect(status().isOk());
        }

        for (long slotId : new long[] {at10, at16, at1030}) {
            assertThat(data.slot(slotId)).isEqualTo(new SlotRow("BOOKED", userA, null, "PAID"));
        }
    }

    @Test
    void case15_userChangesSlot() throws Exception {
        long slot1 = data.slotHeldBy(userA);
        long slot2 = data.freeSlot();

        hold(userA, slot2).andExpect(status().isOk());

        assertThat(data.slot(slot1)).isEqualTo(new SlotRow("AVAILABLE", null, null, null));
        assertThat(data.slot(slot2).status()).isEqualTo("HELD");
        assertThat(data.slot(slot2).userId()).isEqualTo(userA);
    }

    @Test
    void case15_userChangesToASlotThatOverlapsTheOldHold() throws Exception {
        long slot1 = data.freeSlotIn("1 day");
        data.hold(slot1, userA);
        long slot2 = data.freeSlotAtOtherClinicIn("1 day 15 minutes");

        hold(userA, slot2).andExpect(status().isOk());

        assertThat(data.slot(slot1)).isEqualTo(new SlotRow("AVAILABLE", null, null, null));
        assertThat(data.slot(slot2).userId()).isEqualTo(userA);
    }

    @Test
    void case16_userChangesToATakenSlotAndKeepsTheOldHold() throws Exception {
        long slot1 = data.slotHeldBy(userA);
        long slot2 = data.slotHeldBy(userB);
        SlotRow holdOfA = data.slot(slot1);
        SlotRow holdOfB = data.slot(slot2);

        assertConflict(hold(userA, slot2), TAKEN);

        assertThat(data.slot(slot1)).isEqualTo(holdOfA);
        assertThat(data.slot(slot2)).isEqualTo(holdOfB);
    }

    @Test
    void case17_twoUsersSwapSlotsWithoutADeadlock() throws Exception {
        long slot1 = data.slotHeldBy(userA);
        long slot2 = data.slotHeldBy(userB);

        for (int i = 0; i < 50; i++) {
            List<MockHttpServletResponse> responses = Parallel.run(List.of(
                    () -> response(hold(userA, slot2)),
                    () -> response(hold(userB, slot1))));

            assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactly(409, 409);
            assertThat(data.slot(slot1).userId()).isEqualTo(userA);
            assertThat(data.slot(slot2).userId()).isEqualTo(userB);
        }
    }

    @Test
    void case18_startedSlotCannotBeHeld() throws Exception {
        long slotId = data.startedSlot();

        assertConflict(hold(userA, slotId), STARTED);

        assertThat(data.slot(slotId).status()).isEqualTo("AVAILABLE");
    }

    @Test
    void case21_failedPaymentThenExpiryThenSomeoneElseHolds() throws Exception {
        long slotId = data.slotBeingPaidBy(userA);
        finish(userA, slotId, false).andExpect(status().isOk());
        data.expire(slotId);

        hold(userB, slotId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("HELD"))
                .andExpect(jsonPath("$.paymentStatus", nullValue()));
        SlotRow holdOfB = data.slot(slotId);
        assertThat(holdOfB.userId()).isEqualTo(userB);
        assertThat(holdOfB.paymentStatus()).isNull();

        assertConflict(finish(userA, slotId, false), TIME_UP);
        assertThat(data.slot(slotId)).isEqualTo(holdOfB);
    }

    @Test
    void case23_slotOverlappingABookingAtAnotherClinicCannotBeHeld() throws Exception {
        long booked = data.freeSlotIn("1 day");
        data.book(booked, userA);
        long overlapping = data.freeSlotAtOtherClinicIn("1 day 15 minutes");
        // The message names the booking in its own clinic's time zone, not the one of the requested slot
        String bookedTime = db.sql("""
                SELECT to_char(starts_at AT TIME ZONE 'Asia/Kathmandu', 'FMDD Mon, HH24:MI') FROM slots WHERE id = :id""")
                .param("id", booked).query(String.class).single();

        assertConflict(hold(userA, overlapping), "You already have a booking at this time: Test Clinic, "
                + bookedTime + " (Asia/Kathmandu).");

        assertThat(data.slot(overlapping).status()).isEqualTo("AVAILABLE");
    }

    @Test
    void case23_anotherUserCanHoldASlotAtTheSameTime() throws Exception {
        data.book(data.freeSlotIn("1 day"), userA);
        long overlapping = data.freeSlotAtOtherClinicIn("1 day 15 minutes");

        hold(userB, overlapping).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("HELD"));
    }

    @Test
    void case24_unknownUser() throws Exception {
        long slotId = data.freeSlot();

        for (ResultActions result : List.of(
                hold(999999999, slotId), start(999999999, slotId), finish(999999999, slotId, true),
                release(999999999, slotId))) {
            result.andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail").value("User not found"));
        }
    }

    @Test
    void case24_missingUser() throws Exception {
        long slotId = data.freeSlot();

        for (String action : List.of("hold", "payment/start", "payment/finish", "release")) {
            mvc.perform(post("/api/slots/" + slotId + "/" + action)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"success\": true}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail", containsString("X-User-Id")));
        }
    }

    @Test
    void case24_unknownSlot() throws Exception {
        for (ResultActions result : List.of(
                hold(userA, 999999999), start(userA, 999999999), finish(userA, 999999999, true),
                release(userA, 999999999))) {
            result.andExpect(status().isNotFound()).andExpect(jsonPath("$.detail").value("Slot not found"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{\"success\": \"maybe\"}", "not json"})
    void case24_missingOrUnreadablePaymentBody(String body) throws Exception {
        assertBodyIsRejected(body, "The request body is missing or not valid");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"success\": null}"})
    void case24_paymentBodyWithoutAResult(String body) throws Exception {
        assertBodyIsRejected(body, "success must be true or false");
    }

    @Test
    void case25_payNowJustBeforeTheHoldEnds() throws Exception {
        long slotId = data.slotHeldBy(userA);
        data.setDeadline(slotId, 1000);
        start(userA, slotId).andExpect(status().isOk());
        Thread.sleep(1100); // the old hold deadline really passes

        assertConflict(hold(userB, slotId), TAKEN);
        finish(userA, slotId, true)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("BOOKED"));
        assertThat(data.slot(slotId)).isEqualTo(new SlotRow("BOOKED", userA, null, "PAID"));
    }

    @Test
    void case26_repeatedPayNowDoesNotMoveTheDeadline() throws Exception {
        long slotId = data.slotHeldBy(userA);
        start(userA, slotId).andExpect(status().isOk());
        SlotRow firstStart = data.slot(slotId);

        List<MockHttpServletResponse> responses = Parallel.run(List.of(
                () -> response(start(userA, slotId)),
                () -> response(start(userA, slotId))));

        assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactly(200, 200);
        assertThat(data.slot(slotId)).isEqualTo(firstStart);
    }

    @Test
    void case26_holdingASlotYouArePayingForChangesNothing() throws Exception {
        long slotId = data.slotBeingPaidBy(userA);
        SlotRow before = data.slot(slotId);

        hold(userA, slotId).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PAYING"));

        assertThat(data.slot(slotId)).isEqualTo(before);
    }

    @Test
    void case27_paymentArrivesAfterTheSlotWasTakenOver() throws Exception {
        long slotId = data.slotBeingPaidBy(userA);
        data.expire(slotId);
        hold(userB, slotId).andExpect(status().isOk());
        SlotRow holdOfB = data.slot(slotId);

        assertConflict(finish(userA, slotId, true), REFUND);

        assertThat(holdOfB.userId()).isEqualTo(userB);
        assertThat(data.slot(slotId)).isEqualTo(holdOfB);
    }

    @Test
    void case28_pickingAnotherSlotWhilePaying() throws Exception {
        long slot1 = data.slotBeingPaidBy(userA);
        long slot2 = data.freeSlot();
        SlotRow before = data.slot(slot1);

        assertConflict(hold(userA, slot2), PAYING);
        assertThat(data.slot(slot1)).isEqualTo(before);
        assertThat(data.slot(slot2).status()).isEqualTo("AVAILABLE");

        data.expire(slot1);
        hold(userA, slot2).andExpect(status().isOk());
        assertThat(data.slot(slot1).status()).isEqualTo("AVAILABLE");
        assertThat(data.slot(slot2).userId()).isEqualTo(userA);
    }

    @Test
    void case29_finishWithoutStart() throws Exception {
        long slotId = data.slotHeldBy(userA);
        SlotRow before = data.slot(slotId);

        assertConflict(finish(userA, slotId, true), REFUND);
        assertConflict(finish(userA, slotId, false), TIME_UP);

        assertThat(data.slot(slotId)).isEqualTo(before);
    }

    @Test
    void case30_payAndTakeOverAtTheSameMoment() throws Exception {
        for (int i = 0; i < 50; i++) {
            long slotId = data.slotBeingPaidBy(userA);
            data.setDeadline(slotId, i % 10); // 0 to 9 ms from now, so the deadline falls around the requests

            List<MockHttpServletResponse> responses = Parallel.run(List.of(
                    () -> response(finish(userA, slotId, true)),
                    () -> response(hold(userB, slotId))));
            int payment = responses.get(0).getStatus();
            int takeOver = responses.get(1).getStatus();

            assertThat(List.of(payment, takeOver)).isIn(List.of(200, 409), List.of(409, 200), List.of(409, 409));
            if (payment == 200) {
                assertThat(data.slot(slotId)).isEqualTo(new SlotRow("BOOKED", userA, null, "PAID"));
            } else if (takeOver == 200) {
                assertThat(data.slot(slotId).status()).isEqualTo("HELD");
                assertThat(data.slot(slotId).userId()).isEqualTo(userB);
            } else {
                assertThat(data.slot(slotId).status()).isEqualTo("PAYING"); // nobody won; it has just expired
            }
            data.makeFree(slotId);
        }
    }

    @Test
    void case31_nobodyComesBackAfterAHold() throws Exception {
        long slotId = data.freeSlot();
        hold(userA, slotId).andExpect(status().isOk());
        data.expire(slotId);

        bookingService.releaseExpired();

        assertThat(data.slot(slotId)).isEqualTo(new SlotRow("AVAILABLE", null, null, null));
    }

    @Test
    void case31_nobodyComesBackAfterAFailedPayment() throws Exception {
        long slotId = data.slotBeingPaidBy(userA);
        finish(userA, slotId, false).andExpect(status().isOk());
        data.expire(slotId);

        bookingService.releaseExpired();

        assertThat(data.slot(slotId)).isEqualTo(new SlotRow("AVAILABLE", null, null, null));
        assertConflict(finish(userA, slotId, true), REFUND);
    }

    @Test
    void case32_cleanupTouchesOnlyExpiredSlots() {
        List<Long> slotIds = List.of(data.slotHeldBy(userA), data.slotBeingPaidBy(userB), data.slotBookedBy(userA));
        List<SlotRow> before = slotIds.stream().map(data::slot).toList();

        bookingService.releaseExpired();

        assertThat(slotIds.stream().map(data::slot).toList()).isEqualTo(before);
    }

    @Test
    void case33_cleanupDuringHoldsSwapsAndPayments() throws Exception {
        long slot1 = data.freeSlot();
        long slot2 = data.freeSlot();
        long payer = data.createUser("Payer");
        List<Long> booked = new ArrayList<>();
        AtomicInteger usersRunning = new AtomicInteger(3);

        List<Set<Integer>> statuses = Parallel.run(List.of(
                () -> whileCounted(usersRunning, () -> swapAndExpire(userA, slot1, slot2)),
                () -> whileCounted(usersRunning, () -> swapAndExpire(userB, slot2, slot1)),
                () -> whileCounted(usersRunning, () -> payAtTheDeadline(payer, booked)),
                () -> {
                    while (usersRunning.get() > 0) {
                        bookingService.releaseExpired(); // a deadlock would throw here
                    }
                    return Set.<Integer>of();
                }));

        assertThat(statuses).allSatisfy(seen -> assertThat(seen).isSubsetOf(200, 409));
        assertThat(booked).isNotEmpty();
        for (long slotId : booked) {
            assertThat(data.slot(slotId)).isEqualTo(new SlotRow("BOOKED", payer, null, "PAID"));
        }
    }

    /** Counts down when the task ends, also when it fails, so that the cleanup loop always stops. */
    private static <T> T whileCounted(AtomicInteger running, Callable<T> task) throws Exception {
        try {
            return task.call();
        } finally {
            running.decrementAndGet();
        }
    }

    private Set<Integer> swapAndExpire(long userId, long firstSlot, long secondSlot) throws Exception {
        Set<Integer> statuses = new HashSet<>();
        for (int i = 0; i < 100; i++) {
            long slotId = i % 2 == 0 ? firstSlot : secondSlot;
            statuses.add(response(hold(userId, slotId)).getStatus());
            if (i % 3 == 0) {
                data.expireHoldOf(slotId, userId);
            }
        }
        return statuses;
    }

    private Set<Integer> payAtTheDeadline(long userId, List<Long> booked) throws Exception {
        Set<Integer> statuses = new HashSet<>();
        for (int i = 0; i < 50; i++) {
            long slotId = data.slotBeingPaidBy(userId);
            data.setDeadline(slotId, i % 10);
            int status = response(finish(userId, slotId, true)).getStatus();
            statuses.add(status);
            if (status == 200) {
                booked.add(slotId);
            } else {
                data.makeFree(slotId);
            }
        }
        return statuses;
    }

    @Test
    void case34_releaseAtZeroFreesAnExpiredHold() throws Exception {
        assertReleaseFrees(data.slotWithExpiredHoldOf(userA));
    }

    @Test
    void case34_releaseAtZeroFreesAnExpiredPayment() throws Exception {
        long slotId = data.slotBeingPaidBy(userA);
        data.failPayment(slotId);
        data.expire(slotId);
        assertReleaseFrees(slotId);
    }

    private void assertReleaseFrees(long slotId) throws Exception {
        for (int i = 0; i < 2; i++) { // repeating it does no harm
            release(userA, slotId)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(slotId))
                    .andExpect(jsonPath("$.status").value("AVAILABLE"))
                    .andExpect(jsonPath("$.mine").value(false));
            assertThat(data.slot(slotId)).isEqualTo(new SlotRow("AVAILABLE", null, null, null));
        }
    }

    @Test
    void case35_releaseKeepsAnActiveHold() throws Exception {
        assertReleaseChangesNothing(data.slotHeldBy(userA), "HELD", true);
    }

    @Test
    void case35_releaseKeepsAnActivePayment() throws Exception {
        assertReleaseChangesNothing(data.slotBeingPaidBy(userA), "PAYING", true);
    }

    @Test
    void case35_releaseKeepsABooking() throws Exception {
        assertReleaseChangesNothing(data.slotBookedBy(userA), "BOOKED", true);
    }

    @Test
    void case35_releaseIgnoresSomeoneElsesExpiredHold() throws Exception {
        assertReleaseChangesNothing(data.slotWithExpiredHoldOf(userB), "AVAILABLE", false);
    }

    @Test
    void case35_releaseAfterSomeoneElseTookTheSlot() throws Exception {
        long slotId = data.slotWithExpiredHoldOf(userA);
        hold(userB, slotId).andExpect(status().isOk());
        assertReleaseChangesNothing(slotId, "HELD", false);
    }

    private void assertReleaseChangesNothing(long slotId, String status, boolean mine) throws Exception {
        SlotRow before = data.slot(slotId);

        release(userA, slotId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.mine").value(mine));

        assertThat(data.slot(slotId)).isEqualTo(before);
    }

    private void assertBodyIsRejected(String body, String detail) throws Exception {
        long slotId = data.slotBeingPaidBy(userA);
        SlotRow before = data.slot(slotId);

        mvc.perform(post("/api/slots/{id}/payment/finish", slotId).header("X-User-Id", userA)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(detail));

        assertThat(data.slot(slotId)).isEqualTo(before);
    }

    private void assertExactlyOneOfTwentyUsersGets(long slotId) throws Exception {
        List<Long> users = new ArrayList<>();
        List<Callable<MockHttpServletResponse>> requests = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            long userId = data.createUser("Racer " + i);
            users.add(userId);
            requests.add(() -> response(hold(userId, slotId)));
        }

        List<MockHttpServletResponse> responses = Parallel.run(requests);

        List<Long> winners = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            if (responses.get(i).getStatus() == 200) {
                winners.add(users.get(i));
            } else {
                assertThat(responses.get(i).getStatus()).isEqualTo(409);
                assertThat(responses.get(i).getContentAsString()).contains(TAKEN);
            }
        }
        assertThat(winners).hasSize(1);
        assertThat(data.slot(slotId).status()).isEqualTo("HELD");
        assertThat(data.slot(slotId).userId()).isEqualTo(winners.getFirst());
    }

    private ResultActions hold(long userId, long slotId) throws Exception {
        return mvc.perform(post("/api/slots/{id}/hold", slotId).header("X-User-Id", userId));
    }

    private ResultActions start(long userId, long slotId) throws Exception {
        return mvc.perform(post("/api/slots/{id}/payment/start", slotId).header("X-User-Id", userId));
    }

    private ResultActions finish(long userId, long slotId, boolean success) throws Exception {
        return mvc.perform(post("/api/slots/{id}/payment/finish", slotId).header("X-User-Id", userId)
                .contentType(MediaType.APPLICATION_JSON).content("{\"success\": " + success + "}"));
    }

    private ResultActions release(long userId, long slotId) throws Exception {
        return mvc.perform(post("/api/slots/{id}/release", slotId).header("X-User-Id", userId));
    }

    private static MockHttpServletResponse response(ResultActions result) {
        return result.andReturn().getResponse();
    }

    private static void assertConflict(ResultActions result, String detail) throws Exception {
        result.andExpect(status().isConflict()).andExpect(jsonPath("$.detail").value(detail));
    }
}
