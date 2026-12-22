package com.example.app;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;

import com.example.app.TestData.SlotRow;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/** The queries behind the hold and payment flows. The test class is not @Transactional, so every change is committed. */
@SpringBootTest
class SlotRepositoryTest {

    @Autowired
    SlotRepository slots;
    @Autowired
    UserRepository users;
    @Autowired
    JdbcClient db;
    @Autowired
    TransactionTemplate transaction;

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
    void oneOfTwentyThreadsTakesAFreeSlot() throws Exception {
        assertExactlyOneOfTwentyTakes(data.freeSlot());
    }

    @Test
    void oneOfTwentyThreadsTakesAnExpiredHold() throws Exception {
        assertExactlyOneOfTwentyTakes(data.slotWithExpiredHoldOf(userA));
    }

    @Test
    void takeSlotSetsANewDeadlineAndClearsThePayment() {
        long slotId = data.slotBeingPaidBy(userA);
        data.failPayment(slotId);
        data.expire(slotId);

        // Inside one transaction now() does not move, so exactly 480 seconds are left
        long secondsLeft = transaction.execute(tx -> {
            slots.findById(slotId); // Hibernate now remembers the old state; the UPDATE must make it forget
            assertThat(slots.takeSlot(slotId, userB, 480)).isEqualTo(1);
            return slots.findById(slotId).orElseThrow().getSecondsLeft();
        });

        assertThat(secondsLeft).isEqualTo(480);
        assertThat(data.slot(slotId).status()).isEqualTo("HELD");
        assertThat(data.slot(slotId).userId()).isEqualTo(userB);
        assertThat(data.slot(slotId).paymentStatus()).isNull();
    }

    @Test
    void takeSlotRefusesHeldPaidBookedAndStartedSlots() {
        long userC = data.createUser("C");
        for (long slotId : new long[] {data.slotHeldBy(userA), data.slotBeingPaidBy(userC),
                data.slotBookedBy(userA), data.startedSlot()}) {
            SlotRow before = data.slot(slotId);
            assertThat(take(slotId, userB)).isZero();
            assertThat(data.slot(slotId)).isEqualTo(before);
        }
    }

    @Test
    void releaseOtherSlotFreesOnlyTheUsersOtherHold() {
        long booked = data.slotBookedBy(userA);
        long held = data.slotHeldBy(userA);
        long heldByB = data.slotHeldBy(userB);

        assertThat(releaseOther(held, userA)).isZero();
        assertThat(data.slot(held).status()).isEqualTo("HELD");

        assertThat(releaseOther(heldByB, userA)).isEqualTo(1);
        assertThat(data.slot(held)).isEqualTo(new SlotRow("AVAILABLE", null, null, null));
        assertThat(data.slot(booked).status()).isEqualTo("BOOKED");
        assertThat(data.slot(heldByB).status()).isEqualTo("HELD");
    }

    @Test
    void releaseOtherSlotKeepsAPaymentThatIsInProgress() {
        long paying = data.slotBeingPaidBy(userA);
        long requested = data.freeSlot();

        assertThat(releaseOther(requested, userA)).isZero();
        assertThat(data.slot(paying).status()).isEqualTo("PAYING");

        data.expire(paying);
        assertThat(releaseOther(requested, userA)).isEqualTo(1);
        assertThat(data.slot(paying)).isEqualTo(new SlotRow("AVAILABLE", null, null, null));
    }

    @Test
    void onlyTheHolderCanStartPayingAndOnlyInTime() {
        long slotId = data.slotHeldBy(userA);

        assertThat(startPayment(slotId, userB)).isZero();
        data.expire(slotId);
        assertThat(startPayment(slotId, userA)).isZero();
        assertThat(data.slot(slotId).status()).isEqualTo("HELD");

        data.hold(slotId, userA);
        assertThat(startPayment(slotId, userA)).isEqualTo(1);
        assertThat(data.slot(slotId).status()).isEqualTo("PAYING");
        assertThat(startPayment(slotId, userA)).isZero();
    }

    @Test
    void onlyThePayerCanFinishAndOnlyInTime() {
        long slotId = data.slotBeingPaidBy(userA);
        SlotRow paying = data.slot(slotId);

        assertThat(book(slotId, userB)).isZero();
        assertThat(markPaymentFailed(slotId, userB)).isZero();
        assertThat(data.slot(slotId)).isEqualTo(paying);

        assertThat(markPaymentFailed(slotId, userA)).isEqualTo(1);
        assertThat(data.slot(slotId)).isEqualTo(new SlotRow("PAYING", userA, paying.holdExpiresAt(), "FAILED"));

        data.expire(slotId);
        assertThat(book(slotId, userA)).isZero();
        assertThat(markPaymentFailed(slotId, userA)).isZero();

        data.startPaying(slotId, userA);
        assertThat(book(slotId, userA)).isEqualTo(1);
        assertThat(data.slot(slotId)).isEqualTo(new SlotRow("BOOKED", userA, null, "PAID"));
        assertThat(markPaymentFailed(slotId, userA)).isZero();
    }

    @Test
    void overlappingBookingIsFound() {
        data.book(data.freeSlotIn("1 day"), userA);
        long justAfter = data.freeSlotIn("1 day 30 minutes");
        long overlapping = data.freeSlotAtOtherClinicIn("1 day 15 minutes");

        assertThat(slots.findOverlappingBookings(overlapping, userA)).hasSize(1);
        assertThat(slots.findOverlappingBookings(justAfter, userA)).isEmpty();
        assertThat(slots.findOverlappingBookings(overlapping, userB)).isEmpty();
    }

    @Test
    void aHoldIsNotAnOverlappingBooking() {
        data.hold(data.freeSlotIn("1 day"), userA);
        long overlapping = data.freeSlotAtOtherClinicIn("1 day 15 minutes");

        assertThat(slots.findOverlappingBookings(overlapping, userA)).isEmpty();
    }

    @Test
    void lockQueriesLockTheUserTheRequestedSlotAndTheHeldSlotInIdOrder() {
        long requested = data.freeSlot();
        long held = data.slotHeldBy(userA);
        long booked = data.slotBookedBy(userA);
        // Changing a row usually moves it behind the others on disk, so without ORDER BY it would come last
        data.hold(requested, userB);
        data.makeFree(requested);

        transaction.executeWithoutResult(tx -> {
            assertThat(users.lockById(userA)).isPresent();
            assertThat(slots.lockRequestedAndActive(requested, userA)).extracting(Slot::getId)
                    .containsExactly(requested, held);

            // SKIP LOCKED on another connection returns only the rows that nobody has locked
            assertThat(onAnotherConnection("SELECT id FROM users WHERE id IN (:ids) FOR UPDATE SKIP LOCKED",
                    List.of(userA, userB))).containsExactly(userB);
            assertThat(onAnotherConnection("SELECT id FROM slots WHERE id IN (:ids) FOR UPDATE SKIP LOCKED",
                    List.of(held, booked, requested))).containsExactly(booked);
        });
    }

    @Test
    void cleanupSkipsALockedSlotInsteadOfWaitingForIt() {
        long locked = data.slotWithExpiredHoldOf(userA);
        long notLocked = data.slotWithExpiredHoldOf(userB);

        transaction.executeWithoutResult(tx -> {
            slots.lockRequestedAndActive(locked, userA);
            onAnotherThread(() -> transaction.execute(other -> slots.releaseExpired())); // waiting would time out
        });
        assertThat(data.slot(locked).status()).isEqualTo("HELD");
        assertThat(data.slot(notLocked).status()).isEqualTo("AVAILABLE");

        transaction.executeWithoutResult(tx -> slots.releaseExpired());
        assertThat(data.slot(locked).status()).isEqualTo("AVAILABLE");
    }

    @Test
    void findUpcomingLoadsClinicAndDoctorInTheSameQuery() {
        data.freeSlot();

        Slot slot = slots.findUpcoming(data.clinicId, PageRequest.of(0, 20)).getContent().getFirst();

        // There is no open transaction here, so loading them later would throw a LazyInitializationException
        assertThat(slot.getDoctor().getName()).isEqualTo("Test Doctor");
        assertThat(slot.getClinic().getName()).isEqualTo("Test Clinic");
    }

    private void assertExactlyOneOfTwentyTakes(long slotId) throws Exception {
        CyclicBarrier allInTransaction = new CyclicBarrier(20);
        HashSet<Integer> connections = new HashSet<>();
        List<Long> userIds = new ArrayList<>();
        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            long userId = data.createUser("Racer " + i);
            userIds.add(userId);
            tasks.add(() -> transaction.execute(tx -> {
                int connection = db.sql("SELECT pg_backend_pid()").query(Integer.class).single();
                synchronized (connections) {
                    connections.add(connection);
                }
                await(allInTransaction); // nobody updates until 20 transactions are open
                return slots.takeSlot(slotId, userId, 480);
            }));
        }

        List<Integer> rowsChanged = Parallel.run(tasks);

        assertThat(connections).hasSize(20);
        assertThat(rowsChanged).containsOnly(0, 1);
        assertThat(rowsChanged).filteredOn(changed -> changed == 1).hasSize(1);
        assertThat(data.slot(slotId).status()).isEqualTo("HELD");
        assertThat(data.slot(slotId).userId()).isEqualTo(userIds.get(rowsChanged.indexOf(1)));
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("Not all threads arrived", e);
        }
    }

    private List<Long> onAnotherConnection(String sql, List<Long> ids) {
        return onAnotherThread(() -> db.sql(sql).param("ids", ids).query(Long.class).list());
    }

    /** A transaction belongs to its thread, so another thread gets another connection. */
    private static <T> T onAnotherThread(Callable<T> task) {
        try {
            return Parallel.run(List.of(task)).getFirst();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private int take(long slotId, long userId) {
        return transaction.execute(tx -> slots.takeSlot(slotId, userId, 480));
    }

    private int releaseOther(long slotId, long userId) {
        return transaction.execute(tx -> slots.releaseOtherSlot(slotId, userId));
    }

    private int startPayment(long slotId, long userId) {
        return transaction.execute(tx -> slots.startPayment(slotId, userId, 180));
    }

    private int book(long slotId, long userId) {
        return transaction.execute(tx -> slots.bookSlot(slotId, userId));
    }

    private int markPaymentFailed(long slotId, long userId) {
        return transaction.execute(tx -> slots.markPaymentFailed(slotId, userId));
    }
}
