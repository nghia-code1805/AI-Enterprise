package vn.mep.manufacturing.internal.station;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import vn.mep.platform.internal.task.TenantTaskRunner;
import vn.mep.platform.kernel.ScheduledTenantTask;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.CostingFixtures;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Từ dòng việc ở trạm tới phiếu báo công đoạn (thiết kế GĐ 5 lát 7 mục 6 và 7, ADR 0066): dừng máy, sửa dòng việc, gom, đối chiếu, xóa theo hạn. Số
 * tính tay ở docs/phases/gd5/data/README.md mục 13.
 */
@MepWorkerIntegrationTest
@AutoConfigureMockMvc
class StationReportIT extends StationScenario {

    private static final String[] FOREMAN = {
        "manufacturing.operation-report:read",
        "manufacturing.operation-report:create",
        "manufacturing.operation-report:approve",
        "manufacturing.order:cancel"
    };
    private static final String REASON = "Công nhân bấm nhầm số lượng";
    private static final String DAY = "2027-01-12";

    @Autowired
    TenantTaskRunner tasks;

    @Autowired
    List<ScheduledTenantTask> scheduled;

    private final UUID foreman = UUID.randomUUID();
    private final UUID manager = UUID.randomUUID();
    private UUID order;
    private UUID op1;
    private UUID op2;
    private UUID worker3;
    private String pin1;
    private String pin2;

    @BeforeEach
    void workshopWithRates() {
        UUID company = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        update("update md.org_unit set unit_type = 'WORKSHOP', parent_id = '" + company + "' where id = '" + workshop
                + "'");
        order = inserted(rows -> {
            worker3 = worker(rows, "NV07", "T-07");
            UUID id = largeOrder(rows, "LSX-1");
            op1 = paid(rows, id, 1, tt1);
            op2 = paid(rows, id, 2, tt2);
            return id;
        });
        declare("TR1", tt1, account1);
        at("2027-01-12T07:00");
        pin1 = ready(account1, worker1, "T-05");
        pin2 = ready(account1, worker2, "T-06");
    }

    /** Mục 13.1–13.3, bấm thật ở trạm theo đúng giờ. */
    @Test
    void theSampleDayGivesTheHandComputedReports() {
        String pin3 = ready(account1, worker3, "T-07");
        String a = begin("08:00", "T-05", pin1);
        String b = begin("09:00", "T-06", pin2);
        at("2027-01-12T10:00");
        assertThat(stop(m1, "BREAKDOWN", null).status()).isEqualTo(200);
        at("2027-01-12T10:30");
        assertThat(resume(m1).body().path("stoppedSince").isNull()).isTrue();
        end("11:30", "T-05", pin1, a, "40", "2");
        String c = begin("11:30", "T-05", pin1);
        end("12:00", "T-06", pin2, b, "10", "0");
        String d = begin("14:00", "T-06", pin2);
        end("15:00", "T-05", pin1, c, "30", "0");
        end("17:30", "T-06", pin2, d, "15", "1");
        String e = begin("21:45", "T-07", pin3);

        Reply day = gather("hc", null);
        assertThat(day.status()).as(day.body().toString()).isEqualTo(201);
        assertThat(day.text("shift")).isEqualTo("HC");
        assertThat(lines(day)).containsExactly("6 5 70 2 700000", "6.5 3 25 1 250000");
        assertThat(gather("DEM", null)
                        .body()
                        .path("errors")
                        .path(0)
                        .path("message")
                        .asString())
                .contains("NV07, LSX-1 công đoạn 1");

        at("2027-01-13T06:10");
        assertThat(finish(account1, signedIn("T-07", pin3), e, "60", "0").status())
                .isEqualTo(200);
        assertThat(lines(gather("DEM", null))).containsExactly("7.9167 7.9167 60 0 600000");
        assertThat(count("select count(*) from mnt.downtime where lost_hours = 0.5 and reason = 'BREAKDOWN'"))
                .isEqualTo(1);

        JsonNode check = check(day);
        assertThat(check.path("stationUsed").asBoolean()).isTrue();
        assertThat(check.path("differences")).isEmpty();
        assertThat(check.path("adjusted")).isEmpty();

        Reply posted = post(day);
        assertThat(posted.text("status")).as(posted.body().toString()).isEqualTo("POSTED");
        assertThat(goodOf(op1)).isEqualTo(95);
        assertThat(queue(account1))
                .as("số đã ghi sổ không trừ hai lần: 1000 − 95 đã duyệt − 60 đang chờ")
                .contains("LSX-1-1 845 []");
        Reply close = close();
        assertThat(close.text("code")).isEqualTo("MEP-MFG-ORDER-HAS-OPEN-REPORTS");
    }

    @Test
    void gatheringAgainReplacesTheDraftAndNeedsItsVersion() {
        String first = work("08:00", "10:00", "T-05", pin1, "40");
        Reply draft = gather("HC", null);
        assertThat(lines(draft)).containsExactly("2 2 40 0 400000");
        work("10:00", "11:00", "T-06", pin2, "5");

        Reply missing = gather("HC", null);
        assertThat(missing.status()).isEqualTo(428);
        Reply again = gather("HC", draft.etag());
        assertThat(again.status()).as(again.body().toString()).isEqualTo(200);
        assertThat(again.text("id")).isEqualTo(draft.text("id"));
        assertThat(lines(again)).containsExactly("2 2 40 0 400000", "1 1 5 0 50000");
        assertThat(gather("HC", draft.etag()).status()).isEqualTo(409);
        Reply moved = foreman(
                body(put("/api/operation-reports/" + again.text("id")), """
                {"orgUnitId":"%s","docDate":"%s","shift":"DEM","lines":[{"operationId":"%s","employeeId":"%s","laborHours":"2"}]}
                """.formatted(workshop, DAY, op1, worker1))
                        .header("If-Match", again.etag()));
        assertThat(moved.text("code")).as(moved.body().toString()).isEqualTo("MEP-MFG-REPORT-INVALID");

        assertThat(finishAgain(first)).isEqualTo("MEP-MFG-STATION-ENTRY-STATE");
        Reply entry = foreman(get("/api/station-entries/" + first));
        Reply corrected = correct(entry, "08:00", "09:00", "35");
        assertThat(corrected.status()).as(corrected.body().toString()).isEqualTo(200);
        assertThat(check(again).path("differences")).hasSize(1);
        assertThat(lines(gather("HC", again.etag()))).containsExactly("1 1 35 0 350000", "1 1 5 0 50000");

        Reply deleted = foreman(delete("/api/operation-reports/" + again.text("id"))
                .header("If-Match", report(again.text("id")).etag()));
        assertThat(deleted.status()).as(deleted.body().toString()).isEqualTo(204);
        assertThat(entries("&unreported=true")).isEqualTo(2);
        assertThat(gather("HC", null).status()).isEqualTo(201);
    }

    @Test
    void twoGatheringsAtTheSameMomentMakeOneReport() {
        work("08:00", "10:00", "T-05", pin1, "40");
        List<Integer> statuses =
                Concurrency.runTogether(
                                2,
                                Duration.ofSeconds(60),
                                () -> gather("HC", null).status())
                        .stream()
                        .map(Concurrency.Outcome::value)
                        .toList();
        assertThat(statuses).containsExactlyInAnyOrder(201, 428);
        assertThat(count("select count(*) from mfg.operation_report")).isEqualTo(1);
    }

    @Test
    void theForemanFinishesForgottenWorkAndTheNumbersOfTheWorkerStay() {
        String forgotten = begin("08:00", "T-05", pin1);
        at("2027-01-12T18:00");
        assertThat(entries("&unfinished=true")).isEqualTo(1);
        Reply entry = foreman(get("/api/station-entries/" + forgotten));
        assertThat(entry.text("employeeCode")).isEqualTo("NV05");
        assertThat(entry.body().path("worker").isNull()).isTrue();

        assertThat(foreman(body(
                                        put("/api/station-entries/" + forgotten),
                                        change("2027-01-12T01:00:00Z", "2027-01-12T10:00:00Z", "80", "quá ngắn"))
                                .header("If-Match", entry.etag()))
                        .status())
                .isEqualTo(400);
        assertThat(correct(entry, "08:00", "18:30", "80")
                        .body()
                        .path("errors")
                        .path(0)
                        .path("field")
                        .asString())
                .as("giờ chưa tới")
                .isEqualTo("finishedAt");
        Reply corrected = correct(entry, "08:00", "17:00", "80");
        assertThat(corrected.status()).as(corrected.body().toString()).isEqualTo(200);
        assertThat(corrected.body().path("worker").path("startedAt").asString()).isEqualTo("2027-01-12T01:00:00Z");
        assertThat(corrected.body().path("worker").path("finishedAt").isNull()).isTrue();
        assertThat(corrected.text("changedBy")).isEqualTo(foreman.toString());
        Reply twice = correct(corrected, "08:30", "17:00", "81");
        assertThat(twice.body().path("worker").path("startedAt").asString())
                .as("vẫn là số công nhân đã bấm")
                .isEqualTo("2027-01-12T01:00:00Z");

        UUID session = signedIn("T-05", pin1);
        JsonNode own = own(account1, session).body().path(0);
        assertThat(own.path("changeReason").asString()).isEqualTo(REASON);
        assertThat(station(
                                account1,
                                body(
                                                put("/api/station/sessions/" + session + "/entries/" + forgotten),
                                                quantities("99", "0"))
                                        .header("If-Match", twice.etag()))
                        .text("code"))
                .isEqualTo("MEP-MFG-STATION-ENTRY-STATE");

        Reply report = gather("HC", null);
        assertThat(lines(report)).containsExactly("7.5 7.5 81 0 810000");
        JsonNode adjusted = check(report).path("adjusted");
        assertThat(adjusted).hasSize(1);
        assertThat(adjusted.path(0).path("changeReason").asString()).isEqualTo(REASON);
        submit(report);
        assertThat(approve(report, foreman).text("code")).isEqualTo("MEP-PLT-SEPARATION-VIOLATION");
        assertThat(approve(report, manager).text("status")).isEqualTo("POSTED");
    }

    @Test
    void whoeverChangedAnEntryCannotApproveEvenIfSomeoneElseGathered() {
        String entry = work("08:00", "10:00", "T-05", pin1, "40");
        Reply changed = as(manager, change(foreman(get("/api/station-entries/" + entry)), "08:00", "10:00", "45"));
        assertThat(changed.status()).as(changed.body().toString()).isEqualTo(200);
        Reply report = gather("HC", null);
        submit(report);
        assertThat(approve(report, manager).text("code")).isEqualTo("MEP-PLT-SEPARATION-VIOLATION");
        assertThat(approve(report, UUID.randomUUID()).text("status")).isEqualTo("POSTED");
    }

    @Test
    void submittedReportsLockTheirEntriesAndReversalFreesThem() {
        String entry = work("08:00", "10:00", "T-05", pin1, "40");
        Reply report = gather("HC", null);
        submit(report);
        assertThat(correct(foreman(get("/api/station-entries/" + entry)), "08:00", "09:00", "1")
                        .text("code"))
                .isEqualTo("MEP-MFG-STATION-ENTRY-STATE");
        assertThat(gather("HC", report(report.text("id")).etag()).text("code")).isEqualTo("MEP-MFG-REPORT-DUPLICATE");
        assertThat(approve(report, manager).text("status")).isEqualTo("POSTED");
        assertThat(goodOf(op1)).isEqualTo(40);

        Reply reversal = foreman(postJson("/api/operation-reports/" + report.text("id") + "/reverse", "{}"));
        assertThat(reversal.status()).as(reversal.body().toString()).isEqualTo(201);
        assertThat(check(reversal).path("stationUsed").asBoolean()).isFalse();
        submit(reversal);
        assertThat(gather("HC", null).text("code")).isEqualTo("MEP-MFG-REPORT-DUPLICATE");
        assertThat(approve(reversal, manager).text("status")).isEqualTo("POSTED");
        assertThat(goodOf(op1)).isZero();
        assertThat(entries("&unreported=true")).isEqualTo(1);

        Reply again = gather("HC", null);
        assertThat(again.status()).as(again.body().toString()).isEqualTo(201);
        assertThat(lines(again)).containsExactly("2 2 40 0 400000");
    }

    @Test
    void theForemanAddsAndDiscardsEntriesWhenTheStationIsDown() {
        at("2027-01-12T18:00");
        Reply added = foreman(postJson("/api/station-entries", addition(worker1, op1, m1, "08:00", "12:00", "50")));
        assertThat(added.status()).as(added.body().toString()).isEqualTo(201);
        assertThat(added.body().path("stationId").isNull()).isTrue();
        assertThat(added.text("shiftCode")).isEqualTo("HC");
        Reply overlap = foreman(postJson("/api/station-entries", addition(worker1, op2, null, "11:00", "13:00", "5")));
        assertThat(overlap.text("code")).isEqualTo("MEP-MFG-STATION-ENTRY-INVALID");
        assertThat(overlap.body().path("errors").path(0).path("message").asString())
                .contains("08:00 12/01/2027");
        assertThat(foreman(postJson("/api/station-entries", addition(worker1, op1, null, "13:00", "14:00", "5")))
                        .body()
                        .path("errors")
                        .path(0)
                        .path("field")
                        .asString())
                .isEqualTo("equipmentId");
        assertThat(foreman(postJson("/api/station-entries", addition(worker1, op2, null, "12:00", "13:00", "5")))
                        .status())
                .isEqualTo(201);
        assertThat(call(
                                postJson("/api/station-entries", addition(worker2, op1, m1, "08:00", "12:00", "5")),
                                TestPrincipals.newUser(tenant, "manufacturing.operation-report:read"))
                        .status())
                .isEqualTo(403);

        Reply gone = discard(added);
        assertThat(gone.body().path("voided").asBoolean()).isTrue();
        assertThat(discard(gone).text("code")).isEqualTo("MEP-MFG-STATION-ENTRY-STATE");
        Reply report = gather("HC", null);
        assertThat(lines(report))
                .as("trung tâm chưa khai máy thì không có giờ máy")
                .containsExactly("0 0 5 0 50000");
        assertThat(check(report).path("adjusted")).hasSize(2);

        UUID other = TenantFixtures.newTenant();
        assertThat(call(get("/api/station-entries/" + added.text("id")), TestPrincipals.newUser(other, FOREMAN))
                        .status())
                .isEqualTo(404);
    }

    @Test
    void discardingOpenWorkLetsTheWorkerStartAgain() {
        String open = begin("08:00", "T-05", pin1);
        assertThat(discard(foreman(get("/api/station-entries/" + open))).status())
                .isEqualTo(200);
        UUID session = signedIn("T-05", pin1);
        assertThat(finish(account1, session, open, "5", "0").text("code")).isEqualTo("MEP-MFG-STATION-ENTRY-STATE");
        assertThat(start(account1, session, op1, m1).status()).isEqualTo(201);
        assertThat(queue(account1)).contains("LSX-1-1 1000 [NV05]");
    }

    /** Hai việc khóa phiếu và dòng việc theo thứ tự ngược nhau; khóa chung giữ chúng khỏi khóa chéo. */
    @Test
    void correctingWhileTheDraftIsDeletedNeverDeadlocks() {
        for (int round = 0; round < 8; round++) {
            String time = "%02d".formatted(round + 8);
            String entry = work(time + ":00", time + ":30", "T-05", pin1, "1");
            Reply draft = gather("HC", null);
            Reply loaded = foreman(get("/api/station-entries/" + entry));
            AtomicInteger turn = new AtomicInteger();
            List<Integer> statuses = Concurrency.runTogether(
                            2,
                            Duration.ofSeconds(60),
                            () -> turn.getAndIncrement() == 0
                                    ? correct(loaded, time + ":00", time + ":20", "2")
                                            .status()
                                    : foreman(delete("/api/operation-reports/" + draft.text("id"))
                                                    .header("If-Match", draft.etag()))
                                            .status())
                    .stream()
                    .map(Concurrency.Outcome::value)
                    .toList();
            assertThat(statuses).containsExactlyInAnyOrder(200, 204);
        }
        assertThat(count("select count(*) from mfg.station_entry where operation_report_id is not null"))
                .isZero();
    }

    @Test
    void aHandTypedReportIsNeverReplaced() {
        work("08:00", "10:00", "T-05", pin1, "40");
        Reply typed =
                foreman(postJson("/api/operation-reports", """
                {"orgUnitId":"%s","docDate":"%s","shift":"HC","lines":[{"operationId":"%s","employeeId":"%s","laborHours":"2",
                "machineHours":"2","goodQuantity":"44"},{"operationId":"%s","employeeId":"%s","laborHours":"1"}]}
                """.formatted(workshop, DAY, op1, worker1, op2, worker2)));
        assertThat(typed.status()).as(typed.body().toString()).isEqualTo(201);
        assertThat(gather("HC", typed.etag()).text("code")).isEqualTo("MEP-MFG-REPORT-DUPLICATE");
        JsonNode differences = check(typed).path("differences");
        assertThat(differences).hasSize(2);
        assertThat(differences.path(0).path("report").path("goodQuantity").asDecimal())
                .isEqualByComparingTo("44");
        assertThat(differences.path(0).path("station").path("goodQuantity").asDecimal())
                .isEqualByComparingTo("40");
        assertThat(differences.path(1).path("station").isNull()).isTrue();
    }

    @Test
    void aStationReportsOnlyItsOwnMachinesAndNotMaintenance() {
        UUID other = inserted(rows -> rows.insert(
                "mnt.equipment", "code", "M2", "org_unit_id", workshop, "work_center_id", tt2, "status", "ACTIVE"));
        at("2027-01-12T09:00");
        assertThat(stop(other, "BREAKDOWN", null).text("code")).isEqualTo("MEP-MFG-STATION-ENTRY-INVALID");
        assertThat(resume(m1).text("code")).isEqualTo("MEP-MNT-DOWNTIME-INVALID");
        assertThat(stop(m1, "OTHER", null).text("code")).isEqualTo("MEP-MFG-STATION-ENTRY-INVALID");
        assertThat(stop(m1, "MAINTENANCE", null).status()).isEqualTo(400);
        Reply stopped = stop(m1, "OTHER", "mất điện");
        assertThat(stopped.text("stoppedSince")).isEqualTo("2027-01-12T02:00:00Z");
        assertThat(stop(m1, "SETUP", null).text("code")).isEqualTo("MEP-MNT-DOWNTIME-OVERLAP");
        at("2027-01-12T09:10");
        assertThat(resume(m1).status()).as("10 phút là 0,1667 giờ").isEqualTo(200);
        assertThat(count("""
                        select count(*) from mnt.downtime where lost_hours = 0.1667
                            and note = 'trạm TR1, NV05: mất điện Chạy lại: trạm TR1, NV05.'
                        """)).isEqualTo(1);
        assertThat(stop(m1, "SETUP", null).status()).isEqualTo(200);
        assertThat(resume(m1).status()).as("chạy lại ngay trong giây đó").isEqualTo(200);

        inserted(rows -> rows.insert(
                "mnt.downtime",
                "equipment_id",
                m1,
                "org_unit_id",
                workshop,
                "started_at",
                "2027-01-12T09:30:00+07:00",
                "reason",
                "MAINTENANCE"));
        at("2027-01-12T10:00");
        assertThat(resume(m1).body().path("errors").path(0).path("message").asString())
                .contains("tổ bảo trì");
    }

    /** Mục 13.5: cùng số đạt với bộ số liệu GĐ 4, chia thành nhiều dòng việc. */
    @Test
    void pieceworkFromTheStationEqualsTheHandTypedReport() {
        UUID[] l2 = new UUID[1];
        UUID[] l3 = new UUID[1];
        inserted(rows -> {
            l2[0] = paid(rows, largeOrder(rows, "LSX-2"), 1, tt1);
            l3[0] = paid(rows, largeOrder(rows, "LSX-3"), 1, tt1);
            return l2[0];
        });
        work("08:00", "09:00", "T-05", pin1, "200");
        work("09:00", "10:00", "T-05", pin1, "300");
        work(l3[0], "10:00", "11:00", "T-05", pin1, "100");
        work(l2[0], "11:00", "12:00", "T-05", pin1, "300");
        work(l2[0], "13:00", "14:00", "T-06", pin2, "240");
        work(l2[0], "14:00", "15:00", "T-06", pin2, "300");
        Reply posted = post(gather("HC", null));
        assertThat(posted.text("status")).as(posted.body().toString()).isEqualTo("POSTED");
        assertThat(count("select sum(piece_amount) from mfg.operation_report_line"))
                .isEqualTo(14_400_000);
        assertThat(posted.body().path("lines")).hasSize(4);
    }

    @Test
    void aClosedMonthRefusesTheGatheredReportLikeAnyOther() {
        work("08:00", "10:00", "T-05", pin1, "40");
        Reply report = gather("HC", null);
        submit(report);
        AsTenantUser.run(
                tenant,
                () -> tx.executeWithoutResult(
                        status -> CostingFixtures.closeMonth(jdbc, tenant, YearMonth.of(2027, 1))));
        assertThat(approve(report, manager).text("code")).isEqualTo("MEP-ACC-COSTING-CLOSED");
        assertThat(goodOf(op1)).isZero();
    }

    /** TK-114. Mốc của hàm là giờ của database, nên ngày ở đây tính từ giờ thật. */
    @Test
    void oldEntriesAndSessionsArePurgedOnceTheyArePaid() {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        String paid = work("08:00", "09:00", "T-05", pin1, "10");
        assertThat(post(gather("HC", null)).text("status")).isEqualTo("POSTED");
        at("2027-01-12T18:00");
        Reply dropped = foreman(postJson("/api/station-entries", addition(worker2, op1, m1, "08:00", "09:00", "5")));
        discard(dropped);
        Reply unpaid = foreman(postJson("/api/station-entries", addition(worker3, op1, m1, "10:00", "11:00", "5")));
        AsTenantUser.run(
                tenant,
                () -> tx.executeWithoutResult(
                        status -> assertThat(jdbc.sql("update mfg.station_entry set work_date = :day")
                                        .param("day", today.minusMonths(25))
                                        .update())
                                .isEqualTo(3)));
        clock.setInstant(java.time.Instant.now());

        assertThat(AsTenantUser.sqlState(
                        "mep_app",
                        tenant,
                        "select mfg.purge_station_entries((now() - interval '23 months')::date, 100)"))
                .isEqualTo("22023");
        assertThat(AsTenantUser.sqlState("mep_app", tenant, "delete from mfg.station_entry"))
                .isEqualTo("42501");
        update("update mfg.station_session set last_used_at = now() - interval '31 days' where id ="
                + " (select id from mfg.station_session order by id limit 1)");
        long sessions =
                count("select count(*) from mfg.station_session where last_used_at < now() - interval '30 days'");

        tasks.run(scheduled.stream()
                .filter(task -> task.name().equals("station-purge"))
                .findFirst()
                .orElseThrow());
        assertThat(sessions).isPositive();
        assertThat(count("select count(*) from mfg.station_session where last_used_at < now() - interval '30 days'"))
                .isZero();
        assertThat(count("select count(*) from mfg.station_entry where id in ('" + paid + "','" + dropped.text("id")
                        + "')"))
                .isZero();
        assertThat(count("select count(*) from mfg.station_entry where id = '" + unpaid.text("id") + "'"))
                .as("chưa vào phiếu nào thì giữ")
                .isEqualTo(1);
    }

    // --- Dữ liệu và cách gọi riêng ---

    private UUID largeOrder(vn.mep.testsupport.RawRows rows, String no) {
        return rows.insert(
                "mfg.production_order",
                "status",
                "APPROVED",
                "doc_no",
                no,
                "org_unit_id",
                workshop,
                "quantity",
                1000,
                "start_date",
                "2027-01-11",
                "due_date",
                "2027-01-13",
                "received_quantity",
                0,
                "rejected_quantity",
                0);
    }

    private static UUID paid(vn.mep.testsupport.RawRows rows, UUID order, int no, UUID center) {
        return rows.insert(
                "mfg.production_order_operation",
                "production_order_id",
                order,
                "op_no",
                no,
                "work_center_id",
                center,
                "piece_rate",
                10_000,
                "good_quantity",
                0,
                "rejected_quantity",
                0);
    }

    private UUID signedIn(String card, String pin) {
        UUID session = UUID.randomUUID();
        Reply reply = signIn(account1, session, card, pin);
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(200);
        return session;
    }

    private String begin(String time, String card, String pin) {
        return begin(op1, time, card, pin);
    }

    private String begin(UUID operation, String time, String card, String pin) {
        at(DAY + "T" + time);
        Reply reply = start(account1, signedIn(card, pin), operation, m1);
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(201);
        return reply.text("id");
    }

    private void end(String time, String card, String pin, String entry, String good, String rejected) {
        at(DAY + "T" + time);
        Reply reply = finish(account1, signedIn(card, pin), entry, good, rejected);
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(200);
    }

    private String work(String from, String to, String card, String pin, String good) {
        return work(op1, from, to, card, pin, good);
    }

    private String work(UUID operation, String from, String to, String card, String pin, String good) {
        String entry = begin(operation, from, card, pin);
        end(to, card, pin, entry, good, "0");
        return entry;
    }

    /** Công nhân sửa số sau khi quản đốc đã gom. */
    private String finishAgain(String entry) {
        UUID session = signedIn("T-05", pin1);
        return station(
                        account1,
                        body(put("/api/station/sessions/" + session + "/entries/" + entry), quantities("41", "0"))
                                .header(
                                        "If-Match",
                                        foreman(get("/api/station-entries/" + entry))
                                                .etag()))
                .text("code");
    }

    private Reply stop(UUID machine, String reason, @Nullable String note) {
        return station(
                account1,
                postJson(
                        "/api/station/sessions/" + signedIn("T-05", pin1) + "/machine-stops",
                        "{\"equipmentId\":\"" + machine + "\",\"reason\":\"" + reason + "\""
                                + (note == null ? "" : ",\"note\":\"" + note + "\"") + "}"));
    }

    private Reply resume(UUID machine) {
        return station(
                account1,
                postJson(
                        "/api/station/sessions/" + signedIn("T-05", pin1) + "/machine-stops/" + machine + "/resume",
                        "{}"));
    }

    private Reply foreman(MockHttpServletRequestBuilder request) {
        return as(foreman, request);
    }

    private Reply as(UUID user, MockHttpServletRequestBuilder request) {
        return call(request, TestPrincipals.user(tenant, user, FOREMAN));
    }

    private Reply gather(String shift, @Nullable String ifMatch) {
        MockHttpServletRequestBuilder request = postJson(
                "/api/operation-reports/from-station",
                "{\"orgUnitId\":\"" + workshop + "\",\"docDate\":\"" + DAY + "\",\"shift\":\"" + shift + "\"}");
        return foreman(ifMatch == null ? request : request.header("If-Match", ifMatch));
    }

    private Reply report(String id) {
        return foreman(get("/api/operation-reports/" + id));
    }

    private JsonNode check(Reply report) {
        Reply reply = foreman(get("/api/operation-reports/" + report.text("id") + "/station-check"));
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(200);
        return reply.body();
    }

    private void submit(Reply report) {
        Reply reply = foreman(postJson("/api/operation-reports/" + report.text("id") + "/submit", "{}"));
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(200);
    }

    private Reply approve(Reply report, UUID approver) {
        String id = report.text("id");
        return as(
                approver,
                postJson("/api/operation-reports/" + id + "/approve", "{}")
                        .header("If-Match", report(id).etag()));
    }

    private Reply post(Reply report) {
        assertThat(report.text("id")).as(report.body().toString()).isNotEmpty();
        submit(report);
        return approve(report, manager);
    }

    private Reply close() {
        return foreman(postJson(
                        "/api/production-orders/" + order + "/close",
                        "{\"closedOn\":\"2027-01-13\",\"reason\":\"Khách hủy đơn hàng\"}")
                .header(
                        "If-Match",
                        "\"" + count("select version from mfg.production_order where id = '" + order + "'") + "\""));
    }

    private Reply discard(Reply entry) {
        return foreman(postJson("/api/station-entries/" + entry.text("id") + "/void", "{\"reason\":\"" + REASON + "\"}")
                .header("If-Match", entry.etag()));
    }

    private Reply correct(Reply entry, String from, String to, String good) {
        return foreman(change(entry, from, to, good));
    }

    private static MockHttpServletRequestBuilder change(Reply entry, String from, String to, String good) {
        return body(
                        put("/api/station-entries/" + entry.text("id")),
                        change(DAY + "T" + from + ":00+07:00", DAY + "T" + to + ":00+07:00", good, REASON))
                .header("If-Match", entry.etag());
    }

    private static String change(String from, String to, String good, String reason) {
        return "{\"startedAt\":\"" + from + "\",\"finishedAt\":\"" + to + "\",\"goodQuantity\":\"" + good
                + "\",\"rejectedQuantity\":\"0\",\"reason\":\"" + reason + "\"}";
    }

    private static String addition(
            UUID employee, UUID operation, @Nullable UUID machine, String from, String to, String good) {
        return "{\"employeeId\":\"" + employee + "\",\"operationId\":\"" + operation + "\","
                + (machine == null ? "" : "\"equipmentId\":\"" + machine + "\",")
                + change(DAY + "T" + from + ":00+07:00", DAY + "T" + to + ":00+07:00", good, REASON)
                        .substring(1);
    }

    private long entries(String filter) {
        return foreman(get("/api/station-entries?orgUnitId=" + workshop + "&from=" + DAY + "&to=" + DAY + filter))
                .body()
                .path("totalItems")
                .asLong();
    }

    private long goodOf(UUID operation) {
        return count("select good_quantity from mfg.production_order_operation where id = '" + operation + "'");
    }

    /** Mỗi dòng: giờ công, giờ máy, đạt, hỏng, tiền khoán. */
    private static List<String> lines(Reply report) {
        List<String> lines = new ArrayList<>();
        for (JsonNode line : report.body().path("lines")) {
            List<String> numbers = new ArrayList<>();
            for (String field :
                    List.of("laborHours", "machineHours", "goodQuantity", "rejectedQuantity", "pieceAmount")) {
                BigDecimal value = line.path(field).asDecimal();
                numbers.add(
                        value.signum() == 0 ? "0" : value.stripTrailingZeros().toPlainString());
            }
            lines.add(String.join(" ", numbers));
        }
        return lines;
    }
}
