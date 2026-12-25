package vn.mep.hr.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Thiết lập, ca, đơn nghỉ và bảng công (thiết kế GĐ 4 mục 4) qua API, trên tháng 01/2027 của bộ số liệu cổng: nghỉ Chủ nhật, lễ 01/01.
 */
@MepWorkerIntegrationTest
class TimekeepingIT {

    private static final String[] STAFF = {
        "hr.employee:read",
        "hr.employee:create",
        "hr.employee:update",
        "hr.salary:read",
        "hr.contract:read",
        "hr.contract:create",
        "hr.setting:read",
        "hr.setting:update",
        "hr.timesheet:read",
        "hr.timesheet:create",
        "hr.leave:read",
        "hr.leave:create",
        "masterdata.org-unit:read",
        "masterdata.org-unit:create",
        "platform.import-batch:read",
        "platform.import-batch:create",
        "platform.import-batch:post"
    };
    private static final String[] HEAD = {
        "hr.setting:read", "hr.timesheet:read", "hr.timesheet:approve", "hr.leave:read", "hr.leave:approve"
    };
    private static final String MONTH = "2027-01-01";

    private final UUID staff = UUID.randomUUID();
    private final UUID head = UUID.randomUUID();

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    /** Nhà máy và phân xưởng bên dưới; {@code employee} thuộc phân xưởng. */
    private record Company(UUID tenant, UUID plant, UUID workshop, UUID employee) {}

    @Test
    void settingsHolidaysRegionsAndShifts() {
        UUID tenant = TenantFixtures.newTenant();
        Reply setting = call(tenant, staff, get("/api/payroll-settings"), STAFF);
        assertThat(setting.body().path("restDays").toString()).isEqualTo("[\"SUNDAY\"]");
        String body = "{\"restDays\":[\"SATURDAY\",\"SUNDAY\"],\"hoursPerDay\":8,\"standardDaysMode\":\"FIXED\","
                + "\"fixedStandardDays\":22,\"reducedAccidentRate\":false,\"extendedOvertime\":true}";
        assertThat(call(
                                tenant,
                                staff,
                                ifMatch(put("/api/payroll-settings"), setting, body.replace("22", "null")),
                                STAFF)
                        .error())
                .startsWith("MEP-HR-SETTING-INVALID")
                .contains("fixedStandardDays");
        Reply saved = call(tenant, staff, ifMatch(put("/api/payroll-settings"), setting, body), STAFF);
        assertThat(saved.body().path("restDays").toString()).isEqualTo("[\"SATURDAY\",\"SUNDAY\"]");
        Reply changed =
                call(tenant, staff, ifMatch(put("/api/payroll-settings"), saved, body.replace("22", "26")), STAFF);
        assertThat(changed.text("fixedStandardDays")).isEqualTo("26.0000");
        assertThat(call(tenant, staff, ifMatch(put("/api/payroll-settings"), saved, body), STAFF)
                        .text("code"))
                .isEqualTo("MEP-API-CONFLICT");
        assertThat(call(tenant, head, ifMatch(put("/api/payroll-settings"), changed, body), HEAD)
                        .status())
                .isEqualTo(403);

        String holiday = "{\"holidayDate\":\"2027-01-01\",\"name\":\"Tết Dương lịch\"}";
        Reply added = call(tenant, staff, postJson("/api/holidays", holiday), STAFF);
        assertThat(added.status()).as(added.body().toString()).isEqualTo(201);
        assertThat(call(tenant, staff, postJson("/api/holidays", holiday), STAFF)
                        .error())
                .contains("holidayDate");
        assertThat(call(tenant, head, get("/api/holidays").param("year", "2027"), HEAD)
                        .body())
                .hasSize(1);
        assertThat(call(TenantFixtures.newTenant(), head, get("/api/holidays").param("year", "2027"), HEAD)
                        .body())
                .as("tenant khác không thấy")
                .isEmpty();
        assertThat(call(
                                tenant,
                                staff,
                                delete("/api/holidays/" + added.text("id"))
                                        .header("If-Match", Objects.requireNonNull(added.etag())),
                                STAFF)
                        .status())
                .isEqualTo(204);

        Reply night = shift(tenant, "DEM", "22:00", "06:00", "8", true);
        assertThat(night.text("nightHours")).as(night.body().toString()).isEqualTo("8.0000");
        assertThat(shift(tenant, "dem", "08:00", "17:00", "8", false).text("code"))
                .isEqualTo("MEP-HR-SHIFT-CODE-TAKEN");
        assertThat(shift(tenant, "HC", "08:00", "17:00", "8", true).error())
                .as("chỉ một ca mặc định")
                .contains("defaultShift");
        assertThat(shift(tenant, "DAI", "06:00", "18:00", "12", false).error())
                .as("ca 12 giờ: 4 giờ sau là làm thêm")
                .contains("standardHours");
    }

    @Test
    void theTimesheetGoesFromPrefillToPostedAndIsReversed() {
        Company c = company();
        UUID tenant = c.tenant();
        entitle(c, "12", "10");
        assertThat(submitLeave(c, "ANNUAL", "2027-01-05", "2027-01-08", "4").text("code"))
                .as("còn 2 ngày phép")
                .isEqualTo("MEP-HR-LEAVE-BALANCE-EXCEEDED");
        Reply leave = approveLeave(c, submitLeave(c, "ANNUAL", "2027-01-05", "2027-01-06", "1.5"));
        assertThat(leave.text("status")).as(leave.body().toString()).isEqualTo("APPROVED");
        assertThat(leave.text("docNo")).startsWith("DNP-");
        assertThat(balance(c)).isEqualTo("0.5000");
        assertThat(submitLeave(c, "UNPAID", "2027-01-06", "2027-01-06", "1").error())
                .as("trùng đơn đã duyệt")
                .contains("DNP-");

        Reply sheet = prefill(c, create(c, c.workshop(), "[]"));
        JsonNode lines = lines(c, sheet);
        assertThat(lines).hasSize(26);
        assertThat(day(lines, "2027-01-01").path("leaveType").asString("")).isEqualTo("HOLIDAY");
        assertThat(day(lines, "2027-01-05").path("workHours").asString("")).isEqualTo("0.0000");
        assertThat(day(lines, "2027-01-06").path("workHours").asString("")).isEqualTo("4.0000");
        assertThat(day(lines, "2027-01-04").path("shiftId").asString("")).isNotEmpty();

        Reply waiting = act(tenant, staff, sheet, "submit", STAFF);
        assertThat(waiting.text("status")).as(waiting.body().toString()).isEqualTo("PENDING_APPROVAL");
        assertThat(act(tenant, staff, waiting, "approve", HEAD).text("code")).isEqualTo("MEP-PLT-SELF-APPROVAL");
        Reply posted = act(tenant, head, waiting, "approve", HEAD);
        assertThat(posted.text("status")).as(posted.body().toString()).isEqualTo("POSTED");
        assertThat(posted.text("docNo")).startsWith("BCC-");
        assertThat(AsTenantUser.sqlState("mep_app", tenant, "update hr.timesheet_line set overtime_day_hours = 1"))
                .as("đã ghi sổ thì trigger chặn sửa dòng")
                .isNotEqualTo("OK");

        assertThat(create(c, c.workshop(), "[]").text("code")).isEqualTo("MEP-HR-TIMESHEET-DUPLICATE");
        assertThat(call(tenant, staff, postJson(leavePath(leave) + "/cancel", "{\"reason\":\"Đi làm\"}"), STAFF)
                        .error())
                .as("bảng công đã dùng đơn này")
                .startsWith("MEP-HR-LEAVE-INVALID");

        Reply reversal = act(tenant, staff, posted, "reverse", STAFF);
        assertThat(reversal.status()).as(reversal.body().toString()).isEqualTo(201);
        assertThat(act(tenant, staff, posted, "reverse", STAFF).text("code"))
                .isEqualTo("MEP-HR-TIMESHEET-NOT-REVERSIBLE");
        Reply pending = act(tenant, staff, reversal, "submit", STAFF);
        assertThat(send(actRequest(pending, "approve")
                                .with(authentication(TestPrincipals.userWithoutMfa(tenant, head, HEAD))))
                        .text("code"))
                .isEqualTo("MEP-PLT-MFA-REQUIRED");
        assertThat(act(tenant, head, pending, "approve", HEAD).text("status")).isEqualTo("POSTED");

        Reply cancel = call(tenant, staff, postJson(leavePath(leave) + "/cancel", "{\"reason\":\"Đi làm\"}"), STAFF);
        assertThat(cancel.status()).as(cancel.body().toString()).isEqualTo(201);
        assertThat(balance(c)).as("đơn hủy chưa duyệt").isEqualTo("0.5000");
        approveLeave(c, call(tenant, staff, postJson(leavePath(cancel) + "/submit", "{}"), STAFF));
        assertThat(balance(c)).isEqualTo("2.0000");
        assertThat(create(c, c.workshop(), "[]").status())
                .as("đảo xong thì lập lại được")
                .isEqualTo(201);
    }

    @Test
    void leaveOnTheTimesheetNeedsAnApprovedRequest() {
        Company c = company();
        String absent = "[{\"employeeId\":\"" + c.employee()
                + "\",\"workDate\":\"2027-01-05\",\"leaveType\":\"UNPAID\",\"leaveDays\":1}]";
        Reply sheet = create(c, c.workshop(), absent);
        assertThat(sheet.status()).as(sheet.body().toString()).isEqualTo(201);
        assertThat(act(c.tenant(), staff, sheet, "submit", STAFF).error())
                .startsWith("MEP-HR-TIMESHEET-INVALID")
                .contains("lines[0].leaveType");
        approveLeave(c, submitLeave(c, "UNPAID", "2027-01-05", "2027-01-05", "1"));
        Reply waiting = act(c.tenant(), staff, sheet, "submit", STAFF);
        assertThat(waiting.text("status")).as(waiting.body().toString()).isEqualTo("PENDING_APPROVAL");

        Reply holiday = call(
                c.tenant(),
                staff,
                postJson("/api/holidays", "{\"holidayDate\":\"2027-01-05\",\"name\":\"Nghỉ bù\"}"),
                STAFF);
        assertThat(holiday.status()).isEqualTo(201);
        assertThat(act(c.tenant(), head, waiting, "approve", HEAD).error())
                .as("lịch đổi giữa lúc trình và lúc duyệt")
                .startsWith("MEP-HR-TIMESHEET-INVALID");
    }

    @Test
    void onePersonHasOneTimesheetADayWhenTwoAreApprovedAtOnce() {
        Company c = company();
        String worked = worked(c.employee(), "2027-01-04", "8", "0");
        Reply one = act(c.tenant(), staff, create(c, c.workshop(), worked), "submit", STAFF);
        Reply two = act(c.tenant(), staff, create(c, c.plant(), worked), "submit", STAFF);
        assertThat(two.text("status")).as(two.body().toString()).isEqualTo("PENDING_APPROVAL");

        assertThat(together(List.of(one, two), sheet -> act(c.tenant(), head, sheet, "approve", HEAD)))
                .containsExactlyInAnyOrder("POSTED", "MEP-HR-TIMESHEET-INVALID");
    }

    @Test
    void theLastLeaveDayIsSpentOnceWhenTwoRequestsAreApprovedAtOnce() {
        Company c = company();
        entitle(c, "12", "11");
        Reply one = submitLeave(c, "ANNUAL", "2027-01-05", "2027-01-05", "1");
        Reply two = submitLeave(c, "ANNUAL", "2027-01-06", "2027-01-06", "1");

        assertThat(together(List.of(one, two), leave -> approveLeave(c, leave)))
                .containsExactlyInAnyOrder("APPROVED", "MEP-HR-LEAVE-BALANCE-EXCEEDED");
        assertThat(balance(c)).isEqualTo("0.0000");
    }

    @Test
    void checksListMissingDaysAndOvertimeOverTheLimit() {
        Company c = company();
        StringBuilder lines = new StringBuilder("[");
        for (String day : List.of("04", "05", "06", "07", "08")) {
            lines.append(
                            worked(c.employee(), "2027-01-" + day, "8", "8.5"),
                            1,
                            worked(c.employee(), "2027-01-" + day, "8", "8.5").length() - 1)
                    .append(',');
        }
        lines.setCharAt(lines.length() - 1, ']');
        Reply sheet = create(c, c.workshop(), lines.toString());
        assertThat(sheet.status()).as(sheet.body().toString()).isEqualTo(201);

        JsonNode checks =
                call(c.tenant(), head, get(path(sheet) + "/checks"), HEAD).body();
        assertThat(checks.toString())
                .contains(
                        "\"kind\":\"MISSING_DAYS\"", "\"actual\":\"21\"", "\"kind\":\"OVERTIME_MONTH\"", "\"42.5000\"")
                .doesNotContain("OVERTIME_YEAR");
        Reply approved = act(c.tenant(), head, act(c.tenant(), staff, sheet, "submit", STAFF), "approve", HEAD);
        assertThat(approved.text("status")).as("chỉ cảnh báo, không chặn").isEqualTo("POSTED");
        assertThat(call(c.tenant(), head, get(path(sheet) + "/checks"), HEAD)
                        .body()
                        .toString())
                .as("dòng của chính bảng công không cộng hai lần")
                .contains("\"42.5000\"");
    }

    @Test
    void openingFilesReplaceTheLeaveOfAYearAndCountTheOvertimeBefore() {
        Company c = company();
        String leave = "employee_code,leave_year,entitled_days,opening_used_days,note\n";
        Reply bad = upload(
                c.tenant(),
                staff,
                "LEAVE_ENTITLEMENT",
                leave + "NV-01,2027,3,4,\nNV-01,2027,12,,\nNV-09,2027.5,400,-1,\n",
                STAFF);
        assertThat(bad.body().path("errorRows").asInt())
                .as(bad.body().toString())
                .isEqualTo(3);
        for (String row : List.of("nv-01,2027,12,,\n", "NV-01,2027,12,10.5,Sổ cũ\n")) {
            assertThat(commit(
                                    c.tenant(),
                                    staff,
                                    upload(c.tenant(), staff, "LEAVE_ENTITLEMENT", leave + row, STAFF),
                                    STAFF)
                            .text("status"))
                    .isEqualTo("COMMITTED");
        }
        assertThat(balance(c)).as("lần nhập sau thay số cũ").isEqualTo("1.5000");
        approveLeave(c, submitLeave(c, "ANNUAL", "2027-01-05", "2027-01-05", "1"));
        assertThat(upload(c.tenant(), staff, "LEAVE_ENTITLEMENT", leave + "NV-01,2027,11,10.5,\n", STAFF)
                        .body()
                        .path("errorRows")
                        .asInt())
                .as("ít hơn số đã nghỉ, gồm đơn đã duyệt")
                .isEqualTo(1);
        assertThat(upload(c.tenant(), head, "LEAVE_ENTITLEMENT", leave, HEAD).status())
                .isEqualTo(403);

        String[] payroll = {
            "hr.payroll:create",
            "hr.payroll:update",
            "hr.salary:read",
            "platform.import-batch:read",
            "platform.import-batch:create",
            "platform.import-batch:post"
        };
        Reply opening = upload(
                c.tenant(),
                staff,
                "TAX_OPENING",
                "employee_code,tax_year,taxable_income,employee_insurance,tax_withheld,dependent_months,overtime_hours\n"
                        + "NV-01,2027,0,0,0,0,299\n",
                payroll);
        assertThat(commit(c.tenant(), staff, opening, payroll).text("status")).isEqualTo("COMMITTED");
        Reply sheet = create(c, c.workshop(), worked(c.employee(), "2027-01-04", "8", "2"));
        assertThat(sheet.status()).as(sheet.body().toString()).isEqualTo(201);
        assertThat(call(c.tenant(), head, get(path(sheet) + "/checks"), HEAD)
                        .body()
                        .toString())
                .as("299 giờ trước khi dùng MEP cộng 2 giờ của bảng công này")
                .contains("OVERTIME_YEAR", "\"301.0000\"");
    }

    @Test
    void severalFilesFillOneDraftTimesheet() {
        Company c = company();
        UUID tenant = c.tenant();
        String header =
                "org_unit_code,employee_code,work_date,shift_code,work_hours,overtime_day_hours,leave_type,leave_days\n";
        Reply bad = upload(
                tenant,
                staff,
                "TIMESHEET",
                header + "PX1,NV-01,2027-01-04,HC,9,,,\n" + "PX1,NV-01,2027-01-03,HC,8,,,\n"
                        + "PX1,NV-09,2027-01-04,,8,,,\n" + "PX9,NV-01,2027-01-05,XX,8,,,\n",
                STAFF);
        assertThat(bad.body().path("errorRows").asInt())
                .as(bad.body().toString())
                .isEqualTo(4);

        for (String rows : List.of(
                "px1,nv-01,2027-01-04,hc,8,,,\nPX1,NV-01,2027-01-05,HC,8,,,\n",
                "PX1,NV-01,2027-01-05,HC,8,2,,\nPX1,NV-01,2027-01-03,,,8,,\n")) {
            Reply good = upload(tenant, staff, "TIMESHEET", header + rows, STAFF);
            assertThat(good.body().path("errorRows").asInt(-1))
                    .as(good.body().toString())
                    .isZero();
            assertThat(commit(tenant, staff, good, STAFF).text("status")).isEqualTo("COMMITTED");
        }
        JsonNode sheets = call(
                        tenant,
                        staff,
                        get("/api/timesheets").param("from", MONTH).param("to", MONTH),
                        STAFF)
                .body()
                .path("items");
        assertThat(sheets).hasSize(1);
        JsonNode lines = call(
                        tenant,
                        staff,
                        get("/api/timesheets/" + sheets.get(0).path("id").asString("")),
                        STAFF)
                .body()
                .path("lines");
        assertThat(lines).hasSize(3);
        assertThat(day(lines, "2027-01-05").path("overtimeDayHours").asString(""))
                .isEqualTo("2.0000");
        assertThat(day(lines, "2027-01-03").path("dayType").asString("")).isEqualTo("REST");
        assertThat(AsTenantUser.count("mep_app", TenantFixtures.newTenant(), "select count(*) from hr.timesheet_line"))
                .isZero();
    }

    @Test
    void theContractIsComparedWithTheMinimumWageOfTheNearestRegion() {
        Company c = company();
        String body = "{\"orgUnitId\":\"" + c.plant() + "\",\"docDate\":\"2027-01-01\",\"employeeId\":\"" + c.employee()
                + "\",\"contractType\":\"INDEFINITE\",\"effectiveFrom\":\"2027-01-01\",\"wageType\":\"TIME\","
                + "\"wage\":\"5000000\",\"taxMethod\":\"PROGRESSIVE\",\"socialInsurance\":true,\"healthInsurance\":true,"
                + "\"unemploymentInsurance\":true}";
        Reply contract = call(c.tenant(), staff, postJson("/api/contracts", body), STAFF);
        assertThat(contract.status()).as(contract.body().toString()).isEqualTo(201);
        String path = "/api/contracts/" + contract.text("id") + "/warnings";
        assertThat(call(c.tenant(), staff, get(path), STAFF).body().toString()).contains("Chưa khai vùng lương");
        region(c, c.plant(), "I", "2026-01-01");
        assertThat(call(c.tenant(), staff, get(path), STAFF).body().toString()).contains("vùng I (5700000 đồng");
        region(c, c.workshop(), "IV", "2026-01-01");
        assertThat(call(c.tenant(), staff, get(path), STAFF).body())
                .as("phân xưởng ở vùng IV: 4.040.000")
                .isEmpty();
        assertThat(call(c.tenant(), staff, get(path), "hr.contract:read").status())
                .as("cảnh báo nói về mức lương")
                .isEqualTo(403);
    }

    // ---------------------------------------------------------------- công cụ

    private Company company() {
        UUID tenant = TenantFixtures.newTenant();
        UUID plant = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        Reply workshop = call(
                tenant,
                staff,
                postJson(
                        "/api/org-units",
                        "{\"code\":\"PX1\",\"name\":\"Phân xưởng 1\",\"unitType\":\"FACTORY\",\"parentId\":\"" + plant
                                + "\"}"),
                STAFF);
        assertThat(workshop.status()).as(workshop.body().toString()).isEqualTo(201);
        UUID unit = UUID.fromString(workshop.text("id"));
        Reply employee = call(
                tenant,
                staff,
                postJson(
                        "/api/employees",
                        "{\"code\":\"NV-01\",\"fullName\":\"Nguyễn Văn A\",\"orgUnitId\":\"" + unit + "\"}"),
                STAFF);
        call(
                tenant,
                staff,
                postJson("/api/holidays", "{\"holidayDate\":\"2027-01-01\",\"name\":\"Tết Dương lịch\"}"),
                STAFF);
        assertThat(shift(tenant, "HC", "08:00", "17:00", "8", true).status()).isEqualTo(201);
        return new Company(tenant, plant, unit, UUID.fromString(employee.text("id")));
    }

    private Reply shift(UUID tenant, String code, String start, String end, String hours, boolean isDefault) {
        return call(
                tenant,
                staff,
                postJson(
                        "/api/shifts",
                        "{\"code\":\"" + code + "\",\"content\":{\"name\":\"Ca\",\"startTime\":\"" + start
                                + "\",\"endTime\":\"" + end + "\",\"breakMinutes\":0,\"standardHours\":" + hours
                                + ",\"defaultShift\":" + isDefault + "}}"),
                STAFF);
    }

    private void region(Company c, UUID unit, String region, String from) {
        assertThat(call(
                                c.tenant(),
                                staff,
                                postJson(
                                        "/api/wage-regions",
                                        "{\"orgUnitId\":\"" + unit + "\",\"region\":\"" + region
                                                + "\",\"effectiveFrom\":\"" + from + "\"}"),
                                STAFF)
                        .status())
                .isEqualTo(201);
    }

    private void entitle(Company c, String days, String used) {
        assertThat(call(
                                c.tenant(),
                                staff,
                                postJson(
                                        "/api/leave-entitlements",
                                        "{\"employeeId\":\"" + c.employee() + "\",\"year\":2027,\"entitledDays\":"
                                                + days + ",\"openingUsedDays\":" + used + "}"),
                                STAFF)
                        .status())
                .isEqualTo(201);
    }

    private String balance(Company c) {
        return call(c.tenant(), head, get("/api/leave-entitlements").param("year", "2027"), HEAD)
                .body()
                .path("items")
                .get(0)
                .path("remainingDays")
                .asString("");
    }

    private Reply submitLeave(Company c, String type, String from, String to, String days) {
        Reply draft = call(
                c.tenant(),
                staff,
                postJson(
                        "/api/leave-requests",
                        "{\"docDate\":\"2027-01-02\",\"employeeId\":\"" + c.employee() + "\",\"leaveType\":\"" + type
                                + "\",\"fromDate\":\"" + from + "\",\"toDate\":\"" + to + "\",\"days\":" + days + "}"),
                STAFF);
        assertThat(draft.status()).as(draft.body().toString()).isEqualTo(201);
        return call(c.tenant(), staff, postJson(leavePath(draft) + "/submit", "{}"), STAFF);
    }

    private Reply approveLeave(Company c, Reply leave) {
        return call(
                c.tenant(),
                head,
                postJson(leavePath(leave) + "/approve", "{}")
                        .header("If-Match", Objects.requireNonNull(leave.etag(), leave.body()::toString)),
                HEAD);
    }

    private static String leavePath(Reply leave) {
        return "/api/leave-requests/" + leave.text("id");
    }

    private Reply create(Company c, UUID unit, String lines) {
        return call(
                c.tenant(),
                staff,
                postJson(
                        "/api/timesheets",
                        "{\"orgUnitId\":\"" + unit
                                + "\",\"workMonth\":\"2027-01-01\",\"docDate\":\"2027-01-31\",\"lines\":" + lines
                                + "}"),
                STAFF);
    }

    private static String worked(UUID employee, String date, String hours, String overtime) {
        return "[{\"employeeId\":\"" + employee + "\",\"workDate\":\"" + date + "\",\"workHours\":" + hours
                + ",\"overtimeDayHours\":" + overtime + "}]";
    }

    private Reply prefill(Company c, Reply sheet) {
        Reply filled = act(c.tenant(), staff, sheet, "prefill", STAFF);
        assertThat(filled.status()).as(filled.body().toString()).isEqualTo(200);
        return filled;
    }

    private JsonNode lines(Company c, Reply sheet) {
        return call(c.tenant(), staff, get(path(sheet)), STAFF).body().path("lines");
    }

    private static JsonNode day(JsonNode lines, String date) {
        for (JsonNode line : lines) {
            if (line.path("workDate").asString("").equals(date)) {
                return line;
            }
        }
        throw new AssertionError("Không có dòng ngày " + date + ": " + lines);
    }

    private Reply act(UUID tenant, UUID user, Reply sheet, String action, String... permissions) {
        return call(tenant, user, actRequest(sheet, action), permissions);
    }

    private static MockHttpServletRequestBuilder actRequest(Reply sheet, String action) {
        return postJson(path(sheet) + "/" + action, "{}")
                .header("If-Match", Objects.requireNonNull(sheet.etag(), sheet.body()::toString));
    }

    /** Bản đầy đủ có phần đầu ở {@code header}; bản tóm tắt thì không. */
    private static String path(Reply sheet) {
        String id = sheet.body().path("header").path("id").asString("");
        return "/api/timesheets/" + (id.isEmpty() ? sheet.text("id") : id);
    }

    private static List<String> together(List<Reply> documents, java.util.function.Function<Reply, Reply> action) {
        Iterator<Reply> next = documents.iterator();
        return Concurrency.runTogether(2, Duration.ofSeconds(30), () -> {
                    Reply mine;
                    synchronized (next) {
                        mine = next.next();
                    }
                    return action.apply(mine);
                })
                .stream()
                .map(outcome -> Objects.requireNonNull(outcome.value()))
                .map(reply -> reply.status() == 200 ? reply.text("status") : reply.text("code"))
                .toList();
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

    private Reply upload(UUID tenant, UUID user, String kind, String csv, String... permissions) {
        return call(
                tenant,
                user,
                post("/api/import-batches")
                        .param("kind", kind)
                        .param("fileName", kind.toLowerCase(Locale.ROOT) + ".csv")
                        .contentType(MediaType.parseMediaType("text/csv"))
                        .content(csv.getBytes(StandardCharsets.UTF_8)),
                permissions);
    }

    private Reply commit(UUID tenant, UUID user, Reply batch, String... permissions) {
        return call(
                tenant,
                user,
                postJson("/api/import-batches/" + batch.text("id") + "/commit", "{}")
                        .header("If-Match", Objects.requireNonNull(batch.etag())),
                permissions);
    }

    private Reply call(UUID tenant, UUID user, MockHttpServletRequestBuilder request, String... permissions) {
        return send(request.with(authentication(TestPrincipals.user(tenant, user, permissions))));
    }

    private Reply send(MockHttpServletRequestBuilder request) {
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
