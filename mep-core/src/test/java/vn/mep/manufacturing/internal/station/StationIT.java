package vn.mep.manufacturing.internal.station;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import tools.jackson.databind.JsonNode;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/** Trạm xưởng: khai trạm, PIN, phiên của công nhân và ghi việc (thiết kế GĐ 5 lát 7 mục 3–6, ADR 0066). */
@MepIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class StationIT extends StationScenario {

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
}
