package com.example.app;

import com.example.app.TestData.SlotRow;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SPEC.md test case 31 with the real schedule: the only test where the cleanup job runs by itself.
 * DirtiesContext stops the application afterwards, so that the job cannot help the other tests.
 */
@SpringBootTest(properties = "booking.cleanup-schedule=* * * * * *")
@DirtiesContext
class CleanupScheduleTest {

    @Autowired
    JdbcClient db;

    @AfterEach
    void cleanUp() {
        new TestData(db).cleanUp();
    }

    @Test
    void case31_theJobFreesAnExpiredHoldByItself() throws Exception {
        TestData data = new TestData(db);
        long slotId = data.slotWithExpiredHoldOf(data.createUser("A"));

        Thread.sleep(2500); // this test runs the job every second

        assertThat(data.slot(slotId)).isEqualTo(new SlotRow("AVAILABLE", null, null, null));
    }
}
