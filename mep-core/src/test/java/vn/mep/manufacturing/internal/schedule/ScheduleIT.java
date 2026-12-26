package vn.mep.manufacturing.internal.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.RawRows;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Xếp lịch xưởng từ yêu cầu qua outbox tới lúc xem (thiết kế GĐ 5 lát 6 mục 4–6), theo số xếp tay ở
 * {@code docs/phases/gd5/data/README.md} mục 12.1–12.3.
 */
@MepWorkerIntegrationTest
class ScheduleIT {

    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("dd/HH:mm");
    private static final String[] PLANNER = {
        "manufacturing.plan:read", "manufacturing.plan:create", "manufacturing.plan:update"
    };

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    MutableClock clock;

    @Autowired
    OutboxProcessor processor;

    @Autowired
    ScheduleRunner runner;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    private UUID tenant;
    private UUID workshop;
    private UUID day;
    private UUID tt1;
    private UUID tt2;
    private UUID m1;
    private UUID m2;
    private UUID m3;
    private UUID l1;
    private UUID l3;
    private UUID l3first;

    @BeforeEach
    void plant() {
        at("2027-01-11T08:00");
        tenant = TenantFixtures.newTenant();
        workshop = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        RawRows.write(tenant, rows -> {
            day = shift(rows, "HC");
            tt1 = center(rows, "TT1");
            tt2 = center(rows, "TT2");
            capacity(rows, tt1, 2, "80", day);
            capacity(rows, tt2, 1, "100", day);
            m1 = machine(rows, "M1", tt1);
            m2 = machine(rows, "M2", tt1);
            m3 = machine(rows, "M3", tt2);
            upkeep(rows, "PBT-2027-000001", m2, "2027-01-12", "4");
            l1 = order(rows, "L1", 100, "2027-01-11", "2027-01-13");
            operation(rows, l1, 1, tt1, "0.08", "0", 0);
            operation(rows, l1, 2, tt2, "0", "0.06", 0);
            UUID l2 = order(rows, "L2", 200, "2027-01-11", "2027-01-14");
            operation(rows, l2, 1, tt1, "0.04", "9", 0);
            operation(rows, l2, 2, tt2, "0.05", "0", 0);
            l3 = order(rows, "L3", 50, "2027-01-12", "2027-01-14");
            l3first = operation(rows, l3, 1, tt2, "0.08", "0", 0);
            operation(rows, l3, 2, tt1, "0.064", "0", 0);
        });
    }

    @Test
    void theHandMadeScheduleComesBackThroughTheApi() {
        String before = orderRows();
        Reply requested = request("{}");
        assertThat(requested.status()).isEqualTo(202);
        assertThat(requested.text("status")).isEqualTo("REQUESTED");
        assertThat(requested.text("until")).isEqualTo("2027-03-12");
        drain();

        JsonNode run = ok(get("/api/schedule-runs/" + requested.text("id"))).body();
        assertThat(run.path("issues")).isEmpty();
        JsonNode summary = run.path("run");
        assertThat(summary.path("status").asString()).isEqualTo("DONE");
        assertThat(summary.path("orderCount").asInt()).isEqualTo(3);
        assertThat(summary.path("lateCount").asInt()).isEqualTo(1);
        assertThat(summary.path("unscheduledCount").asInt()).isZero();
        assertThat(summary.path("bottleneckWorkCenterId").asString()).isEqualTo(tt2.toString());
        assertThat(summary.path("bottleneckWaitHours").asString()).isEqualTo("18.0000");

        assertThat(schedule(""))
                .containsExactly(
                        "L1-1 M1 11/08:00 > 12/10:00 chờ 0",
                        "L2-1 M2 11/08:00 > 12/15:00 chờ 0",
                        "L1-2 M3 12/10:00 > 12/17:00 chờ 0",
                        "L2-2 M3 13/08:00 > 14/10:00 chờ 2",
                        "L3-1 M3 14/10:00 > 14/15:00 chờ 18",
                        "L3-2 M1 14/15:00 > 15/10:00 chờ 0");
        assertThat(schedule("&workCenterId=" + tt2 + "&from=2027-01-12&to=2027-01-12"))
                .containsExactly("L1-2 M3 12/10:00 > 12/17:00 chờ 0");
        assertThat(schedule("&from=2027-01-15"))
                .as("việc vắt qua ngày vẫn hiện ở ngày sau")
                .containsExactly("L3-2 M1 14/15:00 > 15/10:00 chờ 0");

        assertThat(orders("")).containsExactly("L1 12/17:00 0 -", "L2 14/10:00 0 TT2", "L3 15/10:00 1 TT2");
        assertThat(orders("?late=true")).containsExactly("L3 15/10:00 1 TT2");
        assertThat(load("2027-01-11", "2027-01-15"))
                .containsExactly(
                        "TT1 11 16/16 100",
                        "TT1 12 4/12 33.33",
                        "TT1 13 0/16 0",
                        "TT1 14 2/16 12.5",
                        "TT1 15 2/16 12.5",
                        "TT2 11 0/8 0",
                        "TT2 12 6/8 75",
                        "TT2 13 8/8 100",
                        "TT2 14 6/8 75",
                        "TT2 15 0/8 0");
        assertThat(orderRows()).as("xếp lịch không ghi gì vào lệnh").isEqualTo(before);
    }

    @Test
    void aPinAndAPriorityChangeTheNextRunOnly() {
        run();
        String pin = "/api/schedule-pins/" + l3first;
        String at = "{\"startAt\":\"2027-01-12T08:00:40+07:00\"}";
        assertThat(call(put(pin).contentType(MediaType.APPLICATION_JSON).content(at), PLANNER)
                        .status())
                .isEqualTo(428);
        Reply pinned = ok(ifMatch(put(pin), "\"0\"", at));
        assertThat(pinned.text("startAt")).isEqualTo("2027-01-12T01:00:00Z");
        assertThat(pinned.etag()).isEqualTo("\"1\"");
        assertThat(call(ifMatch(put(pin), "\"0\"", at), PLANNER).text("code")).isEqualTo("MEP-API-CONFLICT");
        assertThat(ok(get("/api/schedule-pins")).body().path("items")).hasSize(1);
        assertThat(orders("?late=true")).as("chưa xếp lại").hasSize(1);

        String[] expected = {
            "L1-1 M1 11/08:00 > 12/10:00 chờ 0",
            "L2-1 M2 11/08:00 > 12/15:00 chờ 0",
            "L3-1 M3 12/08:00 > 12/12:00 chờ 0",
            "L3-2 M1 12/13:00 > 12/17:00 chờ 0",
            "L1-2 M3 12/13:00 > 13/10:00 chờ 2",
            "L2-2 M3 13/10:00 > 14/12:00 chờ 4"
        };
        run();
        assertThat(schedule("")).containsExactlyInAnyOrder(expected);
        assertThat(orders("?late=true")).isEmpty();

        assertThat(call(delete(pin).header("If-Match", "\"1\""), PLANNER).status())
                .isEqualTo(204);
        String priority = "/api/schedule-priorities/" + l3;
        assertThat(call(ifMatch(put(priority), "\"0\"", "{\"priority\":1000}"), PLANNER)
                        .status())
                .isEqualTo(400);
        assertThat(ok(ifMatch(put(priority), "\"0\"", "{\"priority\":7}")).etag())
                .isEqualTo("\"1\"");
        assertThat(ok(ifMatch(put(priority), "\"1\"", "{\"priority\":1}")).etag())
                .isEqualTo("\"2\"");
        run();
        assertThat(schedule("")).containsExactlyInAnyOrder(expected);

        assertThat(call(delete(priority).header("If-Match", "\"2\""), PLANNER).status())
                .isEqualTo(204);
        assertThat(call(delete(priority).header("If-Match", "\"2\""), PLANNER).status())
                .isEqualTo(404);
        run();
        assertThat(orders("?late=true")).hasSize(1);
    }

    @Test
    void onlyOpenOrdersAndFutureTimesCanBeAdjusted() {
        String pin = "/api/schedule-pins/" + l3first;
        for (String wrong : List.of("2027-01-11T07:59:00+07:00", "2027-07-11T08:00:00+07:00")) {
            Reply reply = call(ifMatch(put(pin), "\"0\"", "{\"startAt\":\"" + wrong + "\"}"), PLANNER);
            assertThat(reply.text("code")).as(wrong).isEqualTo("MEP-MFG-SCHEDULE-INVALID");
        }
        assertThat(call(ifMatch(put("/api/schedule-priorities/" + l3first), "\"0\"", "{\"priority\":1}"), PLANNER)
                        .status())
                .as("id của công đoạn không phải id của lệnh")
                .isEqualTo(404);
        ok(ifMatch(put(pin), "\"0\"", "{\"startAt\":\"2027-01-12T08:00:00+07:00\"}"));
        ok(ifMatch(put("/api/schedule-priorities/" + l3), "\"0\"", "{\"priority\":1}"));
        run();

        close(l3);
        assertThat(ok(get("/api/schedule-pins")).body().path("items")).isEmpty();
        assertThat(ok(get("/api/schedule-priorities")).body().path("items")).isEmpty();
        assertThat(call(ifMatch(put("/api/schedule-priorities/" + l3), "\"1\"", "{\"priority\":2}"), PLANNER)
                        .text("code"))
                .isEqualTo("MEP-MFG-ORDER-NOT-OPEN");
        assertThat(ok(get("/api/schedule/orders"))
                        .body()
                        .path("items")
                        .valueStream()
                        .filter(row -> row.path("orderClosed").asBoolean()))
                .as("lịch cũ vẫn còn, có dấu đã đóng")
                .hasSize(1);
        run();
        assertThat(orders("")).hasSize(2);
    }

    @Test
    void oneRunAtATimeAndARepeatedEventChangesNothing() {
        List<Integer> statuses =
                Concurrency.runTogether(
                                2, Duration.ofSeconds(60), () -> request("{}").status())
                        .stream()
                        .map(Concurrency.Outcome::value)
                        .toList();
        assertThat(statuses).containsExactlyInAnyOrder(202, 409);
        assertThat(request("{}").text("code")).isEqualTo("MEP-MFG-SCHEDULE-RUNNING");
        drain();
        List<String> first = resultIds();
        UUID done = UUID.fromString(ok(get("/api/schedule-runs"))
                .body()
                .path("items")
                .path(0)
                .path("id")
                .asString());
        AsTenantUser.run(tenant, () -> runner.run(done), "manufacturing.plan:create");
        assertThat(resultIds()).isEqualTo(first);

        String stuck = request("{}").text("id");
        clock.advance(Duration.ofMinutes(14));
        assertThat(request("{}").status()).isEqualTo(409);
        clock.advance(Duration.ofMinutes(1));
        String next = request("{}").text("id");
        drain();
        assertThat(status(stuck)).isEqualTo("FAILED");
        assertThat(status(next)).isEqualTo("DONE");
        assertThat(resultIds()).hasSize(first.size()).doesNotContainAnyElementsOf(first);
        assertThat(ok(get("/api/schedule-runs/" + done)).body().path("issues")).isEmpty();
    }

    @Test
    void theRequestedRangeIsChecked() {
        for (String until : List.of("2027-01-10", "2027-07-11")) {
            Reply reply = request("{\"until\":\"" + until + "\"}");
            assertThat(reply.text("code")).as(until).isEqualTo("MEP-MFG-SCHEDULE-INVALID");
            assertThat(reply.body().path("errors").path(0).path("field").asString())
                    .isEqualTo("until");
        }
        assertThat(request("{\"until\":\"2027-07-10\"}").status()).isEqualTo(202);
        assertThat(call(get("/api/schedule/load?from=2027-01-01&to=2027-03-04"), PLANNER)
                        .status())
                .as("63 ngày")
                .isEqualTo(400);
        assertThat(load("2027-01-01", "2027-03-03")).isEmpty();
    }

    @Test
    void whatIsMissingIsReportedAndTheRestIsStillScheduled() {
        RawRows.write(tenant, rows -> {
            UUID undeclared = center(rows, "TT9");
            UUID broken = center(rows, "TT8");
            UUID noBreakStart = rows.insert(
                    "hr.shift",
                    "code",
                    "THIEU",
                    "start_time",
                    "08:00",
                    "end_time",
                    "17:00",
                    "break_minutes",
                    60,
                    "night_hours",
                    0,
                    "status",
                    "ACTIVE");
            capacity(rows, broken, 1, "100", noBreakStart);
            machine(rows, "M9", tt2);
            order(rows, "L4", 10, "2027-01-11", "2027-01-13");
            UUID noCapacity = order(rows, "L5", 10, "2027-01-11", "2027-01-13");
            operation(rows, noCapacity, 1, undeclared, "1", "0", 0);
            UUID noHours = order(rows, "L6", 10, "2027-01-11", "2027-01-13");
            operation(rows, noHours, 1, tt1, "0", "0", 0);
            UUID draft = order(rows, "L7", 10, "2027-01-11", "2027-01-13", "PENDING_APPROVAL");
            operation(rows, draft, 1, tt1, "1", "0", 0);
        });
        JsonNode run = run();
        assertThat(run.path("issues")
                        .valueStream()
                        .map(issue -> issue.path("kind").asString()))
                .containsExactlyInAnyOrder(
                        "EXTRA_MACHINES", "SHIFT_INVALID", "NO_ROUTING", "NO_CAPACITY", "NO_STANDARD_TIME");
        assertThat(run.path("run").path("unscheduledCount").asInt()).isEqualTo(1);
        assertThat(run.path("run").path("orderCount").asInt()).isEqualTo(5);
        assertThat(schedule("")).hasSize(7).contains("L6-1 - 11/08:00 > 11/08:00 chờ 0");
        assertThat(orders("")).contains("L5 - - -", "L3 15/10:00 1 TT2");
    }

    /** Nhân sự sửa giờ ca sau khi xưởng đã khai năng lực. */
    @Test
    void shiftsThatStartedToOverlapAreReportedAndCountedOnce() {
        RawRows.write(tenant, rows -> {
            UUID second = shift(rows, "CHIEU");
            UUID center = center(rows, "TT7");
            capacity(rows, center, 1, "100", day);
            rows.insert(
                    "mfg.work_center_day",
                    "work_center_id",
                    center,
                    "work_date",
                    "2027-01-13",
                    "shift_ids",
                    "{" + day + "," + second + "}");
        });
        update("update hr.shift set start_time = '15:00', end_time = '20:00', break_minutes = 0, break_start = null"
                + " where code = 'CHIEU'");
        JsonNode issues = run().path("issues");
        assertThat(issues).hasSize(1);
        assertThat(issues.path(0).path("kind").asString()).isEqualTo("SHIFT_INVALID");
        assertThat(issues.path(0).path("message").asString()).contains("TT7 chồng giờ nhau từ ngày 2027-01-13");
        assertThat(load("2027-01-13", "2027-01-13")).contains("TT7 13 0/11 0");
    }

    @Test
    void aStoppedMachineIsAvoidedUntilItIsExpectedToRun() {
        UUID stop = RawRowsId.of(
                tenant,
                rows -> rows.insert(
                        "mnt.downtime",
                        "equipment_id",
                        m3,
                        "org_unit_id",
                        workshop,
                        "work_center_id",
                        tt2,
                        "started_at",
                        "2027-01-11 07:00+07",
                        "expected_end_at",
                        "2027-01-13 09:00+07",
                        "reason",
                        "BREAKDOWN"));
        assertThat(run().path("issues")).isEmpty();
        assertThat(schedule("&workCenterId=" + tt2)).first().isEqualTo("L1-2 M3 13/09:00 > 13/16:00 chờ 7");

        update("update mnt.downtime set expected_end_at = null where id = '" + stop + "'");
        JsonNode run = run();
        assertThat(run.path("issues").path(0).path("kind").asString()).isEqualTo("MACHINE_DOWN");
        assertThat(schedule("&workCenterId=" + tt2)).first().isEqualTo("L1-2 M3 12/10:00 > 12/17:00 chờ 0");

        update("update mnt.downtime set ended_at = '2027-01-11 07:30+07', lost_hours = 0 where id = '" + stop + "'");
        assertThat(run().path("issues")).isEmpty();
    }

    /** Đã báo 60 cái ở công đoạn đầu: phần còn lại giữ máy trước cả lệnh gấp hơn. */
    @Test
    void reportedWorkIsNotScheduledAgain() {
        update("update mfg.production_order_operation set good_quantity = 60 where production_order_id = '" + l1
                + "' and op_no = 1");
        ok(ifMatch(put("/api/schedule-priorities/" + l3), "\"0\"", "{\"priority\":1}"));
        run();
        assertThat(schedule("")).contains("L1-1 M1 11/08:00 > 11/12:00 chờ 0");
        assertThat(ok(get("/api/schedule/operations"))
                        .body()
                        .path("items")
                        .path(0)
                        .path("quantity")
                        .asString())
                .isEqualTo("40.0000");
    }

    /** Quy mô của thiết kế mục 8, tính cả đọc và ghi database. */
    @Test
    void fiveHundredOrdersFinishWithinFiveSeconds() {
        RawRows.write(tenant, rows -> {
            List<UUID> centers = new ArrayList<>();
            for (int c = 0; c < 20; c++) {
                UUID center = center(rows, "C" + c);
                capacity(rows, center, 3, "90", day);
                centers.add(center);
            }
            UUID order = order(rows, "MAU", 100, "2027-01-11", "2027-02-01");
            rows.copies("mfg.production_order", order, 499, "'id', gen_random_uuid(), 'doc_no', 'N' || i");
            // Công đoạn của lệnh mẫu; các lệnh chép nhận công đoạn ở câu lệnh dưới.
            for (int o = 1; o <= 5; o++) {
                operation(rows, order, o, centers.get(o * 3), "0.05", "0", 0);
            }
        });
        AsTenantUser.run(
                tenant, () -> tx.executeWithoutResult(status -> jdbc.sql("""
                                insert into mfg.production_order_operation
                                select r.* from mfg.production_order_operation t
                                    join mfg.production_order m on m.id = t.production_order_id and m.doc_no = 'MAU'
                                    join mfg.production_order o on o.doc_no like 'N%'
                                    cross join lateral jsonb_populate_record(t, jsonb_build_object('id', gen_random_uuid(),
                                        'production_order_id', o.id, 'work_center_id', (select w.id from mfg.work_center w
                                            where w.code = 'C' || (abs(hashtext(o.doc_no || t.op_no)) % 20)))) r
                                """).update()));
        assertThat(request("{\"until\":\"2027-07-10\"}").status()).isEqualTo(202);
        long started = System.nanoTime();
        drain();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
        assertThat(select("select count(*)::text from mfg.schedule_operation")).containsExactly("2506");
    }

    @Test
    void permissionsAndTenantsAreSeparate() {
        run();
        assertThat(call(postJson("/api/schedule-runs", "{}"), "manufacturing.plan:read")
                        .status())
                .isEqualTo(403);
        for (String path : List.of(
                "/api/schedule-runs",
                "/api/schedule/operations",
                "/api/schedule/orders",
                "/api/schedule/load?from=2027-01-11&to=2027-01-12",
                "/api/schedule-pins",
                "/api/schedule-priorities")) {
            assertThat(call(get(path), "manufacturing.order:read").status())
                    .as(path)
                    .isEqualTo(403);
        }
        assertThat(call(
                                ifMatch(
                                        put("/api/schedule-pins/" + l3first),
                                        "\"0\"",
                                        "{\"startAt\":\"2027-01-12T08:00:00Z\"}"),
                                "manufacturing.plan:read")
                        .status())
                .isEqualTo(403);

        UUID mine = tenant;
        tenant = TenantFixtures.newTenant();
        run();
        assertThat(orders("")).isEmpty();
        assertThat(call(ifMatch(put("/api/schedule-priorities/" + l3), "\"0\"", "{\"priority\":1}"), PLANNER)
                        .status())
                .isEqualTo(404);
        tenant = mine;
        assertThat(orders(""))
                .as("lần xếp của doanh nghiệp khác không xóa lịch này")
                .hasSize(3);
        assertThat(AsTenantUser.sqlState("mep_app", tenant, "delete from mfg.schedule_run"))
                .isEqualTo("42501");
    }

    // ---- dữ liệu

    /** {@link RawRows#write} không trả giá trị. */
    private static final class RawRowsId {

        static UUID of(UUID tenant, java.util.function.Function<RawRows, UUID> insert) {
            List<UUID> ids = new ArrayList<>();
            RawRows.write(tenant, rows -> ids.add(insert.apply(rows)));
            return ids.getFirst();
        }
    }

    private static UUID shift(RawRows rows, String code) {
        return rows.insert(
                "hr.shift",
                "code",
                code,
                "start_time",
                "08:00",
                "end_time",
                "17:00",
                "break_minutes",
                60,
                "break_start",
                "12:00",
                "night_hours",
                0,
                "status",
                "ACTIVE");
    }

    private UUID center(RawRows rows, String code) {
        return rows.insert("mfg.work_center", "code", code, "name", code, "org_unit_id", workshop, "status", "ACTIVE");
    }

    private static void capacity(RawRows rows, UUID center, int machines, String percent, UUID shift) {
        rows.insert(
                "mfg.work_center_capacity",
                "work_center_id",
                center,
                "machine_count",
                machines,
                "efficiency_percent",
                percent,
                "shift_ids",
                "{" + shift + "}",
                "version",
                0);
    }

    private UUID machine(RawRows rows, String code, UUID center) {
        return rows.insert(
                "mnt.equipment",
                "code",
                code,
                "name",
                "Máy " + code,
                "org_unit_id",
                workshop,
                "work_center_id",
                center,
                "status",
                "ACTIVE");
    }

    private static void upkeep(RawRows rows, String code, UUID machine, String plannedOn, String hours) {
        rows.insert(
                "mnt.maintenance_order",
                "code",
                code,
                "kind",
                "REPAIR",
                "equipment_id",
                machine,
                "planned_on",
                plannedOn,
                "estimated_hours",
                hours,
                "status",
                "OPEN");
    }

    private UUID order(RawRows rows, String no, int quantity, String start, String due) {
        return order(rows, no, quantity, start, due, "APPROVED");
    }

    private UUID order(RawRows rows, String no, int quantity, String start, String due, String status) {
        return rows.insert(
                "mfg.production_order",
                "status",
                status,
                "doc_no",
                no,
                "org_unit_id",
                workshop,
                "quantity",
                quantity,
                "start_date",
                start,
                "due_date",
                due,
                "received_quantity",
                0,
                "rejected_quantity",
                0);
    }

    private static UUID operation(
            RawRows rows, UUID order, int no, UUID center, String machineHours, String laborHours, int good) {
        return rows.insert(
                "mfg.production_order_operation",
                "production_order_id",
                order,
                "op_no",
                no,
                "work_center_id",
                center,
                "machine_hours",
                machineHours,
                "labor_hours",
                laborHours,
                "good_quantity",
                good,
                "rejected_quantity",
                0);
    }

    private void close(UUID order) {
        update("update mfg.production_order set closed_on = '2027-01-11', closed_by = id where id = '" + order + "'");
    }

    private void update(String sql) {
        AsTenantUser.run(
                tenant,
                () -> tx.executeWithoutResult(
                        status -> assertThat(jdbc.sql(sql).update()).isEqualTo(1)));
    }

    // ---- hỗ trợ

    private void at(String local) {
        clock.setInstant(LocalDateTime.parse(local).atZone(VIETNAM).toInstant());
    }

    private Reply request(String body) {
        return call(postJson("/api/schedule-runs", body), PLANNER);
    }

    /** Yêu cầu, xếp, trả lần chạy vừa xong. */
    private JsonNode run() {
        Reply requested = request("{}");
        assertThat(requested.status()).as(requested.body().toString()).isEqualTo(202);
        drain();
        JsonNode run = ok(get("/api/schedule-runs/" + requested.text("id"))).body();
        assertThat(run.path("run").path("status").asString()).isEqualTo("DONE");
        return run;
    }

    private void drain() {
        while (processor.processBatch() > 0) {
            // tới khi hết việc
        }
    }

    private String status(String run) {
        return ok(get("/api/schedule-runs/" + run))
                .body()
                .path("run")
                .path("status")
                .asString();
    }

    private String orderRows() {
        return select("""
                select string_agg(o::text, '|' order by o.id) || (select string_agg(p::text, '|' order by p.id)
                    from mfg.production_order_operation p) from mfg.production_order o
                """).getFirst();
    }

    private List<String> resultIds() {
        return select("""
                select id::text from mfg.schedule_operation union all select id::text from mfg.schedule_order
                union all select id::text from mfg.schedule_load order by 1
                """);
    }

    private List<String> select(String sql) {
        return AsTenantUser.call(
                tenant,
                () -> tx.execute(status -> jdbc.sql(sql).query(String.class).list()));
    }

    /** "lệnh-công đoạn máy bắt đầu > kết thúc chờ giờ". */
    private List<String> schedule(String query) {
        return ok(get("/api/schedule/operations?size=100" + query))
                .body()
                .path("items")
                .valueStream()
                .map(row ->
                        row.path("orderNo").asString() + "-" + row.path("opNo").asInt() + " "
                                + (row.path("equipmentCode").isNull()
                                        ? "-"
                                        : row.path("equipmentCode").asString())
                                + " " + local(row.path("startAt")) + " > " + local(row.path("endAt")) + " chờ "
                                + plain(row.path("waitHours")))
                .toList();
    }

    /** "lệnh xong ngày-trễ nơi-chờ-lâu-nhất". */
    private List<String> orders(String query) {
        return ok(get("/api/schedule/orders" + query))
                .body()
                .path("items")
                .valueStream()
                .map(row -> row.path("orderNo").asString() + " " + local(row.path("finishAt")) + " "
                        + (row.path("lateDays").isNull()
                                ? "-"
                                : row.path("lateDays").asInt())
                        + " "
                        + (row.path("longestWaitCenterCode").isNull()
                                ? "-"
                                : row.path("longestWaitCenterCode").asString()))
                .toList();
    }

    private List<String> load(String from, String to) {
        return ok(get("/api/schedule/load?from=" + from + "&to=" + to))
                .body()
                .valueStream()
                .map(row -> row.path("workCenterCode").asString() + " "
                        + row.path("date").asString().substring(8) + " " + plain(row.path("scheduledHours")) + "/"
                        + plain(row.path("availableHours")) + " " + plain(row.path("loadPercent")))
                .collect(Collectors.toList());
    }

    private static String local(JsonNode instant) {
        return instant.isNull()
                ? "-"
                : SHORT.format(Instant.parse(instant.asString()).atZone(VIETNAM));
    }

    private static String plain(JsonNode number) {
        BigDecimal value = new BigDecimal(number.asString());
        return value.signum() == 0 ? "0" : value.stripTrailingZeros().toPlainString();
    }

    private static MockHttpServletRequestBuilder ifMatch(
            MockHttpServletRequestBuilder request, String etag, String body) {
        return request.header("If-Match", etag)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private record Reply(
            int status, JsonNode body, @Nullable String etag) {

        String text(String field) {
            return body.path(field).asString("");
        }
    }

    private Reply ok(MockHttpServletRequestBuilder request) {
        Reply reply = call(request, PLANNER);
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(200);
        return reply;
    }

    private Reply call(MockHttpServletRequestBuilder request, String... permissions) {
        try {
            MockHttpServletResponse response = mvc.perform(
                            request.with(authentication(TestPrincipals.user(tenant, UUID.randomUUID(), permissions))))
                    .andReturn()
                    .getResponse();
            String body = response.getContentAsString(StandardCharsets.UTF_8);
            return new Reply(
                    response.getStatus(), json.readTree(body.isEmpty() ? "{}" : body), response.getHeader("ETag"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
