package vn.mep.maintenance.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.RawRows;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Giờ dừng máy và khả dụng (thiết kế GĐ 5 lát 4 mục 7), theo số tính tay ở {@code docs/phases/gd5/data/README.md} mục 10.3. Lần dừng ghi
 * qua API thật; giờ máy đã báo dựng thẳng vào bảng.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
class DowntimeIT {

    private static final String[] FOREMAN = {
        "maintenance.downtime:read", "maintenance.downtime:create", "maintenance.downtime:update"
    };
    private static final String[] MANAGER = {"reporting.production:read"};
    private static final String JANUARY = "from=2027-01-01&to=2027-01-31";
    private static final String FEBRUARY = "from=2027-02-01&to=2027-02-28";

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    MutableClock clock;

    private UUID tenant;
    private UUID factory;
    private UUID workshop;
    private UUID otherWorkshop;
    private UUID m1;
    private UUID m2;
    private UUID m3;
    private UUID truck;

    /** TT1 có M1, M2; TT2 có M3; xe tải không thuộc trung tâm nào. */
    @BeforeEach
    void machines() {
        clock.setInstant(Instant.parse("2027-03-01T03:00:00Z"));
        tenant = TenantFixtures.newTenant();
        RawRows.write(tenant, rows -> {
            factory = unit(rows, "NM", "FACTORY", unit(rows, "CT", "LEGAL_ENTITY", null));
            workshop = unit(rows, "PX1", "WORKSHOP", factory);
            otherWorkshop = unit(rows, "PX2", "WORKSHOP", factory);
            UUID tt1 = center(rows, "TT1", workshop);
            UUID tt2 = center(rows, "TT2", otherWorkshop);
            m1 = machine(rows, "M1", workshop, tt1);
            m2 = machine(rows, "M2", workshop, tt1);
            m3 = machine(rows, "M3", otherWorkshop, tt2);
            truck = machine(rows, "XE", factory, null);
            hours(rows, tt1, workshop, "2027-01-15", "320");
            hours(rows, tt1, workshop, "2027-02-15", "300");
            hours(rows, tt2, otherWorkshop, "2027-01-15", "150");
        });
    }

    @Test
    void availabilityMatchesTheHandCalculation() {
        record5();

        assertThat(efficiency(JANUARY)).containsExactly("TT1 320 15 4 95.52", "TT2 150 6 0 96.15");
        assertThat(efficiency(FEBRUARY)).containsExactly("TT1 300 8 0 97.4");
        assertThat(efficiency("from=2027-01-01&to=2027-02-28"))
                .as("cả khoảng thì cộng lại đủ 18 giờ của M2: 620 / (620 + 23)")
                .containsExactly("TT1 620 23 4 96.42", "TT2 150 6 0 96.15");
        assertThat(efficiency(JANUARY + "&orgUnitId=" + otherWorkshop)).containsExactly("TT2 150 6 0 96.15");
        assertThat(ok(get("/api/reports/equipment-efficiency?" + JANUARY), MANAGER)
                        .body()
                        .path("ongoingDowntimes")
                        .asInt(-1))
                .isZero();

        // Số lần hỏng, giờ mất, giờ bảo trì, trung bình mỗi lần hỏng. Lần hỏng của M2 đếm ở tháng 1, trung bình lấy
        // trọn 18 giờ.
        assertThat(maintenance(JANUARY))
                .containsExactly("M1 1 5 4 5", "M2 1 10 0 18", "M3 0 6 0 -", "total 2 21 4 11.5");
        assertThat(maintenance(FEBRUARY)).containsExactly("M2 0 8 0 -", "total 0 8 0 -");
    }

    @Test
    void anOngoingStopIsOnlyCountedUntilItEnds() {
        Reply down = created(m1, content("2027-02-20T08:00:00+07:00", null, null, "BREAKDOWN", null));
        assertThat(efficiency(FEBRUARY)).containsExactly("TT1 300 0 0 100");
        JsonNode report = ok(get("/api/reports/equipment-efficiency?" + FEBRUARY), MANAGER)
                .body();
        assertThat(report.path("ongoingDowntimes").asInt()).isEqualTo(1);
        assertThat(report.path("notes").toString()).contains("Có 1 lần dừng chưa ghi giờ kết thúc");
        assertThat(ok(get("/api/downtimes?ongoing=true"), FOREMAN).body().path("items"))
                .hasSize(1);

        Reply second = create(m1, content("2027-02-21T08:00:00+07:00", null, null, "SETUP", null));
        assertThat(second.text("code")).isEqualTo("MEP-MNT-DOWNTIME-OVERLAP");
        assertThat(second.text("detail")).contains("08:00 20/02/2027 chưa kết thúc");

        String path = "/api/downtimes/" + down.text("id");
        String ended = content("2027-02-20T08:00:00+07:00", "2027-02-20T12:00:00+07:00", "3", "BREAKDOWN", null);
        assertThat(call(put(path).contentType(MediaType.APPLICATION_JSON).content(ended), FOREMAN)
                        .status())
                .isEqualTo(428);
        ok(ifMatch(put(path), down, ended), FOREMAN);
        assertThat(call(ifMatch(put(path), down, ended), FOREMAN).text("code")).isEqualTo("MEP-API-CONFLICT");
        // Lọc theo đơn vị để không gặp kết quả còn giữ 15 giây của lần xem trên.
        assertThat(efficiency(FEBRUARY + "&orgUnitId=" + workshop)).containsExactly("TT1 300 3 0 99.01");
    }

    @Test
    void stopsOfOneMachineNeverOverlap() {
        created(m1, content("2027-01-05T08:00:00+07:00", "2027-01-05T14:00:00+07:00", "5", "BREAKDOWN", null));
        String inside = content("2027-01-05T13:59:00+07:00", "2027-01-05T15:00:00+07:00", "1", "SETUP", null);
        assertThat(create(m1, inside).text("code")).isEqualTo("MEP-MNT-DOWNTIME-OVERLAP");
        assertThat(create(m2, inside).status()).as("máy khác thì được").isEqualTo(201);
        Reply next = created(m1, content("2027-01-05T14:00:00+07:00", "2027-01-05T15:00:00+07:00", "1", "SETUP", null));

        // Hủy rồi thì giờ đó ghi lại được, và lần đã hủy không vào báo cáo.
        String path = "/api/downtimes/" + next.text("id");
        MockHttpServletRequestBuilder cancel = postJson(path + "/cancel", "{\"reason\":\"Ghi nhầm sang máy khác\"}")
                .header("If-Match", etag(next));
        assertThat(ok(cancel, FOREMAN).text("cancelReason")).isEqualTo("Ghi nhầm sang máy khác");
        Reply cancelled = ok(get(path), FOREMAN);
        assertThat(call(ifMatch(put(path), cancelled, inside), FOREMAN).text("code"))
                .isEqualTo("MEP-MNT-DOWNTIME-CANCELLED");
        assertThat(maintenance(JANUARY)).contains("M1 1 5 0 5");

        String same = content("2027-01-06T08:00:00+07:00", "2027-01-06T09:00:00+07:00", "1", "SETUP", null);
        assertThat(Concurrency.runTogether(
                        2, Duration.ofSeconds(60), () -> create(m1, same).status()))
                .extracting(Concurrency.Outcome::value)
                .containsExactlyInAnyOrder(201, 409);
    }

    @Test
    void everyFieldIsChecked() {
        assertInvalid(m1, content("2027-03-02T08:00:00+07:00", null, null, "SETUP", null), "startedAt");
        assertInvalid(
                m1, content("2027-02-01T08:00:00+07:00", "2027-03-02T08:00:00+07:00", "1", "SETUP", null), "endedAt");
        assertInvalid(
                m1, content("2027-01-05T08:00:00+07:00", "2027-01-05T08:00:00+07:00", "0", "SETUP", null), "endedAt");
        assertInvalid(
                m1,
                content("2027-01-05T08:00:00+07:00", "2027-01-05T09:30:00+07:00", "1.5001", "SETUP", null),
                "lostHours");
        assertInvalid(
                m1,
                content("2027-01-05T08:00:00+07:00", "2027-01-05T09:30:00+07:00", null, "SETUP", null),
                "lostHours");
        assertInvalid(m1, content("2027-01-05T08:00:00+07:00", null, "1", "SETUP", null), "lostHours");
        assertInvalid(m1, content("2027-01-05T08:00:00+07:00", null, null, "OTHER", " "), "note");
        assertInvalid(
                UUID.randomUUID(), content("2027-01-05T08:00:00+07:00", null, null, "SETUP", null), "equipmentId");
        assertInvalid(m1, expecting("2027-01-05T08:00:00+07:00"), "expectedEndAt");
        assertThat(created(m2, expecting("2027-01-05T10:00:30.9+07:00")).text("expectedEndAt"))
                .isEqualTo("2027-01-05T03:00:30Z");
        created(m1, content("2027-01-05T08:00:00+07:00", "2027-01-05T09:30:00+07:00", "1.5", "OTHER", "Mất điện"));
        created(truck, content("2027-01-05T08:00:00+07:00", "2027-01-05T10:00:00+07:00", "0", "BREAKDOWN", null));
        assertThat(maintenance(JANUARY)).contains("XE 1 0 0 0");
        assertThat(efficiency(JANUARY)).as("xe tải không thuộc trung tâm nào").hasSize(2);
    }

    @Test
    void aMachineThatIsDownCannotBeRetiredAndMovingItKeepsHistory() {
        Reply down = created(m3, content("2027-02-20T08:00:00+07:00", null, null, "BREAKDOWN", null));
        String[] keeper = {"maintenance.equipment:read", "maintenance.equipment:update"};
        String path = "/api/equipment/" + m3;
        Reply machine = ok(get(path), keeper);
        String retired =
                "{\"content\":{\"name\":\"Máy M3\",\"orgUnitId\":\"" + factory + "\"},\"status\":\"INACTIVE\"}";
        assertThat(call(ifMatch(put(path), machine, retired), keeper).text("code"))
                .isEqualTo("MEP-MNT-EQUIPMENT-IN-USE");
        ok(
                ifMatch(
                        put("/api/downtimes/" + down.text("id")),
                        down,
                        content("2027-02-20T08:00:00+07:00", "2027-02-20T10:00:00+07:00", "2", "BREAKDOWN", null)),
                FOREMAN);
        ok(ifMatch(put(path), machine, retired), keeper);
        assertThat(efficiency(FEBRUARY))
                .as("giờ mất cũ vẫn thuộc trung tâm lúc ghi")
                .containsExactly("TT1 300 0 0 100", "TT2 0 2 0 0");
        assertThat(create(m3, content("2027-02-21T08:00:00+07:00", null, null, "SETUP", null))
                        .text("code"))
                .isEqualTo("MEP-MNT-DOWNTIME-INVALID");
    }

    @Test
    void periodicOrdersAreOnTimeOrLateByTheirDueDate() {
        RawRows.write(tenant, rows -> {
            periodic(rows, "2027-01-10", "2027-01-10"); // đúng hạn
            periodic(rows, "2027-01-12", "2027-01-08"); // làm sớm
            periodic(rows, "2027-01-20", "2027-02-03"); // làm muộn
            periodic(rows, "2027-01-25", null); // quá hạn, còn mở
            periodic(rows, "2027-03-20", null); // chưa tới hạn
        });
        assertThat(orders(JANUARY)).isEqualTo("2 2");
        assertThat(orders("from=2027-03-01&to=2027-03-31")).isEqualTo("0 0");
    }

    @Test
    void writesAreCheckedByPermissionAndTenant() {
        String body = content("2027-01-05T08:00:00+07:00", null, null, "SETUP", null);
        assertThat(call(postJson("/api/downtimes", request(m1, body)), "maintenance.downtime:read")
                        .status())
                .isEqualTo(403);
        assertThat(call(get("/api/downtimes"), "maintenance.order:read").status())
                .isEqualTo(403);
        assertThat(call(get("/api/reports/maintenance?" + JANUARY), "reporting.sales:read")
                        .status())
                .isEqualTo(403);
        Reply mine = created(m1, body);

        UUID other = TenantFixtures.newTenant();
        assertThat(call(other, get("/api/downtimes/" + mine.text("id")), FOREMAN)
                        .status())
                .isEqualTo(404);
        assertThat(AsTenantUser.count("mep_app", other, "select count(*) from mnt.downtime"))
                .isZero();
        assertThat(AsTenantUser.sqlState("mep_app", tenant, "delete from mnt.downtime"))
                .isEqualTo("42501");
    }

    // ---- số liệu mục 10.3

    private void record5() {
        created(m1, content("2027-01-05T08:00:00+07:00", "2027-01-05T14:00:00+07:00", "5", "BREAKDOWN", null));
        created(m1, content("2027-01-12T08:00:00+07:00", "2027-01-12T12:00:00+07:00", "4", "MAINTENANCE", null));
        created(m2, content("2027-01-30T08:00:00+07:00", "2027-02-02T08:00:00+07:00", "18", "BREAKDOWN", null));
        created(m3, content("2027-01-20T13:00:00+07:00", "2027-01-20T17:00:00+07:00", "4", "NO_MATERIAL", null));
        created(m3, content("2027-01-21T08:00:00+07:00", "2027-01-21T10:00:00+07:00", "2", "SETUP", null));
    }

    /** Mỗi trung tâm: giờ đã báo, giờ mất, giờ bảo trì, khả dụng. */
    private List<String> efficiency(String query) {
        List<String> rows = new ArrayList<>();
        for (JsonNode row : ok(get("/api/reports/equipment-efficiency?" + query), MANAGER)
                .body()
                .path("rows")
                .path("items")) {
            rows.add(figures(
                    row.path("code").asString(""),
                    row,
                    "reportedMachineHours",
                    "lostHours",
                    "plannedStopHours",
                    "availabilityPercent"));
        }
        return rows;
    }

    private List<String> maintenance(String query) {
        JsonNode report = ok(get("/api/reports/maintenance?" + query), MANAGER).body();
        String[] fields = {"breakdowns", "lostHours", "maintenanceHours", "averageBreakdownHours"};
        List<String> rows = new ArrayList<>();
        for (JsonNode row : report.path("rows").path("items")) {
            rows.add(figures(row.path("code").asString(""), row.path("amounts"), fields));
        }
        rows.add(figures("total", report.path("total"), fields));
        return rows;
    }

    private String orders(String query) {
        JsonNode total =
                ok(get("/api/reports/maintenance?" + query), MANAGER).body().path("total");
        return total.path("onTimeOrders").asInt() + " "
                + total.path("lateOrders").asInt();
    }

    private static String figures(String name, JsonNode node, String... fields) {
        StringBuilder text = new StringBuilder(name);
        for (String field : fields) {
            JsonNode value = node.path(field);
            text.append(' ')
                    .append(
                            value.isNull()
                                    ? "-"
                                    : new java.math.BigDecimal(value.asString()).signum() == 0
                                            ? "0"
                                            : new java.math.BigDecimal(value.asString())
                                                    .stripTrailingZeros()
                                                    .toPlainString());
        }
        return text.toString();
    }

    // ---- dựng dữ liệu

    private static UUID unit(RawRows rows, String code, String type, @Nullable UUID parent) {
        return rows.insert(
                "md.org_unit", "code", code, "name", code, "unit_type", type, "parent_id", parent, "status", "ACTIVE");
    }

    private static UUID center(RawRows rows, String code, UUID unit) {
        return rows.insert("mfg.work_center", "code", code, "name", code, "org_unit_id", unit, "status", "ACTIVE");
    }

    private static UUID machine(RawRows rows, String code, UUID unit, @Nullable UUID center) {
        return rows.insert(
                "mnt.equipment",
                "code",
                code,
                "name",
                "Máy " + code,
                "org_unit_id",
                unit,
                "work_center_id",
                center,
                "status",
                "ACTIVE");
    }

    private static void hours(RawRows rows, UUID center, UUID unit, String day, String hours) {
        UUID order = rows.insert(
                "mfg.production_order",
                "status",
                "APPROVED",
                "org_unit_id",
                unit,
                "start_date",
                "2027-01-01",
                "due_date",
                "2027-12-31",
                "quantity",
                1);
        UUID operation = rows.insert(
                "mfg.production_order_operation", "production_order_id", order, "op_no", 10, "work_center_id", center);
        UUID report = rows.insert("mfg.operation_report", "status", "POSTED", "doc_date", day, "org_unit_id", unit);
        rows.insert(
                "mfg.operation_report_line",
                "operation_report_id",
                report,
                "production_order_id",
                order,
                "production_order_operation_id",
                operation,
                "good_quantity",
                1,
                "machine_hours",
                hours);
    }

    private void periodic(RawRows rows, String due, @Nullable String done) {
        rows.insert(
                "mnt.maintenance_order",
                "code",
                "PBT-2027-" + due.replace("-", ""),
                "equipment_id",
                m1,
                "kind",
                "PERIODIC",
                "maintenance_plan_id",
                UUID.randomUUID(),
                "due_on",
                due,
                "due_reason",
                "DATE",
                "status",
                done == null ? "OPEN" : "DONE",
                "done_on",
                done,
                "work_done",
                done == null ? null : "Xong",
                "closed_at",
                done,
                "closed_by",
                done == null ? null : UUID.randomUUID());
    }

    private static String content(
            String from, @Nullable String to, @Nullable String lost, String reason, @Nullable String note) {
        return "{\"startedAt\":\"" + from + "\",\"endedAt\":" + quoted(to) + ",\"lostHours\":" + quoted(lost)
                + ",\"reason\":\"" + reason + "\",\"note\":" + quoted(note) + "}";
    }

    /** Còn đang dừng từ 08:00 05/01, có giờ dự kiến chạy lại. */
    private static String expecting(String expectedEnd) {
        return "{\"startedAt\":\"2027-01-05T08:00:00+07:00\",\"expectedEndAt\":\"" + expectedEnd
                + "\",\"reason\":\"BREAKDOWN\"}";
    }

    private static String quoted(@Nullable String value) {
        return value == null ? "null" : "\"" + value + "\"";
    }

    private static String request(UUID equipment, String content) {
        return "{\"equipmentId\":\"" + equipment + "\",\"content\":" + content + "}";
    }

    // ---- gọi API

    private Reply create(UUID equipment, String content) {
        return call(postJson("/api/downtimes", request(equipment, content)), FOREMAN);
    }

    private Reply created(UUID equipment, String content) {
        Reply reply = create(equipment, content);
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(201);
        return reply;
    }

    private void assertInvalid(UUID equipment, String content, String field) {
        Reply reply = create(equipment, content);
        assertThat(reply.text("code")).as(reply.body().toString()).isEqualTo("MEP-MNT-DOWNTIME-INVALID");
        assertThat(reply.body().path("errors")).hasSize(1);
        assertThat(reply.body().path("errors").get(0).path("field").asString(""))
                .isEqualTo(field);
    }

    private static MockHttpServletRequestBuilder ifMatch(
            MockHttpServletRequestBuilder request, Reply seen, String body) {
        return request.header("If-Match", etag(seen))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private static String etag(Reply seen) {
        return Objects.requireNonNull(seen.etag());
    }

    private record Reply(
            int status, JsonNode body, @Nullable String etag) {

        String text(String field) {
            return body.path(field).asString("");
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
