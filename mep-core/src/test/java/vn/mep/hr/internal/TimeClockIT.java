package vn.mep.hr.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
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
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.security.ServiceClient;
import vn.mep.platform.internal.task.TenantTaskRunner;
import vn.mep.platform.kernel.ScheduledTenantTask;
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
        "hr.leave:create",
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
    private static final String[] HEAD = {"hr.timesheet:read", "hr.timesheet:approve", "hr.leave:approve"};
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

    @Autowired
    TenantTaskRunner tasks;

    @Autowired
    List<ScheduledTenantTask> scheduled;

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

    /** Số ở docs/phases/gd5/data/README.md mục 9, tính bằng chương trình riêng. */
    @Test
    void theSampleWeekMatchesTheIndependentCalculation() throws IOException {
        Company c = sampleWeek();
        Reply sheet = timesheet(c);
        Reply filled = call(c, staff, act(path(sheet) + "/prefill", sheet), STAFF);
        assertThat(checks(c, sheet))
                .as("điền sẵn 8 giờ mỗi ngày khác với lượt quẹt")
                .contains("PUNCH_MISMATCH");

        JsonNode review =
                call(c, staff, get(path(sheet) + "/punch-review"), STAFF).body();
        assertThat(review.path("incompleteShifts")).isEmpty();
        assertThat(inWeek(review))
                .containsExactly(
                        "1 01-05 8/0/0/0 08:04-17:01",
                        "2 01-05 7.5/0/0/0 08:20-17:00 LATE 20",
                        "2 01-06 4/0/0/0 07:56-12:00 EARLY_LEAVE 300",
                        "2 01-07 8/0/2.5/0 07:58-19:40 OVERSTAY 150",
                        "3 01-05 7.75/7.75/0/0 22:10-06:00 LATE 10",
                        "3 01-08 8/8/1.5/0 21:57-07:30 OVERSTAY 90",
                        "4 01-06 0/0/0/0 07:58-08:00 MISSING_PUNCH",
                        "4 01-07 0/0/0/0 NO_PUNCH",
                        "4 01-08 4/0/0/0 12:58-17:01",
                        "4 01-10 0/0/4/0 08:00-12:00 WORKED_ON_DAY_OFF 240",
                        "5 01-04 8/0/0/1.5 13:55-23:30 OVERSTAY 90");

        Reply applied = apply(c, sheet, filled, "[]");
        assertThat(applied.status()).as(applied.body().toString()).isEqualTo(200);
        assertThat(totals(c, sheet))
                .as("giờ thường, giờ đêm, làm thêm ngày, làm thêm đêm; ngày không có lượt không còn 8 giờ")
                .containsExactly("48/0/0/0", "43.5/0/0/0", "47.75/47.75/0/0", "28/0/0/0", "48/24/0/0");
        assertThat(checks(c, sheet)).doesNotContain("PUNCH_MISMATCH").doesNotContain("OVERTIME_NOT_PUNCHED");
        assertThat(call(c, head, get(path(sheet) + "/punch-review"), HEAD).status())
                .as("giờ vào, giờ ra cần quyền xem lượt quẹt")
                .isEqualTo(403);
    }

    @Test
    void overtimeIsConfirmedDayByDayAndSurvivesFillingAgain() throws IOException {
        Company c = sampleWeek();
        Reply sheet = timesheet(c);
        UUID second = c.employees().get(1);
        assertThat(apply(c, sheet, sheet, "[" + overtime(second, "2027-01-07", "3") + "]")
                        .error())
                .startsWith("MEP-HR-TIMESHEET-INVALID")
                .contains("overtime[0].dayHours");
        assertThat(apply(c, sheet, sheet, "[" + overtime(UUID.randomUUID(), "2027-01-07", "1") + "]")
                        .error())
                .contains("overtime[0].workDate");
        Reply once = apply(
                c,
                sheet,
                sheet,
                "[" + overtime(second, "2027-01-07", "2.5") + ","
                        + overtime(c.employees().get(3), "2027-01-10", "4") + "]");
        assertThat(once.status()).as(once.body().toString()).isEqualTo(200);
        assertThat(totals(c, sheet))
                .containsExactly("48/0/0/0", "43.5/0/2.5/0", "47.75/47.75/0/0", "28/0/4/0", "48/24/0/0");

        load(
                c,
                "TIMESHEET",
                "org_unit_code,employee_code,work_date,shift_code,work_hours,overtime_day_hours,leave_type,leave_days\n"
                        + unitCode(c) + ",NV-1,2027-01-06,HC,8,2,,\n");
        assertThat(checks(c, sheet))
                .as("giờ làm thêm gõ tay mà không có lượt quẹt")
                .contains("OVERTIME_NOT_PUNCHED", "\"2.0000\"");
        Reply current = call(c, staff, get(path(sheet)), STAFF);
        Reply twice = apply(c, sheet, current, "[]");
        assertThat(twice.status()).as(twice.body().toString()).isEqualTo(200);
        assertThat(totals(c, sheet))
                .as("điền lại không mất giờ làm thêm đã có")
                .containsExactly("48/0/2/0", "43.5/0/2.5/0", "47.75/47.75/0/0", "28/0/4/0", "48/24/0/0");
    }

    @Test
    void whoeverEditsPunchesDoesNotApproveTheTimesheet() throws IOException {
        Company c = sampleWeek();
        Reply sheet = timesheet(c);
        UUID fourth = c.employees().get(3);
        String[] both =
                Stream.of(STAFF, HEAD).flatMap(Arrays::stream).distinct().toArray(String[]::new);
        UUID editor = UUID.randomUUID();
        for (String at : List.of("2027-01-06T17:00:00", "2027-01-07T08:00:00", "2027-01-07T17:00:00")) {
            assertThat(call(c, editor, postJson("/api/time-punches", punch(fourth, at + "+07:00")), both)
                            .status())
                    .isEqualTo(201);
        }
        Reply applied = apply(c, sheet, sheet, null);
        assertThat(totals(c, sheet).get(3)).as("bổ sung ba lượt cho thẻ 0004").isEqualTo("44/0/0/0");
        JsonNode review =
                call(c, staff, get(path(sheet) + "/punch-review"), STAFF).body();
        assertThat(review.toString()).contains("\"manualPunches\":2");

        Reply waiting = call(c, staff, act(path(sheet) + "/submit", applied), STAFF);
        assertThat(waiting.status()).as(waiting.body().toString()).isEqualTo(200);
        assertThat(call(c, editor, act(path(sheet) + "/approve", waiting), both).text("code"))
                .isEqualTo("MEP-PLT-SEPARATION-VIOLATION");
        assertThat(call(c, head, act(path(sheet) + "/approve", waiting), HEAD).text("status"))
                .isEqualTo("POSTED");
        assertThat(checks(c, sheet)).as("bảng công đã duyệt vẫn so được").doesNotContain("PUNCH_MISMATCH");
        load(c, "TIME_PUNCH", PUNCH_HEADER + "MCC1,0004,2027-01-06,07:00\nMCC1,0002,2027-01-06,17:05\n");
        assertThat(checks(c, sheet)).as("tệp tới muộn làm lệch, người xem thấy").contains("PUNCH_MISMATCH");
    }

    @Test
    void theLastNightShiftOfTheMonthEndsInTheNextMonth() {
        Company c = company();
        clock.setInstant(Instant.parse("2027-02-03T01:00:00Z"));
        load(c, "SHIFT_ASSIGNMENT", "employee_code,shift_code,from_date,to_date\nNV-3,C3,2027-01-04,\n");
        load(c, "TIME_PUNCH", PUNCH_HEADER + "MCC1,0003,2027-01-31,21:58\nMCC1,0003,2027-02-01,06:01\n");
        call(
                c,
                staff,
                ifMatch(
                        put("/api/payroll-settings"),
                        call(c, staff, get("/api/payroll-settings"), STAFF),
                        "{\"restDays\":[],\"hoursPerDay\":8,\"standardDaysMode\":\"CALENDAR\",\"reducedAccidentRate\":false,"
                                + "\"extendedOvertime\":false}"),
                STAFF);
        Reply sheet = timesheet(c);
        apply(c, sheet, sheet, "[]");
        assertThat(totals(c, sheet)).containsExactly("0/0/0/0", "0/0/0/0", "8/8/0/0", "0/0/0/0", "0/0/0/0");
    }

    @Test
    void aShiftWithoutBreakStartMustBeCompletedFirst() {
        Company c = company();
        assertThat(shift(c.tenant(), "CU", "07:00", "16:00", 60, null, false).status())
                .isEqualTo(201);
        load(c, "SHIFT_ASSIGNMENT", "employee_code,shift_code,from_date,to_date\nNV-1,CU,2027-01-04,\n");
        load(c, "TIME_PUNCH", PUNCH_HEADER + "MCC1,0001,2027-01-05,06:58\nMCC1,0001,2027-01-05,16:01\n");
        Reply sheet = timesheet(c);
        assertThat(call(c, staff, get(path(sheet) + "/punch-review"), STAFF)
                        .body()
                        .path("incompleteShifts")
                        .toString())
                .isEqualTo("[\"CU\"]");
        assertThat(apply(c, sheet, sheet, "[]").error())
                .startsWith("MEP-HR-TIMESHEET-INVALID")
                .contains("ca CU");
    }

    @Test
    void theFourNumbersAreChecked() {
        Company c = company();
        Reply current = call(c, staff, get("/api/punch-settings"), STAFF);
        assertThat(current.body().toString())
                .contains("\"graceMinutes\":0", "\"roundingMinutes\":1", "\"overtimeMinMinutes\":30");
        assertThat(punchSetting(c, current, 5, 7).error())
                .startsWith("MEP-HR-SETTING-INVALID")
                .contains("roundingMinutes");
        assertThat(punchSetting(c, current, 90, 15).status()).isEqualTo(400);
        assertThat(punchSetting(c, current, 5, 15).status()).isEqualTo(200);
        assertThat(punchSetting(c, current, 5, 30).text("code")).isEqualTo("MEP-API-CONFLICT");
        assertThat(call(c, head, get("/api/punch-settings"), HEAD).status()).isEqualTo(403);
    }

    @Test
    void aDeviceWritesOnlyIntoItsOwnCompany() {
        Company a = company();
        Company b = company();
        String keyA = issueKey(a);
        String keyB = issueKey(b);
        assertThat(keyA).matches("[A-Za-z0-9_-]{43}").isNotEqualTo(keyB);

        String batch = punch("0001", "2027-02-01T01:09:00Z") + "," + punch("0001", "2027-02-01T01:09:00.900Z") + ","
                + punch(" nv-9 ", "2027-01-31T01:00:00Z") + "," + punch("0002", "2027-02-01T01:11:00Z") + ","
                + punch("0002", "2026-01-30T01:00:00Z") + "," + punch("thẻ", "2027-02-01T00:00:00Z");
        assertThat(send(keyA, batch).body().toString())
                .as("lượt lệch dưới một giây là một lượt; tương lai, quá cũ và thẻ sai dạng bị từ chối riêng")
                .isEqualTo("{\"accepted\":2,\"duplicates\":1,\"rejected\":3}");
        assertThat(send(keyA, batch).body().toString())
                .as("máy gửi lại")
                .isEqualTo("{\"accepted\":0,\"duplicates\":3,\"rejected\":3}");
        assertThat(punchCount(a)).isEqualTo(2);
        assertThat(punchCount(b)).isZero();
        JsonNode stored = punches(a, "unmatched", "true").body().path("items").get(0);
        assertThat(stored.path("cardNo").asString("")).isEqualTo("NV-9");
        assertThat(stored.path("source").asString("")).isEqualTo("DEVICE");
        assertThat(stored.path("createdBy").isNull()).as(stored.toString()).isTrue();

        JsonNode device = theClock(a).body();
        assertThat(device.path("rejectedPunches").asInt()).isEqualTo(6);
        assertThat(device.path("lastReceivedAt").asString("")).startsWith("2027-02-01T01:00:00");
        assertThat(device.path("lastRejectedAt").isString()).isTrue();
        assertThat(theClock(b).body().path("lastReceivedAt").isNull()).isTrue();
        assertThat(send(keyB, "").status()).as("danh sách rỗng là thử khóa").isEqualTo(200);
        assertThat(theClock(b).body().path("lastReceivedAt").isString()).isTrue();
    }

    @Test
    void aReplacedKeyOrARetiredDeviceIsRefused() {
        Company c = company();
        String first = issueKey(c);
        String second = issueKey(c);
        String one = punch("0001", "2027-02-01T00:55:00Z");
        assertThat(send(first, one).text("code")).as("khóa đã thay").isEqualTo("MEP-HR-TIME-CLOCK-KEY-INVALID");
        assertThat(send(second, one).status()).isEqualTo(200);

        Reply current = theClock(c);
        String path = "/api/time-clocks/" + current.text("id");
        assertThat(call(c, admin, ifMatch(put(path), current, "{\"name\":\"Cổng 1\",\"status\":\"INACTIVE\"}"), ADMIN)
                        .status())
                .isEqualTo(200);
        assertThat(send(second, one).text("code")).as("máy ngừng dùng").isEqualTo("MEP-HR-TIME-CLOCK-KEY-INVALID");
        assertThat(theClock(c).body().path("lastReceivedAt").isString())
                .as("sửa máy không xóa lần gửi gần nhất")
                .isTrue();
        assertThat(theClock(c).body().toString()).doesNotContain(second).doesNotContain(sha256(second));

        assertThat(call(c, admin, ifMatch(put(path + "/key"), current, ""), ADMIN)
                        .text("code"))
                .isEqualTo("MEP-API-CONFLICT");
        assertThat(call(c, staff, ifMatch(put(path + "/key"), theClock(c), ""), STAFF)
                        .status())
                .isEqualTo(403);
        assertThat(AsTenantUser.count(
                        "mep_app",
                        c.tenant(),
                        "select count(*) from plt.audit_log where cast(changes as text) like '%" + sha256(second)
                                + "%'"))
                .as("nhật ký thay đổi không giữ mã băm")
                .isZero();
    }

    @Test
    void onlyTheGatewayMaySendDevicePunches() {
        Company c = company();
        String key = issueKey(c);
        String body = batchBody(key, punch("0001", "2027-02-01T00:55:00Z"));
        assertThat(call(c, staff, postJson("/api/integration/time-punches", body), "integration.time-punch:write")
                        .status())
                .as("người của doanh nghiệp, dù cấu hình nhầm quyền")
                .isEqualTo(403);
        assertThat(service(body, "integration.callback:write").status()).isEqualTo(403);
        assertThat(service(
                                body.replace("\"cardNo\"", "\"fingerprint\":\"x\",\"cardNo\""),
                                "integration.time-punch:write")
                        .text("code"))
                .isEqualTo("MEP-API-MALFORMED-BODY");
        assertThat(service("{\"deviceKeySha256\":\"abc\",\"punches\":[]}", "integration.time-punch:write")
                        .text("code"))
                .isEqualTo("MEP-API-VALIDATION");
        assertThat(punchCount(c)).isZero();
    }

    // ---------------------------------------------------------------- công cụ

    private Reply theClock(Company c) {
        String id = call(c, admin, get("/api/time-clocks"), ADMIN)
                .body()
                .get(0)
                .path("id")
                .asString("");
        return call(c, admin, get("/api/time-clocks/" + id), ADMIN);
    }

    private String issueKey(Company c) {
        Reply current = theClock(c);
        Reply issued =
                call(c, admin, ifMatch(put("/api/time-clocks/" + current.text("id") + "/key"), current, ""), ADMIN);
        assertThat(issued.status()).as(issued.body().toString()).isEqualTo(200);
        return issued.text("key");
    }

    private static String punch(String cardNo, String at) {
        return "{\"cardNo\":\"" + cardNo + "\",\"punchedAt\":\"" + at + "\"}";
    }

    private static String batchBody(String key, String punches) {
        return "{\"deviceKeySha256\":\"" + sha256(key) + "\",\"punches\":[" + punches + "]}";
    }

    /** Lượt quẹt quá 24 tháng bị xóa (ADR 0062 mục 10); hàm database tự giữ hạn đó và chỉ chạm tenant của transaction. */
    @Test
    void punchesOlderThanTwentyFourMonthsArePurgedPerTenant() {
        // Mốc của hàm là giờ của database, nên mọi ngày ở đây tính từ giờ thật.
        ZonedDateTime today = ZonedDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        ZonedDateTime longAgo = today.minusMonths(25);
        clock.setInstant(longAgo.plusDays(3).toInstant());
        Company c = company();
        Company other = company();
        String old = PUNCH_HEADER + "MCC1,0001,%1$s,07:55\nMCC1,0001,%1$s,17:01\n".formatted(longAgo.toLocalDate());
        load(c, "TIME_PUNCH", old);
        load(other, "TIME_PUNCH", old);
        clock.setInstant(today.toInstant());
        load(c, "TIME_PUNCH", PUNCH_HEADER + "MCC1,0001," + today.minusDays(3).toLocalDate() + ",07:55\n");

        String call = "select hr.purge_time_punches(%s, 100)";
        assertThat(AsTenantUser.sqlState("mep_app", c.tenant(), call.formatted("now() - interval '23 months'")))
                .as("mốc mới hơn 24 tháng")
                .isEqualTo("22023");
        assertThat(AsTenantUser.sqlState("mep_app", c.tenant(), "delete from hr.time_punch"))
                .as("ứng dụng không tự xóa được")
                .isEqualTo("42501");
        assertThat(AsTenantUser.count("mep_app", c.tenant(), call.formatted("now() - interval '26 months'")))
                .as("chưa có dòng nào cũ hơn 26 tháng")
                .isZero();
        assertThat(punchCount(c)).isEqualTo(3);

        tasks.run(scheduled.stream()
                .filter(task -> task.name().equals("time-punch-purge"))
                .findFirst()
                .orElseThrow());
        assertThat(punchCount(c)).as("chỉ còn lượt mới").isEqualTo(1);
        assertThat(punchCount(other)).isZero();
    }

    private Reply send(String key, String punches) {
        return service(batchBody(key, punches), "integration.time-punch:write");
    }

    /** Gọi như gateway: client dịch vụ, không có tenant. */
    private Reply service(String body, String permission) {
        return reply(postJson("/api/integration/time-punches", body)
                .with(authentication(
                        new MepAuthenticationToken(new ServiceClient("mep-integration", Set.of(permission))))));
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Bộ số liệu mục 9: ba ca, phân ca, nửa ngày phép của NV-4 và 64 lượt quẹt. */
    private Company sampleWeek() throws IOException {
        Company c = company();
        assertThat(shift(c.tenant(), "C2", "14:00", "22:00", 0, null, false).status())
                .isEqualTo(201);
        assertThat(punchSetting(c, call(c, staff, get("/api/punch-settings"), STAFF), 5, 15)
                        .status())
                .isEqualTo(200);
        load(
                c,
                "SHIFT_ASSIGNMENT",
                "employee_code,shift_code,from_date,to_date\nNV-3,C3,2027-01-01,\nNV-5,C2,2027-01-01,2027-01-06\n"
                        + "NV-5,C3,2027-01-07,\n");
        String fourth = c.employees().get(3).toString();
        assertThat(call(
                                c,
                                staff,
                                postJson(
                                        "/api/leave-entitlements",
                                        "{\"employeeId\":\"" + fourth
                                                + "\",\"year\":2027,\"entitledDays\":12,\"openingUsedDays\":0}"),
                                STAFF)
                        .status())
                .isEqualTo(201);
        Reply leave = call(
                c,
                staff,
                postJson(
                        "/api/leave-requests",
                        "{\"docDate\":\"2027-01-05\",\"employeeId\":\"" + fourth
                                + "\",\"leaveType\":\"ANNUAL\",\"fromDate\":\"2027-01-08\",\"toDate\":\"2027-01-08\",\"days\":0.5}"),
                STAFF);
        String path = "/api/leave-requests/" + leave.text("id");
        Reply waiting = call(c, staff, postJson(path + "/submit", "{}"), STAFF);
        assertThat(call(c, head, act(path + "/approve", waiting), HEAD).text("status"))
                .isEqualTo("APPROVED");
        load(c, "TIME_PUNCH", Files.readString(Path.of("../docs/phases/gd5/data/luot-quet-mau.csv")));
        return c;
    }

    private Reply punchSetting(Company c, Reply seen, int grace, int step) {
        return call(
                c,
                staff,
                ifMatch(
                        put("/api/punch-settings"),
                        seen,
                        "{\"graceMinutes\":" + grace + ",\"roundingMinutes\":" + step
                                + ",\"overtimeMinMinutes\":30,\"duplicateMinutes\":5}"),
                STAFF);
    }

    private Reply timesheet(Company c) {
        Reply sheet = call(
                c,
                staff,
                postJson(
                        "/api/timesheets",
                        "{\"orgUnitId\":\"" + c.unit()
                                + "\",\"workMonth\":\"2027-01-01\",\"docDate\":\"2027-01-31\",\"lines\":[]}"),
                STAFF);
        assertThat(sheet.status()).as(sheet.body().toString()).isEqualTo(201);
        return sheet;
    }

    private static String path(Reply sheet) {
        return "/api/timesheets/" + sheet.body().path("header").path("id").asString("");
    }

    private Reply apply(Company c, Reply sheet, Reply seen, @Nullable String overtime) {
        String body = "{\"includeSubUnits\":false" + (overtime == null ? "" : ",\"overtime\":" + overtime) + "}";
        return call(
                c,
                staff,
                postJson(path(sheet) + "/apply-punches", body)
                        .header("If-Match", Objects.requireNonNull(seen.etag(), seen.body()::toString)),
                STAFF);
    }

    private static String overtime(UUID employee, String date, String dayHours) {
        return "{\"employeeId\":\"" + employee + "\",\"workDate\":\"" + date + "\",\"dayHours\":\"" + dayHours + "\"}";
    }

    private String checks(Company c, Reply sheet) {
        return call(c, staff, get(path(sheet) + "/checks"), STAFF).body().toString();
    }

    private String unitCode(Company c) {
        return call(c, staff, get("/api/org-units/" + c.unit()), "masterdata.org-unit:read")
                .text("code");
    }

    /** Tổng của bảng công theo từng nhân viên. */
    private List<String> totals(Company c, Reply sheet) {
        JsonNode lines = call(c, staff, get(path(sheet)), STAFF).body().path("lines");
        return c.employees().stream()
                .map(employee -> Stream.of("workHours", "nightHours", "overtimeDayHours", "overtimeNightHours")
                        .map(field -> {
                            BigDecimal total = BigDecimal.ZERO;
                            for (JsonNode line : lines) {
                                if (line.path("employeeId").asString("").equals(employee.toString())) {
                                    total = total.add(
                                            new BigDecimal(line.path(field).asString("0")));
                                }
                            }
                            return total.stripTrailingZeros().toPlainString();
                        })
                        .collect(Collectors.joining("/")))
                .toList();
    }

    private static final Set<String> SIMPLE_DAYS = Set.of("1 01-05", "4 01-08");

    /** Các ngày 04–10/01 có điều cần xem hoặc được bảng số liệu nêu, viết gọn. */
    private List<String> inWeek(JsonNode review) {
        List<String> days = new ArrayList<>();
        for (JsonNode row : review.path("days")) {
            JsonNode day = row.path("day");
            String date = day.path("workDate").asString("");
            if (date.compareTo("2027-01-04") < 0 || date.compareTo("2027-01-10") > 0) {
                continue;
            }
            // Mã NV-1…NV-5 theo thứ tự mã nên đi cùng thứ tự của kết quả.
            String who = String.valueOf(
                    1 + employeeOrder(review, day.path("employeeId").asString("")));
            StringBuilder text = new StringBuilder(who + " " + date.substring(5) + " "
                    + Stream.of("workHours", "nightHours", "extraDayHours", "extraNightHours")
                            .map(field -> new BigDecimal(day.path(field).asString("0"))
                                    .stripTrailingZeros()
                                    .toPlainString())
                            .collect(Collectors.joining("/")));
            if (day.path("firstPunch").isString()) {
                text.append(" ").append(time(day, "firstPunch")).append("-").append(time(day, "lastPunch"));
            }
            for (JsonNode finding : day.path("findings")) {
                text.append(" ").append(finding.path("issue").asString(""));
                if (finding.path("minutes").isNumber()) {
                    text.append(" ").append(finding.path("minutes").asInt());
                }
            }
            if (!day.path("findings").isEmpty() || SIMPLE_DAYS.contains(who + " " + date.substring(5))) {
                days.add(text.toString());
            }
        }
        return days;
    }

    private static int employeeOrder(JsonNode review, String employee) {
        List<String> seen = new ArrayList<>();
        for (JsonNode row : review.path("days")) {
            String id = row.path("day").path("employeeId").asString("");
            if (!seen.contains(id)) {
                seen.add(id);
            }
        }
        return seen.indexOf(employee);
    }

    private static String time(JsonNode day, String field) {
        return Instant.parse(day.path(field).asString(""))
                .atZone(ZoneId.of("Asia/Ho_Chi_Minh"))
                .toLocalTime()
                .toString();
    }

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
        return reply(request.with(authentication(TestPrincipals.user(tenant, user, permissions))));
    }

    private Reply reply(MockHttpServletRequestBuilder request) {
        try {
            MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
            String body = response.getContentAsString(StandardCharsets.UTF_8);
            return new Reply(
                    response.getStatus(), json.readTree(body.isEmpty() ? "{}" : body), response.getHeader("ETag"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
