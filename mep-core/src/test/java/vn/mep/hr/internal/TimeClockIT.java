package vn.mep.hr.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Máy chấm công, thẻ, phân ca và lượt quẹt (ADR 0062, thiết kế GĐ 5 lát 3 mục 2–3) qua API, trên tệp mẫu
 * {@code docs/phases/gd5/data/luot-quet-mau.csv}: tuần 04–10/01/2027, 64 lượt.
 */
@MepWorkerIntegrationTest
class TimeClockIT {

    private static final String[] ADMIN = {"hr.time-clock:read", "hr.time-clock:create", "hr.time-clock:update"};
    private static final String[] STAFF = {
        "hr.employee:read",
        "hr.employee:create",
        "hr.setting:read",
        "hr.setting:update",
        "hr.timesheet:read",
        "hr.timesheet:create",
        "hr.time-clock:read",
        "hr.time-card:read",
        "hr.time-card:create",
        "hr.time-card:update",
        "hr.shift-assignment:read",
        "hr.shift-assignment:create",
        "hr.shift-assignment:update",
        "hr.time-punch:read",
        "hr.time-punch:create",
        "hr.time-punch:cancel",
        "platform.import-batch:read",
        "platform.import-batch:create",
        "platform.import-batch:post"
    };
    private static final String[] HEAD = {"hr.timesheet:read", "hr.timesheet:approve"};
    private static final String PUNCH_HEADER = "clock_code,card_no,punch_date,punch_time\n";
    private static final String REASON = "\"reason\":\"Quên quẹt thẻ, tổ trưởng xác nhận\"";

    private final UUID admin = UUID.randomUUID();
    private final UUID staff = UUID.randomUUID();
    private final UUID head = UUID.randomUUID();

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    MutableClock clock;

    @BeforeEach
    void afterTheSampleWeek() {
        clock.setInstant(Instant.parse("2027-02-01T01:00:00Z"));
    }

    /** Doanh nghiệp có máy MCC1, ca HC mặc định, C3 ban đêm, và nhân viên NV-1…NV-5 giữ thẻ 0001…0005. */
    private record Company(UUID tenant, UUID unit, List<UUID> employees) {}

    @Test
    void theSampleFileLoadedTwiceKeepsSixtyFourPunches() throws IOException {
        Company c = company();
        String file = Files.readString(Path.of("../docs/phases/gd5/data/luot-quet-mau.csv"));
        load(c, "TIME_PUNCH", file);
        assertThat(punchCount(c)).isEqualTo(64);
        load(c, "TIME_PUNCH", file + "MCC1,0001,2027-01-11,07:58\n");
        assertThat(punchCount(c)).as("nạp chồng ngày chỉ thêm lượt mới").isEqualTo(65);

        JsonNode unmatched = punches(c, "unmatched", "true").body().path("items");
        assertThat(unmatched).hasSize(1);
        assertThat(unmatched.get(0).path("cardNo").asString("")).isEqualTo("0099");
        assertThat(unmatched.get(0).path("source").asString("")).isEqualTo("FILE");

        Reply first = punches(c, "employeeId", c.employees().getFirst().toString(), "size", "5");
        assertThat(first.body().path("items")).hasSize(5);
        assertThat(first.body().path("items").get(0).path("employeeId").asString(""))
                .isEqualTo(c.employees().getFirst().toString());
        Reply rest = punches(
                c,
                "employeeId",
                c.employees().getFirst().toString(),
                "size",
                "200",
                "cursor",
                first.text("nextCursor"));
        assertThat(rest.body().path("items"))
                .as("tệp có 15 lượt của 0001, cộng lượt nạp thêm")
                .hasSize(11);

        assertThat(call(
                                c,
                                staff,
                                get("/api/time-punches")
                                        .param("from", "2027-01-01")
                                        .param("to", "2027-03-05"),
                                STAFF)
                        .status())
                .isEqualTo(400);
        assertThat(AsTenantUser.count("mep_app", TenantFixtures.newTenant(), "select count(*) from hr.time_punch"))
                .isZero();
    }

    @Test
    void badPunchRowsAreReportedAndABigFileIsAccepted() {
        Company c = company();
        Reply bad = upload(
                c,
                "TIME_PUNCH",
                PUNCH_HEADER + "MCC9,0001,2027-01-04,07:55\n" + "MCC1,thẻ,2027-01-04,07:55\n"
                        + "MCC1,0001,2027-01-04,25:00\n" + "MCC1,0001,2027-02-02,07:55\n"
                        + "MCC1,0001,2025-01-04,07:55\n" + "MCC1,0001,2027-01-04,7:55:30\n");
        assertThat(bad.body().path("errorRows").asInt())
                .as(bad.body().toString())
                .isEqualTo(5);

        String many = IntStream.range(0, 2_500)
                .mapToObj(i -> "MCC1,B" + i + ",2027-01-04,07:55\n")
                .collect(Collectors.joining());
        load(c, "TIME_PUNCH", PUNCH_HEADER + many);
        assertThat(punchCount(c)).as("nhiều hơn mức chung 2.000 dòng").isEqualTo(2_500);

        Reply clockNow = call(c, admin, get("/api/time-clocks"), ADMIN);
        String id = clockNow.body().get(0).path("id").asString("");
        Reply one = call(c, admin, get("/api/time-clocks/" + id), ADMIN);
        String off = "{\"name\":\"Cổng 1\",\"status\":\"INACTIVE\"}";
        assertThat(call(c, admin, ifMatch(put("/api/time-clocks/" + id), one, off), ADMIN)
                        .text("status"))
                .isEqualTo("INACTIVE");
        assertThat(call(c, admin, ifMatch(put("/api/time-clocks/" + id), one, off), ADMIN)
                        .text("code"))
                .isEqualTo("MEP-API-CONFLICT");
        assertThat(upload(c, "TIME_PUNCH", PUNCH_HEADER + "MCC1,0001,2027-01-04,07:55\n")
                        .body()
                        .path("errorRows")
                        .asInt())
                .as("máy ngừng dùng")
                .isEqualTo(1);
        assertThat(call(c, admin, postJson("/api/time-clocks", "{\"code\":\"mcc1\",\"name\":\"Khác\"}"), ADMIN)
                        .text("code"))
                .isEqualTo("MEP-HR-TIME-CLOCK-CODE-TAKEN");
        assertThat(call(c, staff, postJson("/api/time-clocks", "{\"code\":\"MCC2\",\"name\":\"Khác\"}"), STAFF)
                        .status())
                .isEqualTo(403);
    }

    @Test
    void oneCardBelongsToOnePersonOnAnyDay() {
        Company c = company();
        Reply cards = call(
                c,
                staff,
                get("/api/time-cards")
                        .param("employeeId", c.employees().getFirst().toString()),
                STAFF);
        String id = cards.body().path("items").get(0).path("id").asString("");
        String second = card("0001", c.employees().get(1), "2027-01-06", null);
        assertThat(call(c, staff, postJson("/api/time-cards", second), STAFF).error())
                .startsWith("MEP-HR-TIME-CLOCK-INVALID")
                .contains("cardNo");
        Reply first = call(c, staff, get("/api/time-cards/" + id), STAFF);
        assertThat(call(
                                c,
                                staff,
                                ifMatch(
                                        put("/api/time-cards/" + id),
                                        first,
                                        "{\"validFrom\":\"2027-01-01\",\"validTo\":\"2027-01-05\"}"),
                                STAFF)
                        .status())
                .isEqualTo(200);
        assertThat(call(c, staff, postJson("/api/time-cards", second), STAFF).status())
                .as("người trước đã trả thẻ")
                .isEqualTo(201);
        load(c, "TIME_PUNCH", PUNCH_HEADER + "MCC1,0001,2027-01-05,07:55\nMCC1,0001,2027-01-06,07:55\n");
        assertThat(punches(c, "employeeId", c.employees().getFirst().toString())
                        .body()
                        .path("items"))
                .hasSize(1);

        Reply overlapping = upload(
                c,
                "TIME_CARD",
                "card_no,employee_code,valid_from,valid_to\n" + "a-7,NV-1,2027-01-01,2027-01-31\n"
                        + "A-7,NV-2,2027-01-31,\n" + "0002,NV-3,2027-01-04,\n" + "A-8,NV-3,2027-01-04,2027-01-01\n");
        assertThat(overlapping.body().path("errorRows").asInt())
                .as(overlapping.body().toString())
                .isEqualTo(3);
        load(
                c,
                "TIME_CARD",
                "card_no,employee_code,valid_from,valid_to\na-7,NV-1,2027-01-01,2027-01-30\nA-7,NV-2,2027-01-31,\n");
        Reply again = call(c, staff, get("/api/time-cards/" + id), STAFF);
        assertThat(call(
                                c,
                                staff,
                                delete("/api/time-cards/" + id)
                                        .header("If-Match", Objects.requireNonNull(again.etag())),
                                STAFF)
                        .status())
                .isEqualTo(204);
    }

    @Test
    void onePersonHasOneShiftPerDay() {
        Company c = company();
        String header = "employee_code,shift_code,from_date,to_date\n";
        Reply bad = upload(
                c,
                "SHIFT_ASSIGNMENT",
                header
                        + "NV-3,C3,2027-01-04,2027-01-10\nNV-3,HC,2027-01-10,\nNV-9,C3,2027-01-04,\nNV-1,XX,2027-01-04,\n");
        assertThat(bad.body().path("errorRows").asInt())
                .as(bad.body().toString())
                .isEqualTo(3);
        load(c, "SHIFT_ASSIGNMENT", header + "NV-3,C3,2027-01-04,2027-01-10\n");
        String shifts = call(c, staff, get("/api/shifts"), STAFF).body().toString();
        assertThat(shifts).contains("\"breakStart\":\"12:00");

        Reply row = call(
                c,
                staff,
                get("/api/shift-assignments")
                        .param("employeeId", c.employees().get(2).toString()),
                STAFF);
        JsonNode saved = row.body().path("items").get(0);
        String shiftId = saved.path("shiftId").asString("");
        String more = "{\"employeeId\":\"" + c.employees().get(2) + "\",\"shiftId\":\"" + shiftId
                + "\",\"fromDate\":\"2027-01-10\"}";
        assertThat(call(c, staff, postJson("/api/shift-assignments", more), STAFF)
                        .error())
                .startsWith("MEP-HR-TIME-CLOCK-INVALID")
                .contains("fromDate");
        String path = "/api/shift-assignments/" + saved.path("id").asString("");
        Reply current = call(c, staff, get(path), STAFF);
        assertThat(call(
                                c,
                                staff,
                                ifMatch(
                                        put(path),
                                        current,
                                        "{\"shiftId\":\"" + shiftId
                                                + "\",\"fromDate\":\"2027-01-04\",\"toDate\":\"2027-01-09\"}"),
                                STAFF)
                        .status())
                .isEqualTo(200);
        assertThat(call(c, staff, postJson("/api/shift-assignments", more), STAFF)
                        .status())
                .isEqualTo(201);
    }

    @Test
    void theBreakMustLieInsideTheShift() {
        Company c = company();
        assertThat(shift(c.tenant(), "S1", "08:00", "17:00", 60, "16:30", false).error())
                .startsWith("MEP-HR-SETTING-INVALID")
                .contains("breakStart");
        assertThat(shift(c.tenant(), "S2", "08:00", "17:00", 0, "12:00", false).error())
                .contains("breakStart");
        assertThat(shift(c.tenant(), "S3", "20:00", "05:00", 60, "00:30", false).status())
                .as("nghỉ sau nửa đêm của ca đêm")
                .isEqualTo(201);
    }

    @Test
    void punchesAreAddedAndVoidedOnlyWhileTheDayIsOpen() {
        Company c = company();
        load(c, "SHIFT_ASSIGNMENT", "employee_code,shift_code,from_date,to_date\nNV-3,C3,2027-01-04,\n");
        UUID night = c.employees().get(2);
        assertThat(call(c, staff, postJson("/api/time-punches", punch(night, "2027-02-01T08:11:00+07:00")), STAFF)
                        .error())
                .startsWith("MEP-HR-TIME-CLOCK-INVALID")
                .contains("punchedAt");
        assertThat(call(c, staff, postJson("/api/time-punches", punch(night, "2026-12-31T22:00:00+07:00")), STAFF)
                        .error())
                .as("thẻ chỉ có hiệu lực từ 01/01")
                .contains("employeeId");
        Reply added = call(c, staff, postJson("/api/time-punches", punch(night, "2027-01-06T06:00:00+07:00")), STAFF);
        assertThat(added.status()).as(added.body().toString()).isEqualTo(201);
        assertThat(added.text("source")).isEqualTo("MANUAL");
        assertThat(added.text("createdBy")).isEqualTo(staff.toString());

        String voidPath = "/api/time-punches/" + added.text("id") + "/void";
        Reply voided = call(c, staff, postJson(voidPath, "{" + REASON + "}"), STAFF);
        assertThat(voided.text("voidedBy")).isEqualTo(staff.toString());
        assertThat(call(c, staff, postJson(voidPath, "{" + REASON + "}"), STAFF).status())
                .as("chỉ loại một lần")
                .isEqualTo(409);

        load(c, "TIME_PUNCH", PUNCH_HEADER + "MCC1,0003,2027-01-06,05:58\nMCC1,0003,2027-01-07,05:59\n");
        approveNightOfTheFifth(c, night);
        assertThat(call(c, staff, postJson("/api/time-punches", punch(night, "2027-01-06T06:01:00+07:00")), STAFF)
                        .text("code"))
                .as("sáng 06/01 thuộc ngày công 05/01 của ca đêm")
                .isEqualTo("MEP-HR-TIME-PUNCH-CLOSED");
        JsonNode mine = punches(c, "employeeId", night.toString()).body().path("items");
        assertThat(mine).hasSize(3);
        assertThat(voidOf(c, mine, "2027-01-05T22:58:00Z").text("code")).isEqualTo("MEP-HR-TIME-PUNCH-CLOSED");
        assertThat(voidOf(c, mine, "2027-01-06T22:59:00Z").status())
                .as("ngày công 06/01 chưa duyệt")
                .isEqualTo(200);

        load(c, "TIME_PUNCH", PUNCH_HEADER + "MCC1,0003,2027-01-06,06:02\n");
        assertThat(punches(c, "employeeId", night.toString()).body().path("items"))
                .as("lượt của máy vẫn nhận khi bảng công đã duyệt")
                .hasSize(4);
    }

    @Test
    void theDatabaseKeepsPunchesAsTheyWere() {
        Company c = company();
        load(c, "TIME_PUNCH", PUNCH_HEADER + "MCC1,0001,2027-01-05,07:55\n");
        assertThat(AsTenantUser.sqlState("mep_app", c.tenant(), "update hr.time_punch set punched_at = now()"))
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState("mep_app", c.tenant(), "delete from hr.time_punch"))
                .isEqualTo("42501");
        for (String table : List.of("hr.time_punch", "hr.time_card")) {
            assertThat(AsTenantUser.sqlState("mep_readonly", c.tenant(), "select * from " + table))
                    .as("role báo cáo không đọc " + table)
                    .isEqualTo("42501");
        }
    }

    // ---------------------------------------------------------------- công cụ

    private Company company() {
        UUID tenant = TenantFixtures.newTenant();
        UUID unit = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        assertThat(shift(tenant, "HC", "08:00", "17:00", 60, "12:00", true).status())
                .isEqualTo(201);
        assertThat(shift(tenant, "C3", "22:00", "06:00", 0, null, false).status())
                .isEqualTo(201);
        Reply added =
                call(tenant, admin, postJson("/api/time-clocks", "{\"code\":\"MCC1\",\"name\":\"Cổng 1\"}"), ADMIN);
        assertThat(added.status()).as(added.body().toString()).isEqualTo(201);
        List<UUID> employees = IntStream.rangeClosed(1, 5)
                .mapToObj(i -> {
                    Reply employee = call(
                            tenant,
                            staff,
                            postJson(
                                    "/api/employees",
                                    "{\"code\":\"NV-" + i + "\",\"fullName\":\"Nhân viên " + i + "\",\"orgUnitId\":\""
                                            + unit + "\"}"),
                            STAFF);
                    UUID id = UUID.fromString(employee.text("id"));
                    Reply card = call(
                            tenant, staff, postJson("/api/time-cards", card("000" + i, id, "2027-01-01", null)), STAFF);
                    assertThat(card.status()).as(card.body().toString()).isEqualTo(201);
                    return id;
                })
                .toList();
        return new Company(tenant, unit, employees);
    }

    private Reply shift(
            UUID tenant,
            String code,
            String start,
            String end,
            int breakMinutes,
            @Nullable String breakStart,
            boolean isDefault) {
        return call(
                tenant,
                staff,
                postJson(
                        "/api/shifts",
                        "{\"code\":\"" + code + "\",\"content\":{\"name\":\"Ca\",\"startTime\":\"" + start
                                + "\",\"endTime\":\"" + end + "\",\"breakMinutes\":" + breakMinutes + ",\"breakStart\":"
                                + quoted(breakStart) + ",\"standardHours\":8,\"defaultShift\":" + isDefault + "}}"),
                STAFF);
    }

    private static String card(String cardNo, UUID employee, String from, @Nullable String to) {
        return "{\"cardNo\":\"" + cardNo + "\",\"employeeId\":\"" + employee + "\",\"validFrom\":\"" + from
                + "\",\"validTo\":" + quoted(to) + "}";
    }

    private static String punch(UUID employee, String at) {
        return "{\"employeeId\":\"" + employee + "\",\"punchedAt\":\"" + at + "\"," + REASON + "}";
    }

    private static String quoted(@Nullable String value) {
        return value == null ? "null" : "\"" + value + "\"";
    }

    private void approveNightOfTheFifth(Company c, UUID employee) {
        Reply sheet = call(
                c,
                staff,
                postJson(
                        "/api/timesheets",
                        "{\"orgUnitId\":\"" + c.unit() + "\",\"workMonth\":\"2027-01-01\",\"docDate\":\"2027-01-31\","
                                + "\"lines\":[{\"employeeId\":\"" + employee
                                + "\",\"workDate\":\"2027-01-05\",\"workHours\":8,\"overtimeDayHours\":0}]}"),
                STAFF);
        assertThat(sheet.status()).as(sheet.body().toString()).isEqualTo(201);
        String id = sheet.body().path("header").path("id").asString("");
        String path = "/api/timesheets/" + (id.isEmpty() ? sheet.text("id") : id);
        Reply waiting = call(c, staff, act(path + "/submit", sheet), STAFF);
        assertThat(waiting.status()).as(waiting.body().toString()).isEqualTo(200);
        assertThat(call(c, head, act(path + "/approve", waiting), HEAD).text("status"))
                .isEqualTo("POSTED");
    }

    private Reply voidOf(Company c, JsonNode punches, String at) {
        for (JsonNode punch : punches) {
            if (punch.path("punchedAt").asString("").equals(at)) {
                String path = "/api/time-punches/" + punch.path("id").asString("") + "/void";
                return call(c, staff, postJson(path, "{" + REASON + "}"), STAFF);
            }
        }
        throw new AssertionError("Không có lượt " + at + ": " + punches);
    }

    private Reply punches(Company c, String... params) {
        MockHttpServletRequestBuilder request =
                get("/api/time-punches").param("from", "2027-01-01").param("to", "2027-01-31");
        for (int i = 0; i < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        return call(c, staff, request, STAFF);
    }

    private static long punchCount(Company c) {
        return AsTenantUser.count("mep_app", c.tenant(), "select count(*) from hr.time_punch");
    }

    private void load(Company c, String kind, String csv) {
        Reply batch = upload(c, kind, csv);
        assertThat(batch.body().path("errorRows").asInt(-1))
                .as(batch.body().toString())
                .isZero();
        Reply committed = call(c, staff, act("/api/import-batches/" + batch.text("id") + "/commit", batch), STAFF);
        assertThat(committed.text("status")).as(committed.body().toString()).isEqualTo("COMMITTED");
    }

    private Reply upload(Company c, String kind, String csv) {
        return call(
                c,
                staff,
                post("/api/import-batches")
                        .param("kind", kind)
                        .param("fileName", "tep.csv")
                        .contentType(MediaType.parseMediaType("text/csv"))
                        .content(csv.getBytes(StandardCharsets.UTF_8)),
                STAFF);
    }

    private static MockHttpServletRequestBuilder act(String path, Reply seen) {
        return postJson(path, "{}").header("If-Match", Objects.requireNonNull(seen.etag(), seen.body()::toString));
    }

    private static MockHttpServletRequestBuilder ifMatch(
            MockHttpServletRequestBuilder request, Reply seen, String body) {
        return request.header("If-Match", Objects.requireNonNull(seen.etag()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private record Reply(
            int status, JsonNode body, @Nullable String etag) {

        String text(String field) {
            return body.path(field).asString("");
        }

        String error() {
            return text("code") + " " + body.path("errors");
        }
    }

    private Reply call(Company c, UUID user, MockHttpServletRequestBuilder request, String... permissions) {
        return call(c.tenant(), user, request, permissions);
    }

    private Reply call(UUID tenant, UUID user, MockHttpServletRequestBuilder request, String... permissions) {
        try {
            MockHttpServletResponse response = mvc.perform(
                            request.with(authentication(TestPrincipals.user(tenant, user, permissions))))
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
