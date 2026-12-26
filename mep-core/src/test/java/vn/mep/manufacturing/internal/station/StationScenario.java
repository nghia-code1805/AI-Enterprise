package vn.mep.manufacturing.internal.station;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.RawRows;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/** Dữ liệu và cách gọi chung cho test của trạm: hai trung tâm, một máy, hai công nhân có thẻ, ba lệnh. */
abstract class StationScenario {

    static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    static final String[] ADMIN = {
        "manufacturing.station:read", "manufacturing.station:create", "manufacturing.station:update"
    };
    static final String[] STATION = {"manufacturing.station-work:read", "manufacturing.station-work:create"};
    static final String PINS = "hr.employee-pin:update";
    static final String FAILED = "MEP-MFG-STATION-SIGN-IN-FAILED";
    static final String ENDED = "MEP-MFG-STATION-SESSION-ENDED";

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

    UUID tenant;
    UUID workshop;
    UUID tt1;
    UUID tt2;
    UUID account1;
    UUID account2;
    UUID worker1;
    UUID worker2;
    UUID m1;
    UUID l1first;
    UUID l1second;
    UUID l2first;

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

    // --- Dựng dữ liệu ---

    static UUID shift(RawRows rows, String code, String start, String end, String pause, int minutes) {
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

    UUID center(RawRows rows, String code) {
        return rows.insert("mfg.work_center", "code", code, "name", code, "org_unit_id", workshop, "status", "ACTIVE");
    }

    static void capacity(RawRows rows, UUID center, UUID... shifts) {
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

    static UUID account(RawRows rows) {
        return rows.insert("plt.app_user", "display_name", "Trạm", "status", "ACTIVE");
    }

    UUID worker(RawRows rows, String code, String card) {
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

    UUID order(RawRows rows, String no, String due, Object... more) {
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

    static UUID operation(RawRows rows, UUID order, int no, UUID center) {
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

    UUID inserted(java.util.function.Function<RawRows, UUID> insert) {
        List<UUID> ids = new ArrayList<>();
        RawRows.write(tenant, rows -> ids.add(insert.apply(rows)));
        return ids.getFirst();
    }

    Reply declare(String code, UUID center, UUID account) {
        Reply reply = admin(postJson("/api/stations", station(code, center, account)));
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(201);
        return reply;
    }

    /** Cấp PIN, đổi ở trạm và trả PIN mới. */
    String ready(UUID account, UUID employee, String card) {
        String issued = issue(employee);
        UUID session = UUID.randomUUID();
        assertThat(signIn(account, session, card, issued).status()).isEqualTo(200);
        assertThat(changePin(account, session, issued, own(issued)).status()).isEqualTo(204);
        return own(issued);
    }

    /** PIN công nhân tự chọn: khác PIN được cấp và không dễ đoán. */
    static String own(String issued) {
        return "482913".equals(issued) ? "739164" : "482913";
    }

    // --- Gọi API ---

    static String station(String code, UUID center, UUID account) {
        return "{\"code\":\"" + code + "\",\"name\":\"Trạm\",\"workCenterId\":\"" + center + "\",\"userId\":\""
                + account + "\"}";
    }

    static String update(String name, UUID center, UUID account, String status) {
        return "{\"name\":\"" + name + "\",\"workCenterId\":\"" + center + "\",\"userId\":\"" + account
                + "\",\"status\":\"" + status + "\"}";
    }

    static String quantities(String good, String rejected) {
        return "{\"goodQuantity\":\"" + good + "\",\"rejectedQuantity\":\"" + rejected + "\"}";
    }

    static String signInBody(String card, String pin) {
        return "{\"cardNo\":\"" + card + "\",\"pin\":\"" + pin + "\"}";
    }

    String issue(UUID employee) {
        Reply reply = pins(put("/api/employees/" + employee + "/pin"));
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(200);
        return reply.text("pin");
    }

    Reply signIn(UUID account, UUID session, String card, String pin) {
        return station(account, body(put("/api/station/sessions/" + session), signInBody(card, pin)));
    }

    Reply changePin(UUID account, UUID session, String current, String pin) {
        return station(
                account,
                body(
                        put("/api/station/sessions/" + session + "/pin"),
                        "{\"currentPin\":\"" + current + "\",\"newPin\":\"" + pin + "\"}"));
    }

    Reply own(UUID account, UUID session) {
        return station(account, get("/api/station/sessions/" + session + "/entries"));
    }

    Reply start(UUID account, UUID session, UUID operation, @Nullable UUID machine) {
        String equipment = machine == null ? "" : ",\"equipmentId\":\"" + machine + "\"";
        return station(
                account,
                postJson(
                        "/api/station/sessions/" + session + "/entries",
                        "{\"operationId\":\"" + operation + "\"" + equipment + "}"));
    }

    Reply finish(UUID account, UUID session, String entry, String good, String rejected) {
        return station(
                account,
                postJson(
                        "/api/station/sessions/" + session + "/entries/" + entry + "/finish",
                        quantities(good, rejected)));
    }

    /** Mỗi dòng: lệnh-công đoạn, số còn phải làm, người đang làm. */
    List<String> queue(UUID account) {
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

    static MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    Reply admin(MockHttpServletRequestBuilder request) {
        return call(request, TestPrincipals.newUser(tenant, ADMIN));
    }

    Reply pins(MockHttpServletRequestBuilder request) {
        return call(request, TestPrincipals.newUser(tenant, PINS));
    }

    Reply station(UUID account, MockHttpServletRequestBuilder request) {
        return call(request, TestPrincipals.user(tenant, account, STATION));
    }

    record Reply(int status, JsonNode body, @Nullable String etag) {

        String text(String field) {
            return body.path(field).asString("");
        }
    }

    Reply call(MockHttpServletRequestBuilder request, org.springframework.security.core.Authentication user) {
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

    void at(String local) {
        clock.setInstant(LocalDateTime.parse(local).atZone(VIETNAM).toInstant());
    }

    long failures(UUID employee) {
        return count("select failed_attempts from hr.employee_pin where employee_id = '" + employee + "'");
    }

    long count(String sql) {
        return AsTenantUser.call(
                tenant,
                () -> tx.execute(status -> jdbc.sql(sql).query(Long.class).single()));
    }

    void update(String sql) {
        AsTenantUser.run(
                tenant,
                () -> tx.executeWithoutResult(
                        status -> assertThat(jdbc.sql(sql).update()).isEqualTo(1)));
    }

    static String sha256(String text) throws Exception {
        return HexFormat.of()
                .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }
}
