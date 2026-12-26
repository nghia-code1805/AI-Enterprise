package vn.mep.manufacturing.internal.workcenter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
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
import vn.mep.platform.internal.task.TenantTaskRunner;
import vn.mep.platform.kernel.ScheduledTenantTask;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.RawRows;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Năng lực trung tâm công việc, giờ kế hoạch chốt mỗi đêm và OEE (thiết kế GĐ 5 lát 6 mục 3 và 7), theo số tính tay ở
 * {@code docs/phases/gd5/data/README.md} mục 12.6.
 */
@MepWorkerIntegrationTest
class CapacityIT {

    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final String[] PLANNER = {"manufacturing.work-center:read", "manufacturing.work-center:update"};
    private static final String[] MANAGER = {"reporting.production:read"};
    private static final String[] FOREMAN = {"maintenance.downtime:read"};
    private static final String JANUARY = "from=2027-01-01&to=2027-01-31";

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    MutableClock clock;

    @Autowired
    TenantTaskRunner tasks;

    @Autowired
    List<ScheduledTenantTask> scheduled;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    private UUID tenant;
    private UUID workshop;
    private UUID center;
    private UUID machine;
    private UUID day;
    private UUID night;
    private UUID dawn;
    private UUID noBreakStart;
    private UUID retired;

    @BeforeEach
    void setUp() {
        at("2027-01-01T08:00");
        tenant = TenantFixtures.newTenant();
        workshop = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        RawRows.write(tenant, rows -> {
            center = rows.insert(
                    "mfg.work_center", "code", "TT2", "name", "Máy tiện", "org_unit_id", workshop, "status", "ACTIVE");
            machine = rows.insert(
                    "mnt.equipment",
                    "code",
                    "M3",
                    "name",
                    "Máy M3",
                    "org_unit_id",
                    workshop,
                    "work_center_id",
                    center,
                    "status",
                    "ACTIVE");
            day = shift(rows, "HC", "08:00", "17:00", 60, "12:00", "ACTIVE");
            night = shift(rows, "DEM", "22:00", "06:00", 30, "02:00", "ACTIVE");
            dawn = shift(rows, "SOM", "05:00", "08:00", 0, null, "ACTIVE");
            noBreakStart = shift(rows, "THIEU", "08:00", "17:00", 60, null, "ACTIVE");
            retired = shift(rows, "CU", "08:00", "12:00", 0, null, "INACTIVE");
            rows.insert("hr.holiday", "holiday_date", "2027-01-01", "name", "Tết Dương lịch");
        });
    }

    @Test
    void oeeOfAMonthMatchesTheHandCalculationAndNeverChangesAfterwards() {
        declare(0, 1, day);
        RawRows.write(tenant, this::januaryWork);
        at("2027-02-01T00:05");
        runTask();

        assertThat(plannedHours("2027-01-01", "2027-01-31")).isEqualTo("31 200");
        String expected = "200 135 150 6 20 24 83.33 90 95 71.25";
        assertThat(efficiency(JANUARY)).isEqualTo(expected);
        assertThat(ok(get("/api/reports/equipment-efficiency?" + JANUARY), MANAGER)
                        .body()
                        .path("notes")
                        .toString())
                .doesNotContain("chưa chốt đủ");
        assertThat(ok(get("/api/reports/maintenance?" + JANUARY), MANAGER)
                        .body()
                        .path("total")
                        .path("maintenanceHours")
                        .asString(""))
                .as("báo cáo bảo trì chỉ đếm giờ bảo trì thật, không lẫn giờ không có việc")
                .isEqualTo("4.0000");

        assertThat(efficiency("from=2027-01-01&to=2027-02-01"))
                .as("kỳ có ngày chưa chốt: khả dụng gần đúng 150 / 156, chưa có OEE")
                .isEqualTo("- 135 150 6 20 - 96.15 90 95 -");

        at("2027-02-01T09:00");
        declare(1, 3, day, night);
        at("2027-02-02T00:05");
        runTask();
        assertThat(efficiency(JANUARY))
                .as("thêm máy, thêm ca: tháng trước giữ nguyên")
                .isEqualTo(expected);
        assertThat(plannedHours("2027-02-01", "2027-02-28"))
                .as("3 máy, 8 giờ ca ngày và 7,5 giờ ca đêm")
                .isEqualTo("1 46.5");
    }

    @Test
    void daysMissedByTheWorkerAreClosedOnceAndWithTheOldCapacity() {
        at("2027-01-04T10:00");
        declare(0, 1, day);
        at("2027-01-08T09:00");
        // Bốn đêm worker không chạy. Đổi số máy sáng nay không được làm đổi các ngày đã qua.
        declare(1, 2, day);
        assertThat(plannedHours("2027-01-01", "2027-01-31")).isEqualTo("4 32");
        at("2027-01-11T00:05");
        runTask();
        runTask();
        assertThat(plannedHours("2027-01-01", "2027-01-31"))
                .as("thứ Sáu 8, thứ Bảy 9 mỗi ngày 16 giờ, Chủ nhật 0")
                .isEqualTo("7 64");
    }

    @Test
    void aRetiredCenterHasNoPlannedHours() {
        at("2027-01-04T10:00");
        declare(0, 1, day);
        at("2027-01-06T10:00");
        Reply seen = ok(get("/api/work-centers/" + center), PLANNER);
        ok(
                ifMatch(
                        put("/api/work-centers/" + center),
                        seen.etag(),
                        "{\"name\":\"Máy tiện\",\"status\":\"INACTIVE\"}"),
                PLANNER);
        at("2027-01-09T00:05");
        runTask();
        assertThat(plannedHours("2027-01-01", "2027-01-31"))
                .as("ngày 4 và 5 còn chạy, từ ngày 6 là 0")
                .isEqualTo("5 16");
        assertThat(putCapacity(1, 1, "100", day).firstError()).isEqualTo("workCenterId");
    }

    @Test
    void anOwnDayReplacesTheCalendarAndRecalculatesOnlyItsDay() {
        declare(0, 1, day);
        at("2027-01-20T00:05");
        runTask();
        String before = plannedHours("2027-01-01", "2027-01-31");
        assertThat(before).as("15 ngày làm việc: trừ ba Chủ nhật và ngày lễ").isEqualTo("19 120");

        Reply open = ok(putDay("2027-01-17", "0", "Làm bù", day), PLANNER);
        assertThat(open.etag()).isEqualTo("\"1\"");
        assertThat(plannedHours("2027-01-17", "2027-01-17")).isEqualTo("1 8");
        assertThat(plannedHours("2027-01-01", "2027-01-31")).isEqualTo("19 128");
        assertThat(call(putDay("2027-01-17", "0", null, day), PLANNER).text("code"))
                .isEqualTo("MEP-API-CONFLICT");
        ok(putDay("2027-01-17", "1", null), PLANNER);
        assertThat(plannedHours("2027-01-17", "2027-01-17"))
                .as("ca rỗng là nghỉ")
                .isEqualTo("1 0");

        assertThat(ok(get(path() + "/days?from=2027-01-01&to=2027-12-31"), PLANNER)
                        .body())
                .hasSize(1);
        assertThat(call(delete(path() + "/days/2027-01-17").header("If-Match", "\"2\""), PLANNER)
                        .status())
                .isEqualTo(204);
        assertThat(plannedHours("2027-01-01", "2027-01-31")).isEqualTo(before);
        assertThat(ok(get(path() + "/days?from=2027-01-01&to=2027-12-31"), PLANNER)
                        .body())
                .isEmpty();

        assertThat(call(putDay("2026-12-31", "0", null, day), PLANNER).firstError())
                .isEqualTo("date");
        assertThat(call(putDay("2029-06-01", "0", null, day), PLANNER).firstError())
                .isEqualTo("date");
        ok(putDay("2027-01-23", "0", null, night), PLANNER);
        assertThat(call(putDay("2027-01-24", "0", null, dawn), PLANNER).firstError())
                .as("ca đêm thứ Bảy ra lúc 6 giờ sáng Chủ nhật")
                .isEqualTo("shiftIds");
    }

    @Test
    void capacityIsCheckedBeforeItIsSaved() {
        assertThat(call(get(path() + "/capacity"), PLANNER).status()).isEqualTo(404);
        assertThat(putCapacity(0, 1, "100", noBreakStart).firstError()).isEqualTo("shiftIds[0]");
        assertThat(putCapacity(0, 1, "100", day, retired).firstError()).isEqualTo("shiftIds[1]");
        assertThat(putCapacity(0, 1, "100", UUID.randomUUID()).firstError()).isEqualTo("shiftIds[0]");
        assertThat(putCapacity(0, 1, "100", day, day).firstError()).isEqualTo("shiftIds");
        assertThat(putCapacity(0, 1, "100", night, dawn).firstError()).isEqualTo("shiftIds");
        for (String percent : List.of("0", "200.1", "80.12345")) {
            assertThat(putCapacity(0, 1, percent, day).status()).as(percent).isEqualTo(400);
        }
        assertThat(putCapacity(0, 0, "100", day).status()).isEqualTo(400);
        assertThat(putCapacity(1, 1, "100", day).text("code")).isEqualTo("MEP-API-CONFLICT");
        assertThat(call(putDay("2027-01-10", "0", null, day), PLANNER).status())
                .as("chưa khai năng lực thì chưa có ngày riêng")
                .isEqualTo(404);

        Reply first = putCapacity(0, 2, "80", day, night);
        assertThat(first.status()).isEqualTo(200);
        assertThat(first.text("since")).isEqualTo("2027-01-01");
        assertThat(first.text("efficiencyPercent")).isEqualTo("80.0000");
        assertThat(putCapacity(0, 1, "100", day).text("code")).isEqualTo("MEP-API-CONFLICT");

        assertThat(call(get(path() + "/capacity"), "manufacturing.order:read").status())
                .isEqualTo(403);
        UUID other = TenantFixtures.newTenant();
        assertThat(call(other, get(path() + "/capacity"), PLANNER).status()).isEqualTo(404);
        assertThat(AsTenantUser.sqlState("mep_app", tenant, "delete from mfg.capacity_day"))
                .isEqualTo("42501");
    }

    @Test
    void lostHoursAreSuggestedFromTheCalendarOfTheCenter() {
        String url = "/api/downtimes/suggested-lost-hours?equipmentId=" + machine;
        // Máy hỏng từ 13:00 thứ Bảy tới 10:00 thứ Hai: 45 giờ đồng hồ, xưởng mất 4 + 2 giờ.
        String weekend = url + "&from=2027-01-16T13:00:00+07:00&to=2027-01-18T10:00:00+07:00";
        assertThat(ok(get(weekend), FOREMAN).body().path("hours").isNull())
                .as("chưa khai năng lực")
                .isTrue();
        declare(0, 2, day);
        assertThat(ok(get(weekend), FOREMAN).text("hours")).isEqualTo("6.0000");
        ok(putDay("2027-01-17", "0", "Làm bù", day), PLANNER);
        assertThat(ok(get(weekend), FOREMAN).text("hours")).isEqualTo("14.0000");
        assertThat(call(get(url + "&from=2027-01-18T10:00:00+07:00&to=2027-01-18T10:00:00+07:00"), FOREMAN)
                        .firstError())
                .isEqualTo("to");
    }

    // ---- dữ liệu

    /** Mục 12.6: 1.000 sản phẩm, 0,135 giờ chuẩn mỗi cái, đạt 950, báo 150 giờ; dừng 4 + 16 giờ có kế hoạch, mất 6 giờ. */
    private void januaryWork(RawRows rows) {
        UUID order = rows.insert(
                "mfg.production_order",
                "status",
                "APPROVED",
                "org_unit_id",
                workshop,
                "start_date",
                "2027-01-02",
                "due_date",
                "2027-02-01",
                "quantity",
                1000);
        UUID operation = rows.insert(
                "mfg.production_order_operation",
                "production_order_id",
                order,
                "op_no",
                1,
                "work_center_id",
                center,
                "machine_hours",
                "0.135");
        UUID report = rows.insert(
                "mfg.operation_report", "status", "POSTED", "doc_date", "2027-01-20", "org_unit_id", workshop);
        rows.insert(
                "mfg.operation_report_line",
                "operation_report_id",
                report,
                "production_order_id",
                order,
                "production_order_operation_id",
                operation,
                "good_quantity",
                950,
                "rejected_quantity",
                50,
                "machine_hours",
                150);
        stop(rows, "2027-01-12", "12:00", "4", "MAINTENANCE");
        stop(rows, "2027-01-13", "24:00", "16", "NO_ORDER");
        stop(rows, "2027-01-14", "14:00", "6", "BREAKDOWN");
    }

    private void stop(RawRows rows, String date, String until, String lost, String reason) {
        rows.insert(
                "mnt.downtime",
                "equipment_id",
                machine,
                "org_unit_id",
                workshop,
                "work_center_id",
                center,
                "started_at",
                date + " 08:00+07",
                "ended_at",
                date + " " + until + "+07",
                "lost_hours",
                lost,
                "reason",
                reason);
    }

    private static UUID shift(
            RawRows rows, String code, String from, String to, int pause, @Nullable String pauseFrom, String status) {
        return rows.insert(
                "hr.shift",
                "code",
                code,
                "start_time",
                from,
                "end_time",
                to,
                "break_minutes",
                pause,
                "break_start",
                pauseFrom,
                "night_hours",
                0,
                "status",
                status);
    }

    // ---- hỗ trợ

    private void at(String local) {
        clock.setInstant(LocalDateTime.parse(local).atZone(VIETNAM).toInstant());
    }

    private void runTask() {
        tasks.run(scheduled.stream()
                .filter(task -> task.name().equals("capacity-days"))
                .findFirst()
                .orElseThrow());
    }

    /** "số ngày đã chốt tổng giờ". */
    private String plannedHours(String from, String to) {
        return AsTenantUser.call(
                tenant,
                () -> tx.execute(status -> jdbc.sql("""
                                select count(*) || ' ' || trim_scale(coalesce(sum(planned_hours), 0)) from mfg.capacity_day
                                where work_center_id = :center and work_date between :from and :to
                                """)
                        .param("center", center)
                        .param("from", LocalDate.parse(from))
                        .param("to", LocalDate.parse(to))
                        .query(String.class)
                        .single()));
    }

    private void declare(int revision, int machines, UUID... shifts) {
        Reply reply = putCapacity(revision, machines, "100", shifts);
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(200);
    }

    private Reply putCapacity(int revision, int machines, String percent, UUID... shifts) {
        return call(
                ifMatch(
                        put(path() + "/capacity"),
                        "\"" + revision + "\"",
                        "{\"machineCount\":" + machines + ",\"efficiencyPercent\":\"" + percent + "\",\"shiftIds\":"
                                + ids(shifts) + "}"),
                PLANNER);
    }

    private MockHttpServletRequestBuilder putDay(String date, String revision, @Nullable String note, UUID... shifts) {
        return ifMatch(
                put(path() + "/days/" + date),
                "\"" + revision + "\"",
                "{\"shiftIds\":" + ids(shifts) + ",\"note\":" + (note == null ? "null" : "\"" + note + "\"") + "}");
    }

    private static String ids(UUID... shifts) {
        return List.of(shifts).stream().map(id -> "\"" + id + "\"").collect(Collectors.joining(",", "[", "]"));
    }

    private String path() {
        return "/api/work-centers/" + center;
    }

    private String efficiency(String query) {
        JsonNode rows = ok(get("/api/reports/equipment-efficiency?" + query), MANAGER)
                .body()
                .path("rows")
                .path("items");
        assertThat(rows).hasSize(1);
        return List.of(
                        "plannedHours",
                        "standardMachineHours",
                        "reportedMachineHours",
                        "lostHours",
                        "plannedStopHours",
                        "unexplainedHours",
                        "availabilityPercent",
                        "performancePercent",
                        "qualityPercent",
                        "oeePercent")
                .stream()
                .map(field -> rows.get(0).path(field))
                .map(value -> value.isNull()
                        ? "-"
                        : new BigDecimal(value.asString(""))
                                .stripTrailingZeros()
                                .toPlainString())
                .collect(Collectors.joining(" "));
    }

    private static MockHttpServletRequestBuilder ifMatch(
            MockHttpServletRequestBuilder request, @Nullable String etag, String body) {
        return request.header("If-Match", String.valueOf(etag))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private record Reply(
            int status, JsonNode body, @Nullable String etag) {

        String text(String field) {
            return body.path(field).asString("");
        }

        /** Trường của lỗi đầu tiên. */
        String firstError() {
            assertThat(text("code")).as(body.toString()).endsWith("-INVALID");
            return body.path("errors").path(0).path("field").asString("");
        }
    }

    private Reply ok(MockHttpServletRequestBuilder request, String... permissions) {
        Reply reply = call(request, permissions);
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(200);
        return reply;
    }

    private Reply call(MockHttpServletRequestBuilder request, String... permissions) {
        return call(tenant, request, permissions);
    }

    private Reply call(UUID as, MockHttpServletRequestBuilder request, String... permissions) {
        try {
            MockHttpServletResponse response = mvc.perform(
                            request.with(authentication(TestPrincipals.user(as, UUID.randomUUID(), permissions))))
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
