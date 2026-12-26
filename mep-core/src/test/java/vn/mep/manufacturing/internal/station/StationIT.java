package vn.mep.manufacturing.internal.station;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.RawRows;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/** Trạm xưởng: khai trạm, PIN, phiên của công nhân và ghi việc (thiết kế GĐ 5 lát 7 mục 3–6, ADR 0066). */
@MepIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class StationIT {

    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final String[] ADMIN = {
        "manufacturing.station:read", "manufacturing.station:create", "manufacturing.station:update"
    };
    private static final String[] STATION = {"manufacturing.station-work:read", "manufacturing.station-work:create"};
    private static final String PINS = "hr.employee-pin:update";
    private static final String FAILED = "MEP-MFG-STATION-SIGN-IN-FAILED";
    private static final String ENDED = "MEP-MFG-STATION-SESSION-ENDED";

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    MutableClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    private UUID tenant;
    private UUID workshop;
    private UUID tt1;
    private UUID tt2;
    private UUID account1;
    private UUID account2;
    private UUID worker1;
    private UUID worker2;
    private UUID m1;
    private UUID l1first;
    private UUID l1second;
    private UUID l2first;

    @BeforeEach
    void plant() {
        at("2027-01-12T08:00");
        tenant = TenantFixtures.newTenant();
        workshop = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        RawRows.write(tenant, rows -> {
            UUID day = shift(rows, "HC", "08:00", "17:00", "12:00", 60);
            UUID night = shift(rows, "DEM", "22:00", "06:00", "02:00", 30);
            tt1 = center(rows, "TT1");
            tt2 = center(rows, "TT2");
            capacity(rows, tt1, day, night);
            capacity(rows, tt2, day);
            m1 = rows.insert(
                    "mnt.equipment", "code", "M1", "org_unit_id", workshop, "work_center_id", tt1, "status", "ACTIVE");
            account1 = account(rows);
            account2 = account(rows);
            worker1 = worker(rows, "NV05", "T-05");
            worker2 = worker(rows, "NV06", "T-06");
            UUID l1 = order(rows, "L1", "2027-01-20");
            l1first = operation(rows, l1, 1, tt1);
            l1second = operation(rows, l1, 2, tt2);
            UUID l2 = order(rows, "L2", "2027-01-15");
            l2first = operation(rows, l2, 1, tt1);
            UUID closed = order(rows, "L3", "2027-01-14", "closed_on", "2027-01-11", "closed_by", account1);
            operation(rows, closed, 1, tt1);
        });
    }

    @Test
    void aStationNeedsAPlannedCenterAndAnAccountOfItsOwn() {
        UUID bare = inserted(rows -> center(rows, "TT9"));
        Reply wrong = admin(postJson("/api/stations", station("TR1", bare, UUID.randomUUID())));
        assertThat(wrong.status()).isEqualTo(422);
        assertThat(wrong.text("code")).isEqualTo("MEP-MFG-STATION-INVALID");
        assertThat(wrong.body().path("errors")).hasSize(2);

        Reply first = admin(postJson("/api/stations", station("TR1", tt1, account1)));
        assertThat(first.status()).as(first.body().toString()).isEqualTo(201);
        assertThat(admin(postJson("/api/stations", station("tr1", tt1, account2)))
                        .text("code"))
                .isEqualTo("MEP-MFG-STATION-CODE-TAKEN");
        assertThat(admin(postJson("/api/stations", station("TR2", tt2, account1)))
                        .body()
                        .path("errors")
                        .path(0)
                        .path("message")
                        .asString())
                .contains("TR1");

        String uri = "/api/stations/" + first.text("id");
        String off = update("Trạm một", tt1, account1, "INACTIVE");
        assertThat(admin(body(put(uri), off)).status()).isEqualTo(428);
        assertThat(admin(body(put(uri), off).header("If-Match", first.etag())).status())
                .isEqualTo(200);
        assertThat(admin(postJson("/api/stations", station("TR2", tt2, account1)))
                        .status())
                .as("trạm cũ ngừng dùng thì tài khoản dùng lại được")
                .isEqualTo(201);
        Reply again = admin(
                body(put(uri), update("Trạm một", tt1, account1, "ACTIVE")).header("If-Match", "\"1\""));
        assertThat(again.text("code")).isEqualTo("MEP-MFG-STATION-INVALID");
        assertThat(admin(get("/api/stations")).body().path("totalItems").asInt())
                .isEqualTo(2);

        assertThat(call(
                                postJson("/api/stations", station("TR3", tt2, account2)),
                                TestPrincipals.userWithoutMfa(tenant, UUID.randomUUID(), ADMIN))
                        .status())
                .as("khai trạm cần đăng nhập hai lớp")
                .isEqualTo(401);
        UUID other = TenantFixtures.newTenant();
        assertThat(call(get(uri), TestPrincipals.newUser(other, ADMIN)).status())
                .isEqualTo(404);
    }

    @Test
    void anAccountWithoutAStationIsRefusedEvenWithThePermission() {
        Reply reply = station(account1, get("/api/station/operations"));
        assertThat(reply.status()).isEqualTo(403);
        assertThat(reply.text("code")).isEqualTo("MEP-MFG-STATION-NOT-ASSIGNED");
        declare("TR1", tt1, account1);
        assertThat(station(account1, get("/api/station/operations")).status()).isEqualTo(200);
        assertThat(call(get("/api/station/operations"), TestPrincipals.user(tenant, account1, "hr.employee:read"))
                        .status())
                .isEqualTo(403);
    }

    @Test
    void theIssuedPinOnlyOpensThePinChange() {
        declare("TR1", tt1, account1);
        String issued = issue(worker1);
        UUID session = UUID.randomUUID();
        Reply signedIn = signIn(account1, session, "t-05", issued);
        assertThat(signedIn.status()).as(signedIn.body().toString()).isEqualTo(200);
        assertThat(signedIn.text("employeeCode")).isEqualTo("NV05");
        assertThat(signedIn.body().path("pinChangeRequired").asBoolean()).isTrue();

        assertThat(start(account1, session, l1first, m1).text("code")).isEqualTo("MEP-MFG-STATION-PIN-CHANGE-REQUIRED");
        assertThat(changePin(account1, session, issued, "123456").text("code")).isEqualTo("MEP-HR-PIN-INVALID");
        assertThat(changePin(account1, session, issued, issued).text("code")).isEqualTo("MEP-HR-PIN-INVALID");
        assertThat(changePin(account1, session, issued, "12").status()).isEqualTo(400);
        assertThat(changePin(account1, session, issued, own(issued)).status()).isEqualTo(204);
        assertThat(start(account1, session, l1first, m1).status()).isEqualTo(201);

        assertThat(signIn(account1, UUID.randomUUID(), "T-05", issued).text("code"))
                .isEqualTo(FAILED);
        assertThat(signIn(account1, UUID.randomUUID(), "T-05", own(issued))
                        .body()
                        .path("pinChangeRequired")
                        .asBoolean())
                .isFalse();

        assertThat(call(
                                put("/api/employees/" + worker1 + "/pin"),
                                TestPrincipals.userWithoutMfa(tenant, UUID.randomUUID(), PINS))
                        .status())
                .isEqualTo(401);
        assertThat(pins(delete("/api/employees/" + worker1 + "/pin")).status()).isEqualTo(204);
        assertThat(pins(delete("/api/employees/" + worker1 + "/pin")).status()).isEqualTo(404);
        assertThat(signIn(account1, UUID.randomUUID(), "T-05", own(issued)).text("code"))
                .isEqualTo(FAILED);
    }

    @Test
    void fiveWrongPinsLockForFifteenMinutesAndEveryRefusalLooksTheSame() {
        declare("TR1", tt1, account1);
        String pin = ready(account1, worker1, "T-05");
        String unknown = signIn(account1, UUID.randomUUID(), "KHONG-CO", pin)
                .body()
                .path("detail")
                .asString();
        for (int i = 0; i < 4; i++) {
            Reply wrong = signIn(account1, UUID.randomUUID(), "T-05", "999111");
            assertThat(wrong.status()).isEqualTo(422);
            assertThat(wrong.text("code")).isEqualTo(FAILED);
            assertThat(wrong.text("detail")).isEqualTo(unknown);
        }
        assertThat(signIn(account1, UUID.randomUUID(), "T-05", pin).status())
                .as("đúng một lần thì đếm lại từ đầu")
                .isEqualTo(200);
        for (int i = 0; i < 5; i++) {
            signIn(account1, UUID.randomUUID(), "T-05", "999111");
        }
        Reply locked = signIn(account1, UUID.randomUUID(), "T-05", pin);
        assertThat(locked.text("detail")).isEqualTo(unknown);
        clock.advance(Duration.ofMinutes(14));
        assertThat(signIn(account1, UUID.randomUUID(), "T-05", pin).status()).isEqualTo(422);
        clock.advance(Duration.ofMinutes(1));
        assertThat(signIn(account1, UUID.randomUUID(), "T-05", "999111").status())
                .isEqualTo(422);
        assertThat(failures(worker1)).as("hết khóa thì đếm lại từ 1").isEqualTo(1);
        assertThat(signIn(account1, UUID.randomUUID(), "T-05", pin).status()).isEqualTo(200);
    }

    @Test
    void anUnattendedSessionDoesNotGiveAwayThePin() {
        declare("TR1", tt1, account1);
        String pin = ready(account1, worker1, "T-05");
        UUID session = UUID.randomUUID();
        signIn(account1, session, "T-05", pin);
        for (int i = 1; i <= 5; i++) {
            assertThat(changePin(account1, session, "999111", "135790").text("code"))
                    .isEqualTo(FAILED);
            assertThat(failures(worker1)).as("đếm chung với lúc nhận diện").isEqualTo(i);
        }
        assertThat(changePin(account1, session, pin, "135790").text("code"))
                .as("đang bị khóa")
                .isEqualTo(FAILED);
        clock.advance(Duration.ofMinutes(15));
        assertThat(signIn(account1, UUID.randomUUID(), "T-05", pin).status())
                .as("PIN cũ vẫn dùng được")
                .isEqualTo(200);
    }

    @Test
    void wrongPinsAtTheSameMomentAreAllCounted() {
        declare("TR1", tt1, account1);
        String pin = ready(account1, worker1, "T-05");
        List<Integer> statuses = Concurrency.runTogether(
                        10,
                        Duration.ofSeconds(60),
                        () -> signIn(account1, UUID.randomUUID(), "T-05", "999111")
                                .status())
                .stream()
                .map(Concurrency.Outcome::value)
                .toList();
        assertThat(statuses).hasSize(10).containsOnly(422);
        assertThat(failures(worker1))
                .as("đủ năm lần là khóa, các lần sau không đếm thêm")
                .isEqualTo(5);
        assertThat(signIn(account1, UUID.randomUUID(), "T-05", pin).text("code"))
                .isEqualTo(FAILED);
    }

    @Test
    void oneStationHoldsOneWorkerAtATime() {
        declare("TR1", tt1, account1);
        declare("TR2", tt2, account2);
        String pin1 = ready(account1, worker1, "T-05");
        String pin2 = ready(account1, worker2, "T-06");
        UUID first = UUID.randomUUID();
        signIn(account1, first, "T-05", pin1);
        assertThat(own(account1, first).status()).isEqualTo(200);
        assertThat(own(account2, first).text("code")).as("phiên của trạm khác").isEqualTo(ENDED);
        assertThat(signIn(account1, first, "T-05", pin1).status())
                .as("mất mạng, gửi lại đúng phiên")
                .isEqualTo(200);
        assertThat(signIn(account1, first, "T-06", pin2).text("code"))
                .as("mã phiên đã dùng cho người khác")
                .isEqualTo(ENDED);

        UUID second = UUID.randomUUID();
        assertThat(signIn(account1, second, "T-06", pin2).status()).isEqualTo(200);
        assertThat(own(account1, first).text("code")).isEqualTo(ENDED);
        clock.advance(Duration.ofMinutes(2));
        assertThat(own(account1, second).status()).isEqualTo(200);
        clock.advance(Duration.ofMinutes(1));
        assertThat(own(account1, second).text("code"))
                .as("màn hình tự hỏi không giữ phiên sống")
                .isEqualTo(ENDED);
        assertThat(start(account1, second, l1first, m1).text("code")).isEqualTo(ENDED);

        UUID third = UUID.randomUUID();
        signIn(account1, third, "T-06", pin2);
        clock.advance(Duration.ofMinutes(2));
        assertThat(start(account1, third, l1first, m1).status()).isEqualTo(201);
        clock.advance(Duration.ofMinutes(2));
        assertThat(own(account1, third).status()).as("bấm thì tính lại ba phút").isEqualTo(200);
        assertThat(station(account1, delete("/api/station/sessions/" + third)).status())
                .isEqualTo(204);
        assertThat(own(account1, third).text("code")).isEqualTo(ENDED);
    }

    @Test
    void peopleAndCardsAndStationsOutOfUseCannotSignIn() {
        Reply declared = declare("TR1", tt1, account1);
        String pin1 = ready(account1, worker1, "T-05");
        String pin2 = ready(account1, worker2, "T-06");
        update("update hr.time_card set valid_to = '2027-01-11' where card_no = 'T-05'");
        assertThat(signIn(account1, UUID.randomUUID(), "T-05", pin1).text("code"))
                .isEqualTo(FAILED);
        update("update hr.employee set status = 'INACTIVE' where id = '" + worker2 + "'");
        assertThat(signIn(account1, UUID.randomUUID(), "T-06", pin2).text("code"))
                .isEqualTo(FAILED);
        assertThat(pins(put("/api/employees/" + worker2 + "/pin")).text("code")).isEqualTo("MEP-HR-PIN-INVALID");

        update("update hr.time_card set valid_to = null where card_no = 'T-05'");
        UUID session = UUID.randomUUID();
        assertThat(signIn(account1, session, "T-05", pin1).status()).isEqualTo(200);
        assertThat(admin(body(
                                        put("/api/stations/" + declared.text("id")),
                                        update("Trạm một", tt1, account1, "INACTIVE"))
                                .header("If-Match", "\"0\""))
                        .status())
                .isEqualTo(200);
        assertThat(own(account1, session).text("code")).isEqualTo("MEP-MFG-STATION-NOT-ASSIGNED");
        assertThat(count("select count(*) from mfg.station_session where closed_at is null"))
                .isZero();
    }

    @Test
    void workIsRecordedByTheServerClockAndLeavesTheQueue() {
        declare("TR1", tt1, account1);
        declare("TR2", tt2, account2);
        String pin1 = ready(account1, worker1, "T-05");
        assertThat(queue(account1)).as("chưa có lịch thì theo hạn").containsExactly("L2-1 100 []", "L1-1 100 []");
        assertThat(station(account1, get("/api/station/machines"))
                        .body()
                        .path(0)
                        .path("code")
                        .asString())
                .isEqualTo("M1");

        UUID session = UUID.randomUUID();
        signIn(account1, session, "T-05", pin1);
        assertThat(start(account1, session, l1second, null).text("code"))
                .as("công đoạn của trung tâm khác")
                .isEqualTo("MEP-MFG-STATION-ENTRY-INVALID");
        assertThat(start(account1, session, l1first, null)
                        .body()
                        .path("errors")
                        .path(0)
                        .path("field")
                        .asString())
                .isEqualTo("equipmentId");
        at("2027-01-12T08:01:40");
        Reply started = start(account1, session, l1first, m1);
        assertThat(started.status()).as(started.body().toString()).isEqualTo(201);
        assertThat(started.text("startedAt")).isEqualTo("2027-01-12T01:01:00Z");
        assertThat(started.text("workDate")).isEqualTo("2027-01-12");
        assertThat(started.text("shiftCode")).isEqualTo("HC");
        assertThat(start(account1, session, l2first, m1).text("code")).isEqualTo("MEP-MFG-STATION-WORK-OPEN");
        assertThat(queue(account1)).containsExactly("L2-1 100 []", "L1-1 100 [NV05]");

        at("2027-01-12T11:30:59");
        UUID later = UUID.randomUUID();
        signIn(account1, later, "T-05", pin1);
        Reply finished = finish(account1, later, started.text("id"), "40.5", "2");
        assertThat(finished.status()).as(finished.body().toString()).isEqualTo(200);
        JsonNode entry = finished.body().path("entry");
        assertThat(entry.path("finishedAt").asString()).isEqualTo("2027-01-12T04:30:00Z");
        assertThat(entry.path("goodQuantity").asString()).isEqualTo("40.5000");
        assertThat(finished.body().path("warnings")).isEmpty();
        assertThat(finish(account1, later, started.text("id"), "1", "0").text("code"))
                .isEqualTo("MEP-MFG-STATION-ENTRY-STATE");
        assertThat(queue(account1)).containsExactly("L2-1 100 []", "L1-1 59.5 []");
        assertThat(queue(account2)).containsExactly("L1-2 100 []");

        String uri = "/api/station/sessions/" + later + "/entries/" + started.text("id");
        assertThat(station(account1, body(put(uri), quantities("150", "0"))).status())
                .isEqualTo(428);
        Reply corrected =
                station(account1, body(put(uri), quantities("150", "0")).header("If-Match", finished.etag()));
        assertThat(corrected.status()).as(corrected.body().toString()).isEqualTo(200);
        assertThat(corrected.body().path("warnings")).hasSize(1);
        assertThat(corrected.body().path("warnings").path(0).asString()).contains("vượt số lượng lệnh");
        assertThat(station(account1, body(put(uri), quantities("40", "0")).header("If-Match", finished.etag()))
                        .status())
                .isEqualTo(409);
        assertThat(count("select count(*) from mfg.operation_report")).isZero();
        assertThat(count("select count(*) from mfg.production_order_operation where good_quantity > 0"))
                .as("trạm không ghi thẳng vào lệnh")
                .isZero();
    }

    @Test
    void theNextOperationIsWarnedWhenItRunsAheadOfTheOneBefore() {
        declare("TR2", tt2, account2);
        String pin = ready(account2, worker1, "T-05");
        UUID session = UUID.randomUUID();
        signIn(account2, session, "T-05", pin);
        Reply started = start(account2, session, l1second, null);
        assertThat(started.status())
                .as("trung tâm chưa khai máy thì không cần chọn máy")
                .isEqualTo(201);
        Reply finished = finish(account2, session, started.text("id"), "10", "0");
        assertThat(finished.status()).isEqualTo(200);
        assertThat(finished.body().path("warnings").path(0).asString()).contains("vượt công đoạn trước");
    }

    @Test
    void theScheduleDecidesTheOrderOfTheQueue() {
        declare("TR1", tt1, account1);
        inserted(rows -> rows.insert(
                "mfg.schedule_operation",
                "production_order_operation_id",
                l1first,
                "work_center_id",
                tt1,
                "quantity",
                "100",
                "start_at",
                "2027-01-12T09:00:00+07:00",
                "end_at",
                "2027-01-12T12:00:00+07:00",
                "equipment_id",
                m1,
                "equipment_code",
                "M1"));
        assertThat(queue(account1)).containsExactly("L1-1 100 []", "L2-1 100 []");
        JsonNode first =
                station(account1, get("/api/station/operations")).body().path(0);
        assertThat(first.path("scheduledAt").asString()).isEqualTo("2027-01-12T02:00:00Z");
        assertThat(first.path("equipmentCode").asString()).isEqualTo("M1");
        assertThat(first.toString()).doesNotContainIgnoringCase("rate");
    }

    @Test
    void finishingTwiceAtTheSameMomentCountsOnce() {
        declare("TR1", tt1, account1);
        String pin = ready(account1, worker1, "T-05");
        UUID session = UUID.randomUUID();
        signIn(account1, session, "T-05", pin);
        String entry = start(account1, session, l1first, m1).text("id");
        List<Integer> statuses = Concurrency.runTogether(
                        2,
                        Duration.ofSeconds(60),
                        () -> finish(account1, session, entry, "5", "0").status())
                .stream()
                .map(Concurrency.Outcome::value)
                .toList();
        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
    }

    @Test
    void aWorkerCannotTouchTheWorkOfAnother() {
        declare("TR1", tt1, account1);
        String pin1 = ready(account1, worker1, "T-05");
        String pin2 = ready(account1, worker2, "T-06");
        UUID first = UUID.randomUUID();
        signIn(account1, first, "T-05", pin1);
        String entry = start(account1, first, l1first, m1).text("id");
        UUID second = UUID.randomUUID();
        signIn(account1, second, "T-06", pin2);
        assertThat(finish(account1, second, entry, "5", "0").status()).isEqualTo(404);
        assertThat(own(account1, second).body()).isEmpty();
        assertThat(start(account1, second, l1first, m1).status())
                .as("hai người cùng một máy được")
                .isEqualTo(201);
        assertThat(queue(account1)).contains("L1-1 100 [NV05, NV06]");
    }

    @Test
    void thePinIsNowhereButInItsOwnHash(CapturedOutput output) throws Exception {
        declare("TR1", tt1, account1);
        String issued = issue(worker1);
        UUID session = UUID.randomUUID();
        signIn(account1, session, "T-05", issued);
        String chosen = own(issued);
        changePin(account1, session, issued, chosen);
        signIn(account1, UUID.randomUUID(), "T-05", chosen);
        signIn(account1, UUID.randomUUID(), "T-05", "31415x");
        start(account1, session, l1first, m1);

        assertThat(output.getAll()).doesNotContain("\"" + chosen + "\"").doesNotContain("\"" + issued + "\"");
        for (String table : List.of("plt.audit_log", "plt.idempotency_record", "plt.outbox_event", "hr.employee_pin")) {
            for (String pin : List.of(issued, chosen)) {
                assertThat(count("select count(*) from " + table + " t where t::text ~ '(^|[^.0-9a-f-])" + pin
                                + "([^0-9a-f-]|$)'"))
                        .as(table)
                        .isZero();
            }
        }
        String signInHash = sha256("PUT /api/station/sessions/" + session + "\n" + signInBody("T-05", issued));
        assertThat(count("select count(*) from plt.idempotency_record where request_hash = '" + signInHash + "'"))
                .isZero();
        assertThat(count("select count(*) from plt.idempotency_record where request_path ~ '(/pin|/sessions/[^/]+)$'"))
                .isZero();
        assertThat(count("select count(*) from hr.employee_pin where pin_hash like '$2%'"))
                .isEqualTo(1);
        assertThat(count("select count(*) from plt.audit_log t where t::text like '%$2a$%'"))
                .as("nhật ký thay đổi ghi *** cho mã băm")
                .isZero();
        assertThat(MepPostgres.jdbcAs("mep_readonly")
                        .queryForObject(
                                "select has_table_privilege('mep_readonly', 'hr.employee_pin', 'select')",
                                Boolean.class))
                .isFalse();
    }

    // --- Dựng dữ liệu ---

    private static UUID shift(RawRows rows, String code, String start, String end, String pause, int minutes) {
        return rows.insert(
                "hr.shift",
                "code",
                code,
                "start_time",
                start,
                "end_time",
                end,
                "break_minutes",
                minutes,
                "break_start",
                pause,
                "night_hours",
                0,
                "status",
                "ACTIVE");
    }

    private UUID center(RawRows rows, String code) {
        return rows.insert("mfg.work_center", "code", code, "name", code, "org_unit_id", workshop, "status", "ACTIVE");
    }

    private static void capacity(RawRows rows, UUID center, UUID... shifts) {
        rows.insert(
                "mfg.work_center_capacity",
                "work_center_id",
                center,
                "machine_count",
                1,
                "efficiency_percent",
                "100",
                "shift_ids",
                "{"
                        + String.join(
                                ",",
                                List.of(shifts).stream().map(UUID::toString).toList()) + "}");
    }

    private static UUID account(RawRows rows) {
        return rows.insert("plt.app_user", "display_name", "Trạm", "status", "ACTIVE");
    }

    private UUID worker(RawRows rows, String code, String card) {
        UUID id = rows.insert(
                "hr.employee",
                "code",
                code,
                "full_name",
                "Công nhân " + code,
                "org_unit_id",
                workshop,
                "status",
                "ACTIVE");
        rows.insert("hr.time_card", "card_no", card, "employee_id", id, "valid_from", "2027-01-01");
        return id;
    }

    private UUID order(RawRows rows, String no, String due, Object... more) {
        List<Object> columns = new ArrayList<>(List.of(
                "status",
                "APPROVED",
                "doc_no",
                no,
                "org_unit_id",
                workshop,
                "quantity",
                100,
                "start_date",
                "2027-01-11",
                "due_date",
                due,
                "received_quantity",
                0,
                "rejected_quantity",
                0));
        columns.addAll(List.of(more));
        return rows.insert("mfg.production_order", columns.toArray());
    }

    private static UUID operation(RawRows rows, UUID order, int no, UUID center) {
        return rows.insert(
                "mfg.production_order_operation",
                "production_order_id",
                order,
                "op_no",
                no,
                "work_center_id",
                center,
                "good_quantity",
                0,
                "rejected_quantity",
                0);
    }

    private UUID inserted(java.util.function.Function<RawRows, UUID> insert) {
        List<UUID> ids = new ArrayList<>();
        RawRows.write(tenant, rows -> ids.add(insert.apply(rows)));
        return ids.getFirst();
    }

    private Reply declare(String code, UUID center, UUID account) {
        Reply reply = admin(postJson("/api/stations", station(code, center, account)));
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(201);
        return reply;
    }

    /** Cấp PIN, đổi ở trạm và trả PIN mới. */
    private String ready(UUID account, UUID employee, String card) {
        String issued = issue(employee);
        UUID session = UUID.randomUUID();
        assertThat(signIn(account, session, card, issued).status()).isEqualTo(200);
        assertThat(changePin(account, session, issued, own(issued)).status()).isEqualTo(204);
        return own(issued);
    }

    /** PIN công nhân tự chọn: khác PIN được cấp và không dễ đoán. */
    private static String own(String issued) {
        return "482913".equals(issued) ? "739164" : "482913";
    }

    // --- Gọi API ---

    private static String station(String code, UUID center, UUID account) {
        return "{\"code\":\"" + code + "\",\"name\":\"Trạm\",\"workCenterId\":\"" + center + "\",\"userId\":\""
                + account + "\"}";
    }

    private static String update(String name, UUID center, UUID account, String status) {
        return "{\"name\":\"" + name + "\",\"workCenterId\":\"" + center + "\",\"userId\":\"" + account
                + "\",\"status\":\"" + status + "\"}";
    }

    private static String quantities(String good, String rejected) {
        return "{\"goodQuantity\":\"" + good + "\",\"rejectedQuantity\":\"" + rejected + "\"}";
    }

    private static String signInBody(String card, String pin) {
        return "{\"cardNo\":\"" + card + "\",\"pin\":\"" + pin + "\"}";
    }

    private String issue(UUID employee) {
        Reply reply = pins(put("/api/employees/" + employee + "/pin"));
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(200);
        return reply.text("pin");
    }

    private Reply signIn(UUID account, UUID session, String card, String pin) {
        return station(account, body(put("/api/station/sessions/" + session), signInBody(card, pin)));
    }

    private Reply changePin(UUID account, UUID session, String current, String pin) {
        return station(
                account,
                body(
                        put("/api/station/sessions/" + session + "/pin"),
                        "{\"currentPin\":\"" + current + "\",\"newPin\":\"" + pin + "\"}"));
    }

    private Reply own(UUID account, UUID session) {
        return station(account, get("/api/station/sessions/" + session + "/entries"));
    }

    private Reply start(UUID account, UUID session, UUID operation, @Nullable UUID machine) {
        String equipment = machine == null ? "" : ",\"equipmentId\":\"" + machine + "\"";
        return station(
                account,
                postJson(
                        "/api/station/sessions/" + session + "/entries",
                        "{\"operationId\":\"" + operation + "\"" + equipment + "}"));
    }

    private Reply finish(UUID account, UUID session, String entry, String good, String rejected) {
        return station(
                account,
                postJson(
                        "/api/station/sessions/" + session + "/entries/" + entry + "/finish",
                        quantities(good, rejected)));
    }

    /** Mỗi dòng: lệnh-công đoạn, số còn phải làm, người đang làm. */
    private List<String> queue(UUID account) {
        List<String> lines = new ArrayList<>();
        for (JsonNode row : station(account, get("/api/station/operations")).body()) {
            List<String> workers = new ArrayList<>();
            row.path("workers")
                    .forEach(worker -> workers.add(worker.path("employeeCode").asString()));
            lines.add(row.path("orderNo").asString() + "-" + row.path("opNo").asInt() + " "
                    + row.path("remainingQuantity")
                            .asDecimal()
                            .stripTrailingZeros()
                            .toPlainString() + " " + workers);
        }
        return lines;
    }

    private static MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private Reply admin(MockHttpServletRequestBuilder request) {
        return call(request, TestPrincipals.newUser(tenant, ADMIN));
    }

    private Reply pins(MockHttpServletRequestBuilder request) {
        return call(request, TestPrincipals.newUser(tenant, PINS));
    }

    private Reply station(UUID account, MockHttpServletRequestBuilder request) {
        return call(request, TestPrincipals.user(tenant, account, STATION));
    }

    private record Reply(
            int status, JsonNode body, @Nullable String etag) {

        String text(String field) {
            return body.path(field).asString("");
        }
    }

    private Reply call(MockHttpServletRequestBuilder request, org.springframework.security.core.Authentication user) {
        try {
            MockHttpServletResponse response =
                    mvc.perform(request.with(authentication(user))).andReturn().getResponse();
            String body = response.getContentAsString(StandardCharsets.UTF_8);
            return new Reply(
                    response.getStatus(), json.readTree(body.isEmpty() ? "{}" : body), response.getHeader("ETag"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // --- Đọc, sửa thẳng ---

    private void at(String local) {
        clock.setInstant(LocalDateTime.parse(local).atZone(VIETNAM).toInstant());
    }

    private long failures(UUID employee) {
        return count("select failed_attempts from hr.employee_pin where employee_id = '" + employee + "'");
    }

    private long count(String sql) {
        return AsTenantUser.call(
                tenant,
                () -> tx.execute(status -> jdbc.sql(sql).query(Long.class).single()));
    }

    private void update(String sql) {
        AsTenantUser.run(
                tenant,
                () -> tx.executeWithoutResult(
                        status -> assertThat(jdbc.sql(sql).update()).isEqualTo(1)));
    }

    private static String sha256(String text) throws Exception {
        return HexFormat.of()
                .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }
}
