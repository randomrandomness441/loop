import static io.gatling.javaapi.core.CoreDsl.*;
import static io.gatling.javaapi.http.HttpDsl.*;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import io.gatling.javaapi.core.ChainBuilder;
import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Session;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;
import io.gatling.javaapi.http.HttpRequestActionBuilder;

/** The "Load test" section of SPEC.md. Started by run.sh, which sets up the database and checks it afterwards. */
public class BookingSimulation extends Simulation {

    static final int USERS = Integer.getInteger("users", 600);
    static final Duration RUN_TIME = Duration.ofSeconds(Integer.getInteger("runSeconds", 60));
    static final Duration HOLD_TIME = Duration.ofSeconds(Integer.getInteger("holdSeconds", 3));
    static final Duration PAYMENT_TIME = Duration.ofSeconds(Integer.getInteger("paymentSeconds", 2));
    static final Duration MARGIN = Duration.ofMillis(500);

    // The ids that seed.sql creates
    static final int POPULAR_CLINIC = 1;
    static final int OTHER_CLINICS = 5;
    static final int QUIET_CLINIC = 7;
    static final int LONE_USER = 1000;

    static final String EXPIRED = "Your hold expired. You have not been charged. Please pick a slot again.";
    static final String REFUND = "Your payment arrived too late and the slot was released. You will be refunded.";
    static final String TIME_UP = "Your payment time is up. You have not been charged. Please pick a slot again.";
    static final String PAYING = "You have a payment in progress. Please finish it first.";
    static final Set<String> KNOWN_CONFLICTS = Set.of(
            "This slot was just taken. Please pick another.",
            "You already have a booking at this time.",
            "This slot has already started.",
            EXPIRED, REFUND, TIME_UP, PAYING);

    static final Pattern STATUS = Pattern.compile("\"status\":\"([A-Z]+)\"");
    static final Pattern DETAIL = Pattern.compile("\"detail\":\"([^\"]*)\"");
    static final Pattern SLOT_ID = Pattern.compile("^\\{\"id\":(\\d+)");

    final Map<String, AtomicInteger> conflicts = new ConcurrentHashMap<>();
    final Map<String, AtomicInteger> successes = new ConcurrentHashMap<>();
    final PrintWriter confirmedBookings = openFile(System.getProperty("confirmedFile", "target/confirmed.csv"));

    final HttpProtocolBuilder http = io.gatling.javaapi.http.HttpDsl.http
            .baseUrl(System.getProperty("baseUrl", "http://localhost:8081"))
            .header("X-User-Id", "#{userId}")
            .contentTypeHeader("application/json")
            .disableCaching();

    // ---- requests ----

    static ChainBuilder browse(String name, String clinicId, String page, String itemsPath) {
        return exec(http(name).get("/api/clinics/" + clinicId + "/slots?size=100&page=" + page)
                .check(status().is(200))
                .check(jsonPath(itemsPath).findRandom().saveAs("slotId")));
    }

    /** Any 200, or a 409 whose message is in SPEC.md. Everything else counts as an error and fails the run. */
    HttpRequestActionBuilder request(String name, String path, String body) {
        return http(name).post("/api/slots/" + path).body(StringBody(body))
                .check(status().in(200, 409))
                .check(bodyString().transformWithSession(this::record).is("ok"));
    }

    HttpRequestActionBuilder hold(String slotId) {
        return request("hold", slotId + "/hold", "").check(status().saveAs("holdStatus"));
    }

    HttpRequestActionBuilder start(String name) {
        return request(name, "#{slotId}/payment/start", "");
    }

    HttpRequestActionBuilder finish(String name, boolean success) {
        return request(name, "#{slotId}/payment/finish", "{\"success\": " + success + "}");
    }

    static HttpRequestActionBuilder mustConflict(HttpRequestActionBuilder request, String message) {
        return request.check(status().is(409)).check(jsonPath("$.detail").is(message));
    }

    /** Counts 409s by message, and writes down every booking that a user was told about. */
    String record(String body, Session session) {
        Matcher detail = DETAIL.matcher(body);
        if (detail.find()) {
            // This message also names the booking. Leave that out, so that all of them are counted together
            String message = detail.group(1).replaceFirst("^(You already have a booking at this time): .*", "$1.");
            conflicts.computeIfAbsent(message, key -> new AtomicInteger()).incrementAndGet();
            return KNOWN_CONFLICTS.contains(message) ? "ok" : "unexpected: " + body;
        }
        Matcher status = STATUS.matcher(body);
        Matcher slotId = SLOT_ID.matcher(body);
        if (!status.find() || !slotId.find()) {
            return "unexpected: " + body;
        }
        boolean mine = body.contains("\"mine\":true");
        successes.computeIfAbsent(status.group(1) + (mine ? ", mine" : ", not mine"), key -> new AtomicInteger())
                .incrementAndGet();
        if (status.group(1).equals("BOOKED") && mine) {
            confirmedBookings.println(session.getInt("userId") + "," + slotId.group(1));
        }
        return "ok";
    }

    // ---- what a user can do after getting a hold ----

    final ChainBuilder payNormally = exec(start("start"), finish("finish", true));

    final ChainBuilder doubleClick = exec(
            // Gatling sends the requests in resources() at the same time
            start("start").resources(start("start (double-click)"), start("start (double-click)")),
            finish("finish", false).resources(
                    finish("finish (double-click)", true), finish("finish (double-click)", true)));

    final ChainBuilder failThenRetry = exec(
            start("start"), finish("finish", false), finish("finish", false), finish("finish", true));

    final ChainBuilder abandonHold = pause(HOLD_TIME.plus(MARGIN));

    final ChainBuilder startTooLate = pause(HOLD_TIME.plus(MARGIN))
            .exec(mustConflict(start("start too late"), EXPIRED));

    final ChainBuilder abandonPayment = exec(start("start"), finish("finish", false));

    HttpRequestActionBuilder release(String name) {
        return request(name, "#{slotId}/release", "").check(status().is(200));
    }

    /** What the page does when its countdown reaches zero. Other users are trying to take the slot meanwhile. */
    final ChainBuilder releaseHoldAtZero = pause(HOLD_TIME.minusMillis(30), HOLD_TIME.plusMillis(30))
            .exec(release("release"));

    final ChainBuilder releasePaymentAtZeroTwice = exec(start("start"), finish("finish", false))
            .pause(PAYMENT_TIME.minusMillis(30), PAYMENT_TIME.plusMillis(30))
            .exec(http("read slot").get("/api/slots/#{slotId}").check(status().is(200))
                    .resources(release("release (twice)"), release("release (twice)")));

    final ChainBuilder payTooLate = exec(start("start"))
            .pause(PAYMENT_TIME.plus(MARGIN))
            .exec(mustConflict(finish("finish too late", false), TIME_UP))
            .exec(mustConflict(finish("finish too late", true), REFUND));

    final ChainBuilder payAtTheDeadline = exec(start("start"))
            .pause(PAYMENT_TIME.minusMillis(30), PAYMENT_TIME.plusMillis(10))
            .exec(finish("finish at the deadline", true));

    final ChainBuilder pickAnotherWhilePaying = exec(
            start("start"), browse("list other clinic", "#{otherClinicId}", "#{page}", "$.items[*].id"),
            hold("#{slotId}"));

    final ChainBuilder holdTwoAtOnce = exec(
            browse("list other clinic", "#{otherClinicId}", "#{page}", "$.items[*].id"),
            http("list popular clinic").get("/api/clinics/" + POPULAR_CLINIC + "/slots?size=100").resources(
                    hold("#{slotId}"), hold("#{firstSlotId}")));

    // ---- scenarios ----

    final ChainBuilder chooseClinic = exec(session -> {
        int other = POPULAR_CLINIC + 1 + (int) (Math.random() * OTHER_CLINICS);
        int page = (int) (Math.random() * 3); // the first 300 of the 400 slots, so a page never becomes empty
        boolean popular = Math.random() < 0.6;
        return session.set("otherClinicId", other).set("page", page).set("popular", popular)
                .set("clinicId", popular ? POPULAR_CLINIC : other)
                .set("clinicPage", popular ? 0 : page);
    });

    final ScenarioBuilder crowd = scenario("Crowd")
            .feed(userIds())
            // Everybody loads the popular clinic, waits for each other, and goes for the first 5 slots together
            .exec(browse("list popular clinic", "" + POPULAR_CLINIC, "0", "$.items[0:5].id"))
            .rendezVous(USERS)
            .exec(hold("#{slotId}"))
            .during(RUN_TIME).on(
                    chooseClinic,
                    browse("list clinic", "#{clinicId}", "#{clinicPage}", "$.items[*].id"),
                    pause(Duration.ZERO, Duration.ofSeconds(1)),
                    exec(session -> session.set("firstSlotId", session.getString("slotId"))),
                    exec(hold("#{slotId}")),
                    doIf(session -> session.getInt("holdStatus") == 200).then(
                            // Popular slots are rarely booked, so that users keep fighting for them
                            doIfOrElse(session -> session.getBoolean("popular")).then(
                                    randomSwitch().on(
                                            percent(30.0).then(releaseHoldAtZero),
                                            percent(25.0).then(releasePaymentAtZeroTwice),
                                            percent(20.0).then(abandonHold),
                                            percent(22.0).then(payTooLate),
                                            percent(3.0).then(payAtTheDeadline))
                            ).orElse(
                                    randomSwitch().on(
                                            percent(8.0).then(payNormally),
                                            percent(8.0).then(doubleClick),
                                            percent(8.0).then(failThenRetry),
                                            percent(12.0).then(abandonHold),
                                            percent(8.0).then(startTooLate),
                                            percent(12.0).then(abandonPayment),
                                            percent(8.0).then(payTooLate),
                                            percent(8.0).then(payAtTheDeadline),
                                            percent(8.0).then(pickAnotherWhilePaying),
                                            percent(8.0).then(holdTwoAtOnce),
                                            percent(6.0).then(releaseHoldAtZero),
                                            percent(6.0).then(releasePaymentAtZeroTwice)))));

    /** One user at a quiet clinic, after everybody else has left. The last hold is abandoned for good. */
    final ScenarioBuilder loneUser = scenario("Lone user")
            .exec(session -> session.set("userId", LONE_USER))
            .exec(browse("lone: list", "" + QUIET_CLINIC, "0", "$.items[0].id"))
            .exec(hold("#{slotId}").check(status().is(200)))
            .pause(HOLD_TIME.plus(MARGIN))
            .exec(http("lone: read slot").get("/api/slots/#{slotId}")
                    .check(status().is(200))
                    .check(jsonPath("$.status").is("AVAILABLE"))
                    .check(jsonPath("$.mine").is("false")))
            .exec(mustConflict(start("lone: start too late"), EXPIRED))
            .exec(hold("#{slotId}").check(status().is(200)));

    {
        setUp(crowd.injectOpen(rampUsers(USERS).during(5)).andThen(loneUser.injectOpen(atOnceUsers(1))))
                .protocols(http)
                .slos(slo.requests().errorCount().is(0.0));
    }

    @Override
    public void after() {
        confirmedBookings.close();
        System.out.println("200 responses to hold, start, finish and release, by slot status:");
        successes.forEach((status, count) -> System.out.printf("%8d  %s%n", count.get(), status));
        System.out.println("409 responses by message:");
        conflicts.forEach((message, count) -> System.out.printf("%8d  %s%n", count.get(), message));
        KNOWN_CONFLICTS.stream().filter(message -> !conflicts.containsKey(message))
                .forEach(message -> System.out.println("   never  " + message));
    }

    static Iterator<Map<String, Object>> userIds() {
        return IntStream.rangeClosed(1, USERS).mapToObj(id -> Map.<String, Object>of("userId", id)).iterator();
    }

    static PrintWriter openFile(String path) {
        try {
            return new PrintWriter(path);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
