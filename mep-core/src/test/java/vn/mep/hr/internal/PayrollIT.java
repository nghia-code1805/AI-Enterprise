package vn.mep.hr.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.YearMonth;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.dhatim.fastexcel.reader.ReadableWorkbook;
import org.dhatim.fastexcel.reader.Row;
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
import vn.mep.accounting.internal.gl.FiscalPeriodService;
import vn.mep.hr.HrApi;
import vn.mep.platform.internal.approval.ApprovalFlowService;
import vn.mep.platform.internal.document.DocumentIntegrityJob;
import vn.mep.platform.internal.iam.AccessService;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantInitializer;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.CostingFixtures;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.PayrollFixtures;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Bảng lương tháng (ADR 0058) qua API, core-worker tính. Số mong đợi của NV01, NV02 lấy từ docs/phases/gd4/data/README.md mục 3 (tính tay). Nhân viên,
 * hợp đồng và bảng công ghi thẳng vào database vì đã có test riêng của chúng.
 */
@MepWorkerIntegrationTest
class PayrollIT {

    private static final String BASE = "/api/payrolls";
    private static final String[] STAFF = {
        "hr.salary:read",
        "hr.payroll:read",
        "hr.payroll:create",
        "hr.payroll:update",
        "hr.payroll:export",
        "hr.pay-component:read",
        "hr.pay-component:create",
        "hr.pay-component:update",
        "hr.setting:read",
        "hr.setting:update",
        "hr.dependent:read",
        "hr.dependent:update",
        "hr.timesheet:read",
        "hr.timesheet:create",
        "hr.salary-advance:read",
        "hr.salary-advance:create",
        "platform.import-batch:read",
        "platform.import-batch:create",
        "platform.import-batch:post"
    };
    private static final String[] APPROVER = {
        "hr.payroll:read",
        "hr.payroll:approve",
        "hr.timesheet:approve",
        "hr.salary-advance:read",
        "hr.salary-advance:approve"
    };

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    OutboxProcessor processor;

    @Autowired
    ApprovalFlowService flows;

    @Autowired
    AccessService access;

    @Autowired
    HrApi hr;

    @Autowired
    FiscalPeriodService periods;

    @Autowired
    List<TenantInitializer> initializers;

    @Autowired
    DocumentIntegrityJob integrityJob;

    private UUID tenant = Ids.newId();
    private UUID entity = Ids.newId();
    private final UUID staff = UUID.randomUUID();
    private final UUID head = UUID.randomUUID();
    private final UUID director = UUID.randomUUID();

    /** Chạy sau khi context đã migrate: khởi tạo ở trường thì hỏng khi lớp này chạy đầu tiên. */
    @BeforeEach
    void newTenant() {
        tenant = TenantFixtures.newTenant();
        entity = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
    }

    @Test
    void theMonthIsCalculatedByTheWorkerAndApprovedByTwoPeople() throws IOException {
        company();
        UUID nv01 = employee("NV01", 20_000_000, "ADMIN");
        UUID nv02 = employee("NV02", 30_000_000, "SALES");
        allowance(
                nv02, component("MEAL", "CONTRACT", "\"EXEMPT_UP_TO\",\"exemptParam\":\"pit.exempt.meal\""), 1_500_000);
        component("SALES_BONUS", "INPUT", "\"TAXABLE\"");
        dependent(nv02);
        String sheet = timesheet(List.of(nv01, nv02), 31);

        Reply draft = create();
        assertThat(draft.status()).as(draft.body().toString()).isEqualTo(201);
        assertThat(draft.text("calcStatus")).isEqualTo("NONE");
        assertThat(act(staff, draft, "submit", STAFF).error()).contains("calcStatus");
        Reply entered = inputs(draft, input(nv02, "SALES_BONUS", "5000000"));
        assertThat(entered.status()).as(entered.body().toString()).isEqualTo(200);
        assertThat(entered.etag()).isNotEqualTo(draft.etag());

        Reply requested = act(staff, entered, "calculate", STAFF);
        assertThat(requested.status()).as(requested.body().toString()).isEqualTo(202);
        assertThat(requested.text("calcStatus")).isEqualTo("REQUESTED");
        assertThat(act(staff, requested, "calculate", STAFF).text("code")).isEqualTo("MEP-HR-PAYROLL-CALCULATING");
        drain();
        Reply first = reload(draft);
        assertThat(first.text("calcStatus")).isEqualTo("DONE");
        assertThat(issues(first)).isEqualTo("[]");
        Reply done = calculated(first);
        assertThat(count("select count(*) from hr.payslip"))
                .as("tính lại không nhân đôi")
                .isEqualTo(2);
        assertThat(count("select count(*) from hr.payslip_line")).isEqualTo(lineCount(done));
        assertThat(done.text("headcount")).isEqualTo("2");
        assertThat(done.text("gross")).isEqualTo("56500000");
        assertThat(done.text("employeeInsurance")).isEqualTo("5250000");
        assertThat(done.text("incomeTax")).isEqualTo("665000");
        assertThat(done.text("net")).isEqualTo("50585000");
        assertThat(done.text("employerCost")).isEqualTo("11750000");

        JsonNode slips =
                call(staff, get(path(done) + "/payslips"), STAFF).body().path("items");
        assertThat(slips).hasSize(2);
        assertThat(slips.get(0).path("employeeCode").asString("")).isEqualTo("NV01");
        assertThat(slips.get(0).path("net").asString("")).isEqualTo("17780000");
        assertThat(slips.get(1).path("net").asString("")).isEqualTo("32805000");
        assertThat(slips.get(1).path("taxable").asString("")).isEqualTo("10450000");
        String slipPath = path(done) + "/payslips/" + slips.get(1).path("id").asString("");
        JsonNode lines = call(staff, get(slipPath), STAFF).body().path("lines");
        assertThat(lines)
                .extracting(line -> line.path("componentCode").asString("") + " "
                        + line.path("amount").asString(""))
                .contains("TIME_WAGE 30000000", "MEAL 1500000", "SALES_BONUS 5000000", "INCOME_TAX 545000");

        assertThat(call(head, get(path(done) + "/payslips"), APPROVER).status())
                .as("không có quyền xem lương thì chỉ thấy số tổng")
                .isEqualTo(403);
        assertThat(call(head, get(slipPath + "/pdf"), APPROVER).status()).isEqualTo(403);
        assertThat(pdfText(raw(staff, get(slipPath + "/pdf"), STAFF)))
                .contains("PHIẾU LƯƠNG", "Bản chưa duyệt", "NV02", "32.805.000");
        List<List<String>> table = xlsx(raw(staff, get(path(done) + "/exports/PAYROLL"), STAFF));
        assertThat(table.getLast()).contains("Tổng cộng", "56500000", "50585000");
        assertThat(xlsx(raw(staff, get(path(done) + "/exports/INSURANCE"), STAFF))
                        .getLast())
                .contains("50000000");
        assertThat(xlsx(raw(staff, get(path(done) + "/exports/INCOME_TAX"), STAFF))
                        .getLast())
                .contains("665000");
        assertThat(xlsx(raw(staff, get(path(done) + "/exports/OVERTIME"), STAFF)))
                .hasSizeGreaterThan(3);

        Reply waiting = act(staff, done, "submit", STAFF);
        assertThat(waiting.text("status")).as(waiting.body().toString()).isEqualTo("PENDING_APPROVAL");
        assertThat(inputs(waiting).text("code")).isEqualTo("MEP-PLT-DOCUMENT-INVALID-STATE");
        // Hàng chờ chung thấy bảng lương nhưng không ai thấy số tiền, kể cả người xem được lương (TK-213).
        Reply inbox = call(head, get("/api/approvals/inbox"), "hr.payroll:approve", "hr.salary:read");
        assertThat(inbox.body().at("/items/0/type").asString()).isEqualTo("PAYROLL");
        assertThat(inbox.body().at("/items/0/totalLevels").asInt()).isEqualTo(2);
        assertThat(inbox.body().at("/items/0/amount").isNull()).isTrue();
        assertThat(call(director, get("/api/approvals/inbox/count"), APPROVER)
                        .body()
                        .get("count")
                        .asInt())
                .as("chưa tới cấp của giám đốc")
                .isZero();
        Reply half = act(head, waiting, "approve", APPROVER);
        assertThat(half.text("status")).as(half.body().toString()).isEqualTo("PENDING_APPROVAL");
        assertThat(act(head, half, "approve", APPROVER).text("code")).startsWith("MEP-PLT-");
        Reply approved = act(director, half, "approve", APPROVER);
        assertThat(approved.text("status")).as(approved.body().toString()).isEqualTo("APPROVED");
        assertThat(approved.text("docNo")).isEqualTo("BL-2027-000001");
        assertThat(call(staff, get(path(done) + "/history"), STAFF).body())
                .filteredOn(event -> event.path("action").asString("").equals("EDIT"))
                .as("việc tính của worker không phải là sửa chứng từ")
                .allSatisfy(
                        event -> assertThat(event.path("actorId").asString("")).isEqualTo(staff.toString()));

        assertThat(call(staff, postJson("/api/timesheets/" + sheet + "/reverse", "{}"), STAFF)
                        .text("code"))
                .isEqualTo("MEP-HR-PAYROLL-CLOSED");
        assertThat(create().text("code")).isEqualTo("MEP-HR-PAYROLL-DUPLICATE");
    }

    @Test
    void twoEntriesPostThePayrollAndAReversalReopensTheMonth() {
        company();
        books();
        UUID nv01 = employee("NV01", 20_000_000, "ADMIN");
        UUID nv02 = employee("NV02", 30_000_000, "SALES");
        dependent(nv02);
        component("LOAN", "DEDUCTION", "INPUT", "null,\"accountCode\":\"1388\"");
        String sheet = timesheet(List.of(nv01, nv02), 31);
        assertThat(unitsWithoutPayroll()).containsExactly(entity);
        Reply draft = create();
        assertThat(unitsWithoutPayroll()).isEmpty();
        Reply approved = approved(calculated(inputs(draft, input(nv01, "LOAN", "700000"))));
        assertThat(approved.text("status")).isEqualTo("APPROVED");
        assertThat(reverse(approved).text("code"))
                .as("chưa ghi sổ thì chưa đảo được")
                .isEqualTo("MEP-HR-PAYROLL-NOT-REVERSIBLE");

        rule("HR-INS", "INACTIVE");
        drain();
        assertThat(reload(approved).text("status"))
                .as("mới có HR-PAY, HR-INS nằm ở hàng đợi lỗi")
                .isEqualTo("APPROVED");
        rule("HR-INS", "ACTIVE");
        String failed = tx(() -> jdbc.sql("select id from acc.posting_event where status = 'ERROR'")
                .query(String.class)
                .single());
        String events = "/api/posting-events/" + failed;
        Reply seen = call(staff, get(events), "accounting.posting-event:read");
        assertThat(call(staff, withMatch(postJson(events + "/retry", "{}"), seen), "accounting.posting-event:post")
                        .text("status"))
                .isEqualTo("POSTED");
        Reply posted = reload(approved);
        assertThat(posted.text("status")).isEqualTo("POSTED");
        assertThat(entry("HR-PAY")).containsExactlyInAnyOrder("6421 20000000", "6411 30000000", "334 -50000000");
        assertThat(entry("HR-INS"))
                .as("NV01 đóng 2.100.000, thuế 120.000; NV02 đóng 3.150.000, thuế 5.150.000 × 5%")
                .containsExactlyInAnyOrder(
                        "6421 4700000",
                        "6411 7050000",
                        "334 6327500",
                        "3382 -1000000",
                        "3383 -12750000",
                        "3384 -2250000",
                        "3386 -1000000",
                        "3335 -377500",
                        "1388 -700000");
        assertThat(balances()).containsEntry("334", "-43672500");

        assertThat(call(head, postJson(path(posted) + "/reverse", "{}"), APPROVER)
                        .status())
                .isEqualTo(403);
        Reply reversal = reverse(posted);
        assertThat(reversal.status()).as(reversal.body().toString()).isEqualTo(201);
        assertThat(reversal.text("reversalOfId")).isEqualTo(posted.text("id"));
        assertThat(reversal.text("net")).isEqualTo(posted.text("net"));
        assertThat(reverse(posted).text("code")).isEqualTo("MEP-HR-PAYROLL-NOT-REVERSIBLE");
        assertThat(act(staff, reversal, "calculate", STAFF).text("code")).isEqualTo("MEP-PLT-DOCUMENT-INVALID-STATE");
        assertThat(inputs(reversal).text("code")).isEqualTo("MEP-PLT-DOCUMENT-INVALID-STATE");
        assertThat(create().text("code")).as("bản gốc còn hiệu lực").isEqualTo("MEP-HR-PAYROLL-DUPLICATE");
        assertThat(closeJanuary()).contains("còn 1 bảng lương chưa duyệt xong");

        assertThat(approved(reversal).text("status")).isEqualTo("APPROVED");
        assertThat(create().text("code")).as("phiếu đảo chưa vào sổ").isEqualTo("MEP-HR-PAYROLL-DUPLICATE");
        drain();
        assertThat(reload(reversal).text("status")).isEqualTo("POSTED");
        assertThat(balances()).as("mọi tài khoản về 0").isEmpty();
        assertThat(reverse(reversal).text("code")).as("không đảo phiếu đảo").isEqualTo("MEP-HR-PAYROLL-NOT-REVERSIBLE");
        assertThat(unitsWithoutPayroll()).containsExactly(entity);
        assertThat(call(staff, postJson("/api/timesheets/" + sheet + "/reverse", "{}"), STAFF)
                        .status())
                .as("tháng mở lại cho bảng công")
                .isEqualTo(201);
        assertThat(create().status()).isEqualTo(201);
        integrityJob.run();
        assertThat(tx(() -> jdbc.sql("select document_type from plt.document_integrity_issue")
                        .query(String.class)
                        .list()))
                .as("chỉ bảng công do test ghi thẳng, không có mã băm; bảng lương và phiếu đảo băm lại vẫn khớp")
                .containsExactly("TIMESHEET");
    }

    @Test
    void advancesPayoutsAndContributionsBringEveryPayableBackToZero() {
        company();
        books();
        UUID nv01 = employee("NV01", 20_000_000, "ADMIN");
        UUID nv02 = employee("NV02", 30_000_000, "SALES");
        dependent(nv02);
        timesheet(List.of(nv01, nv02), 31);
        UUID bank = cashAccount("BANK", "112");
        UUID cash = cashAccount("CASH", "111");
        bankAccount(nv01);

        String advance = ok(postJson(
                        "/api/salary-advances",
                        "{\"orgUnitId\":\"" + entity + "\",\"docDate\":\"2027-01-10\",\"method\":\"BANK\",\"lines\":"
                                + "[{\"employeeId\":\"" + nv01 + "\",\"amount\":\"2000000\"}]}"))
                .text("id");
        Reply waiting = call(staff, postJson("/api/salary-advances/" + advance + "/submit", "{}"), STAFF);
        assertThat(waiting.text("status")).as(waiting.body().toString()).isEqualTo("PENDING_APPROVAL");
        assertThat(call(
                                head,
                                withMatch(postJson("/api/salary-advances/" + advance + "/approve", "{}"), waiting),
                                APPROVER)
                        .text("docNo"))
                .isEqualTo("TUL-2027-000001");
        pay("SALARY_ADVANCE", bank, "2027-01-15", "2000000", "\"payableId\":\"" + advance + "\"");
        assertThat(entry("FIN-SAL")).containsExactlyInAnyOrder("334 2000000", "112 -2000000");

        Reply deferred = call(
                staff,
                withMatch(put(path(create()) + "/overrides"), reload(onlyPayroll()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"overrides\":[{\"employeeId\":\"" + nv01
                                + "\",\"deferAdvance\":true,\"reason\":\"Người lao động xin trừ tháng sau\"}]}"),
                STAFF);
        assertThat(deferred.status()).as(deferred.body().toString()).isEqualTo(200);
        assertThat(net(calculated(deferred), nv01)).isEqualTo("17780000");
        Reply entered = call(
                staff,
                withMatch(put(path(deferred) + "/overrides"), reload(deferred))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"overrides\":[]}"),
                STAFF);
        Reply first = approved(calculated(entered));
        assertThat(net(first, nv01)).as("đã trừ tạm ứng").isEqualTo("15780000");
        assertThat(count("select count(*) from hr.salary_advance_line where deducted_payroll_id is not null"))
                .isEqualTo(1);
        drain();
        approved(reverse(first));
        drain();
        assertThat(count("select count(*) from hr.salary_advance_line where deducted_payroll_id is not null"))
                .as("đảo bảng lương thì tạm ứng chờ bảng lương khác")
                .isZero();
        Reply payroll = approved(calculated(create()));
        drain();
        assertThat(net(payroll, nv01)).isEqualTo("15780000");
        assertThat(reconciliation("2027-01-31").text("matched")).isEqualTo("true");

        String byBank = payout(payroll, "BANK");
        String byCash = payout(payroll, "CASH");
        assertThat(reverse(payroll).text("code")).isEqualTo("MEP-HR-PAYROLL-PAID");
        pay("SALARY", bank, "2027-01-31", "15780000", "\"payableId\":\"" + byBank + "\"");
        pay("SALARY", cash, "2027-01-31", net(payroll, nv02), "\"payableId\":\"" + byCash + "\"");
        JsonNode due = call(
                        staff,
                        get("/api/payments/contributions-due?orgUnitId=" + entity + "&month=2027-01-01"),
                        "finance.payment:create")
                .body();
        BigDecimal tax = new BigDecimal(due.path("incomeTax").asString(""));
        pay(
                "INCOME_TAX",
                bank,
                "2027-01-31",
                tax.toPlainString(),
                contribution("0", "0", "0", "0", tax.toPlainString()));
        List<String> parts = List.of("socialInsurance", "healthInsurance", "unemploymentInsurance", "unionFee").stream()
                .map(part -> due.path(part).asString(""))
                .toList();
        BigDecimal insurance = parts.stream().map(BigDecimal::new).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(insurance).isEqualByComparingTo("17000000");
        pay(
                "INSURANCE",
                bank,
                "2027-01-31",
                insurance.toPlainString(),
                contribution(parts.get(0), parts.get(1), parts.get(2), parts.get(3), "0"));

        Reply done = reconciliation("2027-01-31");
        assertThat(done.text("matched")).as(done.body().toString()).isEqualTo("true");
        assertThat(done.text("waitingEvents")).isEqualTo("0");
        assertThat(done.body().path("accounts")).hasSize(6).allSatisfy(account -> {
            assertThat(account.path("ledgerBalance").asString("")).isEqualTo("0");
            assertThat(account.path("payrollBalance").asString("")).isEqualTo("0");
        });
        assertThat(balances()).doesNotContainKeys("334", "3335", "3382", "3383", "3384", "3386");
        Reply before = reconciliation("2027-01-20");
        assertThat(before.text("matched")).as("giữa tháng, mới chi tạm ứng").isEqualTo("true");
        assertThat(before.body().path("accounts").path(0).path("ledgerBalance").asString(""))
                .isEqualTo("-2000000");
    }

    /** Tình huống 6 của {@code docs/phases/bo-sung/data/README.md}: đỏ thì xem lại phép tính của chương trình, không sửa số. */
    @Test
    void reversingAnAdvancePaymentTakesItOffThePayroll() {
        company();
        books();
        UUID nv01 = employee("NV01", 20_000_000, "ADMIN");
        UUID nv02 = employee("NV02", 30_000_000, "SALES");
        timesheet(List.of(nv01, nv02), 31);
        UUID bank = cashAccount("BANK", "112");
        bankAccount(nv01);
        tx(() -> PayrollFixtures.bankAccount(jdbc, tenant, nv02, "0011000002"));
        String first = paidAdvance(bank, nv01, nv02);
        assertThat(ledger334("2027-01-15")).isEqualTo("-8000000");
        Reply stale = calculated(create());
        String net1 = net(stale, nv01);
        String net2 = net(stale, nv02);

        Reply reversal = reversal(first, "2027-01-16");
        Reply waiting = submitPayment(reversal);
        assertThat(approvePayment(waiting).status()).isEqualTo(200);
        drain();
        assertThat(ledger334("2027-01-16")).isEqualTo("0");
        assertThat(ledger334("2027-01-15")).isEqualTo("-8000000");
        assertThat(act(staff, stale, "submit", STAFF).text("code"))
                .as("bảng lương tính trước ngày đảo")
                .isEqualTo("MEP-HR-PAYROLL-STALE");
        Reply fresh = calculated(reload(stale));
        assertThat(List.of(
                        new BigDecimal(net(fresh, nv01)).subtract(new BigDecimal(net1)),
                        new BigDecimal(net(fresh, nv02)).subtract(new BigDecimal(net2))))
                .as("không còn trừ tạm ứng")
                .containsExactly(new BigDecimal("5000000"), new BigDecimal("3000000"));

        String second = paidAdvance(bank, nv01, nv02);
        Reply lateReversal = submitPayment(reversal(second, "2027-01-16"));
        approved(calculated(reload(stale)));
        drain();
        assertThat(List.of(net(stale, nv01), net(stale, nv02))).containsExactly(net1, net2);
        Reply refused = approvePayment(lateReversal);
        assertThat(refused.text("code")).as(refused.body().toString()).isEqualTo("MEP-FIN-NOT-REVERSIBLE");
        assertThat(refused.text("detail")).contains("đã trừ vào bảng lương");
        assertThat(reconciliation("2027-01-31").text("matched")).isEqualTo("true");
    }

    /** Tạm ứng 5.000.000 và 3.000.000 đã duyệt và đã chi ngày 15/01; trả id phiếu chi. */
    private String paidAdvance(UUID bank, UUID first, UUID second) {
        String advance = ok(postJson(
                        "/api/salary-advances",
                        "{\"orgUnitId\":\"" + entity + "\",\"docDate\":\"2027-01-10\",\"method\":\"BANK\",\"lines\":"
                                + "[{\"employeeId\":\"" + first + "\",\"amount\":\"5000000\"},{\"employeeId\":\""
                                + second
                                + "\",\"amount\":\"3000000\"}]}"))
                .text("id");
        Reply waiting = call(staff, postJson("/api/salary-advances/" + advance + "/submit", "{}"), STAFF);
        assertThat(call(
                                head,
                                withMatch(postJson("/api/salary-advances/" + advance + "/approve", "{}"), waiting),
                                APPROVER)
                        .status())
                .isEqualTo(200);
        pay("SALARY_ADVANCE", bank, "2027-01-15", "8000000", "\"payableId\":\"" + advance + "\"");
        return tx(() -> jdbc.sql("select cast(payment_id as text) from hr.salary_advance where id = :id")
                .param("id", UUID.fromString(advance))
                .query(String.class)
                .single());
    }

    private Reply reversal(String payment, String date) {
        Reply draft = call(
                staff,
                postJson(
                        "/api/payments/" + payment + "/reverse",
                        "{\"docDate\":\"" + date + "\",\"reason\":\"Ngân hàng trả lại toàn bộ\"}"),
                "finance.payment:read",
                "finance.payment:create");
        assertThat(draft.status()).as(draft.body().toString()).isEqualTo(201);
        return draft;
    }

    private Reply submitPayment(Reply draft) {
        Reply waiting = call(
                staff,
                postJson("/api/payments/" + draft.text("id") + "/submit", "{}"),
                "finance.payment:read",
                "finance.payment:create");
        assertThat(waiting.text("status")).as(waiting.body().toString()).isEqualTo("PENDING_APPROVAL");
        return waiting;
    }

    private Reply approvePayment(Reply waiting) {
        return call(
                head,
                withMatch(postJson("/api/payments/" + waiting.text("id") + "/approve", "{}"), waiting),
                "finance.payment:read",
                "finance.payment:approve");
    }

    /** Số dư Có 334 cuối ngày trên sổ cái. */
    private String ledger334(String date) {
        return reconciliation(date)
                .body()
                .path("accounts")
                .path(0)
                .path("ledgerBalance")
                .asString("");
    }

    private Reply onlyPayroll() {
        String id = tx(() -> jdbc.sql("select cast(id as text) from hr.payroll")
                .query(String.class)
                .single());
        return new Reply(200, json.readTree("{\"id\":\"" + id + "\"}"), null);
    }

    private String net(Reply payroll, UUID employee) {
        return tx(() -> jdbc.sql("""
                        select cast(net as text) from hr.payslip where payroll_id = :payroll and employee_id = :employee
                        """)
                .param("payroll", UUID.fromString(payroll.text("id")))
                .param("employee", employee)
                .query(String.class)
                .single());
    }

    private String payout(Reply payroll, String method) {
        return ok(postJson(
                        "/api/salary-payouts",
                        "{\"payrollId\":\"" + payroll.text("id") + "\",\"method\":\"" + method + "\"}"))
                .body()
                .path("payout")
                .path("id")
                .asString("");
    }

    private static String contribution(String si, String hi, String ui, String union, String tax) {
        return "\"contribution\":{\"month\":\"2027-01-01\",\"socialInsurance\":\"" + si + "\",\"healthInsurance\":\""
                + hi
                + "\",\"unemploymentInsurance\":\"" + ui + "\",\"unionFee\":\"" + union + "\",\"incomeTax\":\"" + tax
                + "\"}";
    }

    /** Phiếu chi từ lúc lập tới lúc bộ hạch toán ghi sổ. */
    private void pay(String kind, UUID cashAccount, String date, String amount, String detail) {
        String[] maker = {"finance.payment:read", "finance.payment:create"};
        Reply draft = call(
                staff,
                postJson(
                        "/api/payments",
                        "{\"orgUnitId\":\"" + entity + "\",\"docDate\":\"" + date + "\",\"cashAccountId\":\""
                                + cashAccount
                                + "\",\"kind\":\"" + kind + "\",\"payeeName\":\"Người lao động\",\"amount\":\"" + amount
                                + "\",\"description\":\"Chi lương\",\"lines\":[]," + detail + "}"),
                maker);
        assertThat(draft.status()).as(draft.body().toString()).isEqualTo(201);
        String payment = "/api/payments/" + draft.text("id");
        Reply waiting = call(staff, postJson(payment + "/submit", "{}"), maker);
        assertThat(waiting.text("status")).as(waiting.body().toString()).isEqualTo("PENDING_APPROVAL");
        Reply approved = call(
                head,
                withMatch(postJson(payment + "/approve", "{}"), waiting),
                "finance.payment:read",
                "finance.payment:approve");
        assertThat(approved.status()).as(approved.body().toString()).isEqualTo(200);
        drain();
        assertThat(call(staff, get(payment), maker).text("status")).isEqualTo("POSTED");
    }

    private Reply reconciliation(String date) {
        return call(staff, get("/api/payroll-reconciliation?date=" + date), "accounting.payroll-reconciliation:read");
    }

    private UUID cashAccount(String kind, String ledgerAccount) {
        return tx(() -> PayrollFixtures.cashAccount(jdbc, tenant, entity, kind, ledgerAccount));
    }

    private void bankAccount(UUID employee) {
        tx(() -> PayrollFixtures.bankAccount(jdbc, tenant, employee, "0011000001"));
    }

    @Test
    void aMonthWithClosedCostingKeepsItsPayroll() {
        company();
        timesheet(List.of(employee("NV01", 20_000_000, "ADMIN")), 31);
        Reply waiting = act(staff, calculated(create()), "submit", STAFF);
        UUID posted = tx(() -> PayrollFixtures.payroll(jdbc, tenant, Ids.newId(), YearMonth.of(2027, 1), "POSTED", 0));
        tx(() -> {
            CostingFixtures.closeMonth(jdbc, tenant, YearMonth.of(2027, 1));
            return true;
        });
        assertThat(act(head, waiting, "approve", APPROVER).text("code")).isEqualTo("MEP-ACC-COSTING-CLOSED");
        assertThat(call(staff, postJson(BASE + "/" + posted + "/reverse", "{}"), STAFF)
                        .text("code"))
                .isEqualTo("MEP-ACC-COSTING-CLOSED");
    }

    @Test
    void changedSourcesStopTheSubmissionAndTheApproval() {
        company();
        UUID person = employee("NV01", 60_000_000, "ADMIN");
        timesheet(List.of(person), 31);
        Reply done = calculated(create());
        String dependent = dependent(person);
        assertThat(act(staff, done, "submit", STAFF).text("code")).isEqualTo("MEP-HR-PAYROLL-STALE");

        Reply waiting = act(staff, calculated(reload(done)), "submit", STAFF);
        assertThat(waiting.text("status")).as(waiting.body().toString()).isEqualTo("PENDING_APPROVAL");
        Reply seen = call(staff, get("/api/employees/" + person + "/dependents/" + dependent), STAFF);
        assertThat(call(
                                staff,
                                delete("/api/employees/" + person + "/dependents/" + dependent)
                                        .header("If-Match", Objects.requireNonNull(seen.etag(), seen.body()::toString)),
                                STAFF)
                        .status())
                .isEqualTo(204);
        assertThat(act(head, waiting, "approve", APPROVER).text("code")).isEqualTo("MEP-HR-PAYROLL-STALE");
        Reply returned = call(
                head,
                withMatch(postJson(path(waiting) + "/return", "{\"comment\":\"Người phụ thuộc đã đổi\"}"), waiting),
                APPROVER);
        assertThat(returned.text("status")).as(returned.body().toString()).isEqualTo("DRAFT");
        Reply moved = call(
                staff,
                withMatch(put(path(returned)), returned)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"payDate\":\"2027-02-05\"}"),
                STAFF);
        Reply again = calculated(moved);
        tx(() -> jdbc.sql("delete from hr.payroll_cost_line").update());
        assertThat(act(staff, again, "submit", STAFF).text("code"))
                .as("kết quả của bản phát hành chưa có dòng chi phí")
                .isEqualTo("MEP-HR-PAYROLL-STALE");
        assertThat(act(staff, calculated(again), "submit", STAFF).text("status"))
                .isEqualTo("PENDING_APPROVAL");
    }

    @Test
    void peopleWithProblemsAreListedAndStopTheSubmission() {
        company();
        UUID worked = employee("NV01", 20_000_000, null);
        employee("NV02", 20_000_000, "ADMIN");
        UUID partly = employee("NV03", 20_000_000, "ADMIN");
        timesheet(List.of(worked), 31);
        tx(() -> {
            sheet(entity, List.of(partly), 20);
            return true;
        });
        Reply done = calculated(create());
        assertThat(done.text("errorCount")).isEqualTo("2");
        assertThat(issues(done))
                .contains("Chưa chọn nhóm chi phí", "Chưa có bảng công", "Bảng công thiếu 9 ngày làm việc");
        assertThat(act(staff, done, "submit", STAFF).error())
                .startsWith("MEP-HR-PAYROLL-INVALID")
                .contains("errorCount");
        assertThat(call(staff, withMatch(delete(path(done)), done), STAFF).status())
                .isEqualTo(204);
        assertThat(count("select count(*) from hr.payslip")).isZero();
    }

    @Test
    void monthlyInputsAndTheInsuranceOverrideAreChecked() {
        company();
        component("BONUS", "INPUT", "\"TAXABLE\"");
        component("DUTY", "CONTRACT", "\"TAXABLE\"");
        UUID person = employee("NV01", 20_000_000, "ADMIN");
        timesheet(List.of(person), 31);
        Reply draft = create();
        assertThat(inputs(draft, input(UUID.randomUUID(), "BONUS", "1")).error())
                .contains("inputs[0].employeeId");
        assertThat(inputs(draft, input(person, "DUTY", "1")).error()).contains("inputs[0].componentCode");
        assertThat(inputs(draft, input(person, "BONUS", "-1")).error()).contains("inputs[0].amount");
        assertThat(inputs(draft, input(person, "BONUS", "1.5")).error()).contains("inputs[0].amount");
        assertThat(inputs(draft, input(person, "BONUS", "1"), input(person, "bonus", "2"))
                        .error())
                .contains("inputs[1].componentCode");
        Reply entered = inputs(draft, input(person, "ADJUSTMENT", "-1000000"));
        assertThat(entered.status()).as(entered.body().toString()).isEqualTo(200);
        assertThat(inputs(draft).text("code")).as("ETag cũ").isEqualTo("MEP-API-CONFLICT");

        Reply exempted = call(
                staff,
                withMatch(put(path(entered) + "/overrides"), entered)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"overrides\":[{\"employeeId\":\"" + person
                                + "\",\"contribute\":false,\"reason\":\"Đóng ở doanh nghiệp khác\"}]}"),
                STAFF);
        assertThat(exempted.status()).as(exempted.body().toString()).isEqualTo(200);
        Reply done = calculated(exempted);
        assertThat(done.text("gross")).isEqualTo("19000000");
        assertThat(done.text("employeeInsurance")).isEqualTo("0");
        assertThat(call(staff, get(path(done) + "/inputs"), STAFF).body().toString())
                .contains("-1000000", "Đóng ở doanh nghiệp khác");

        String csv = "legal_entity_code,pay_month,employee_code,component_code,amount,note\n" + entityCode()
                + ",2027-01-15,NV01,%s,3000000,Thưởng\n";
        assertThat(upload(csv.formatted("DUTY")).body().path("errorRows").asInt())
                .isEqualTo(1);
        Reply batch = upload(csv.formatted("bonus"));
        assertThat(batch.body().path("errorRows").asInt())
                .as(batch.body().toString())
                .isZero();
        Reply committed = call(
                staff, withMatch(postJson("/api/import-batches/" + batch.text("id") + "/commit", "{}"), batch), STAFF);
        assertThat(committed.status()).as(committed.body().toString()).isEqualTo(200);
        assertThat(calculated(reload(done)).text("gross"))
                .as("số nhập cũ còn nguyên")
                .isEqualTo("22000000");
    }

    @Test
    void theYearAddsTheOpeningToPostedPayrollsByPayDate() throws IOException {
        company();
        books();
        UUID nv01 = employee("NV01", 20_000_000, "ADMIN");
        UUID nv02 = employee("NV02", 30_000_000, "SALES");
        dependent(nv02);
        timesheet(List.of(nv01, nv02), 31);

        Reply wrong = openings(
                "NV01,2027,1000,0,2000,0,0",
                "NV02,2027,1000,0,0,0,0",
                "NV02,2027,1000,0,0,0,0",
                "NV09,1999,-1,0,0,0.5,0");
        assertThat(wrong.body().path("errorRows").asInt())
                .as(wrong.body().toString())
                .isEqualTo(3);
        assertThat(commit(openings("NV01,2027,1000000,0,0,0,0")).status()).isEqualTo(200);
        assertThat(commit(openings("NV01,2027,300000000,31500000,10000000,0,150"))
                        .status())
                .isEqualTo(200);
        assertThat(count("select count(*) from hr.tax_opening where version = 1"))
                .as("nhập lại thay cả dòng")
                .isEqualTo(1);
        assertThat(year().toString()).contains("NV01").doesNotContain("NV02");
        // Nạp sẵn một tệp trước khi có bảng lương, ghi chính thức sau.
        Reply late = openings("NV01,2027,1,0,0,0,0");
        assertThat(late.body().path("errorRows").asInt()).isZero();

        Reply payroll = approved(calculated(create()));
        assertThat(year()).as("chưa ghi sổ thì chưa tính").hasSize(1);
        drain();
        assertThat(tx(() ->
                        jdbc.sql("""
                                select cast(snapshot -> 'input' ->> 'overtimeHoursBefore' as numeric) from hr.payslip
                                where employee_id = :id
                                """).param("id", nv01).query(BigDecimal.class).single()))
                .isEqualByComparingTo("150");

        JsonNode first = year().get(0);
        assertThat(first.path("taxableIncome").asString("")).isEqualTo("320000000");
        assertThat(first.path("employeeInsurance").asString("")).isEqualTo("33600000");
        assertThat(first.path("taxWithheld").asString("")).isEqualTo("10120000");
        assertThat(first.path("opening").path("taxWithheld").asString("")).isEqualTo("10000000");
        // 320 − 33,6 − 186 = 100,4 triệu, trọn ở bậc 5% của biểu thuế nhân 12.
        assertThat(first.path("annual").path("taxable").asString("")).isEqualTo("100400000");
        assertThat(first.path("annual").path("tax").asString("")).isEqualTo("5020000");
        assertThat(first.path("annual").path("difference").asString("")).isEqualTo("-5100000");
        JsonNode second = year().get(1);
        assertThat(second.path("employeeCode").asString("")).isEqualTo("NV02");
        assertThat(second.path("taxMethods").toString()).isEqualTo("[\"PROGRESSIVE\"]");
        assertThat(second.path("dependentMonths").asInt()).isEqualTo(1);
        assertThat(second.path("annual").path("tax").asString("")).isEqualTo("0");
        assertThat(second.path("annual").path("difference").asString("")).isEqualTo("-257500");
        assertThat(call(staff, get("/api/income-tax-summaries").param("year", "2026"), STAFF)
                        .body()
                        .path("items"))
                .isEmpty();
        assertThat(xlsx(raw(staff, get("/api/income-tax-summaries/export").param("year", "2027"), STAFF)))
                .anySatisfy(row -> assertThat(row).contains("NV01", "320000000", "-5100000"));

        assertThat(openings("NV01,2027,2,0,0,0,0").body().path("errorRows").asInt())
                .isEqualTo(1);
        assertThat(commit(late).status()).isGreaterThanOrEqualTo(400);
        assertThat(year().get(0).path("taxableIncome").asString("")).isEqualTo("320000000");

        approved(reverse(reload(payroll)));
        drain();
        assertThat(year()).as("bảng lương đã đảo thì bỏ ra").hasSize(1);
        assertThat(openings("NV01,2027,3,0,0,0,0").body().path("errorRows").asInt())
                .isZero();
    }

    @Test
    void theYearlyTaxNeedsTheSalaryPermissionAndStaysInsideTheTenant() {
        company();
        employee("NV01", 20_000_000, "ADMIN");
        assertThat(commit(openings("NV01,2027,300000000,31500000,10000000,0,150"))
                        .status())
                .isEqualTo(200);
        assertThat(call(head, get("/api/income-tax-summaries").param("year", "2027"), APPROVER)
                        .status())
                .isEqualTo(403);
        assertThat(call(staff, get("/api/income-tax-summaries/export").param("year", "2027"), "hr.salary:read")
                        .status())
                .isEqualTo(403);
        assertThat(call(staff, get("/api/income-tax-summaries").param("year", "99999"), STAFF)
                        .status())
                .isEqualTo(400);
        UUID other = TenantFixtures.newTenant();
        assertThat(send(get("/api/income-tax-summaries")
                                .param("year", "2027")
                                .with(authentication(TestPrincipals.user(other, staff, STAFF))))
                        .body()
                        .path("items"))
                .isEmpty();
        assertThat(AsTenantUser.count("mep_app", other, "select count(*) from hr.tax_opening"))
                .isZero();
        assertThat(AsTenantUser.sqlState("mep_readonly", tenant, "select * from hr.tax_opening"))
                .isEqualTo("42501");
        assertThat(tx(() -> jdbc.sql("select cast(jsonb_agg(to_jsonb(a)) as text) from plt.audit_log a")
                        .query(String.class)
                        .single()))
                .as("nhật ký không mang số tiền")
                .doesNotContain("300000000", "31500000");
    }

    private Reply openings(String... rows) {
        return upload(
                "TAX_OPENING",
                "employee_code,tax_year,taxable_income,employee_insurance,tax_withheld,dependent_months,overtime_hours\n"
                        + String.join("\n", rows) + "\n");
    }

    private Reply commit(Reply batch) {
        return call(
                staff, withMatch(postJson("/api/import-batches/" + batch.text("id") + "/commit", "{}"), batch), STAFF);
    }

    private JsonNode year() {
        Reply reply = call(staff, get("/api/income-tax-summaries").param("year", "2027"), STAFF);
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(200);
        return reply.body().path("items");
    }

    @Test
    void anOlderRequestIsSkippedAndAPayrollIsForALegalEntity() {
        company();
        timesheet(List.of(employee("NV01", 20_000_000, "ADMIN")), 31);
        Reply requested = act(staff, create(), "calculate", STAFF);
        // Yêu cầu đầu đã quá hạn chờ: yêu cầu sau thay nó, cả hai sự kiện vẫn nằm trong outbox.
        tx(() -> jdbc.sql("update hr.payroll set calc_requested_at = calc_requested_at - interval '16 minutes'")
                .update());
        assertThat(act(staff, requested, "calculate", STAFF).status()).isEqualTo(202);
        drain();
        assertThat(reload(requested).text("calcStatus")).isEqualTo("DONE");
        assertThat(count("select calculated_no from hr.payroll")).isEqualTo(2);
        assertThat(count("select version from hr.payroll"))
                .as("chỉ một lần tính ghi kết quả")
                .isEqualTo(3);

        UUID factory = factory();
        assertThat(call(staff, postJson(BASE, body(factory, "2027-02-01")), STAFF)
                        .error())
                .contains("orgUnitId");
        assertThat(call(
                                staff,
                                postJson(
                                        BASE,
                                        "{\"orgUnitId\":\"" + entity
                                                + "\",\"payMonth\":\"2027-02-01\",\"payDate\":\"2027-01-31\"}"),
                                STAFF)
                        .error())
                .contains("payDate");
        assertThat(call(staff, postJson(BASE, "{\"orgUnitId\":\"" + entity + "\",\"payMonth\":\"2027-02-01\"}"), STAFF)
                        .text("payDate"))
                .isEqualTo("2027-03-05");
    }

    @Test
    void readersCannotWriteAndTenantsAreSeparate() {
        company();
        timesheet(List.of(employee("NV01", 20_000_000, "ADMIN")), 31);
        Reply done = calculated(create());
        assertThat(call(head, postJson(BASE, body(entity, "2027-02-01")), APPROVER)
                        .status())
                .isEqualTo(403);
        assertThat(act(staff, done, "approve", STAFF).status()).isEqualTo(403);
        assertThat(call(head, get(path(done)), "hr.payroll:read").text("net")).isEqualTo("17780000");
        UUID other = TenantFixtures.newTenant();
        for (String suffix : List.of("", "/payslips", "/issues", "/inputs", "/exports/PAYROLL")) {
            assertThat(send(get(path(done) + suffix).with(authentication(TestPrincipals.user(other, staff, STAFF))))
                            .status())
                    .as(suffix)
                    .isEqualTo(404);
        }
        for (String table : List.of(
                "payroll",
                "payroll_input",
                "payroll_override",
                "payslip",
                "payslip_line",
                "payroll_issue",
                "payroll_cost_line")) {
            assertThat(AsTenantUser.count("mep_app", other, "select count(*) from hr." + table))
                    .isZero();
            assertThat(AsTenantUser.sqlState("mep_readonly", tenant, "select * from hr." + table))
                    .as("role báo cáo không đọc được lương")
                    .isEqualTo("42501");
        }
    }

    @Test
    void aLateTimesheetAndTheLastApprovalCannotBothWin() {
        company();
        UUID person = employee("NV01", 20_000_000, "ADMIN");
        UUID factory = factory();
        tx(() -> jdbc.sql("update hr.employee set org_unit_id = :unit")
                .param("unit", factory)
                .update());
        timesheet(List.of(person), 29);
        Reply waiting = act(staff, calculated(create()), "submit", STAFF);
        Reply half = act(head, waiting, "approve", APPROVER);
        Reply late = lateSheet(factory, person);
        Reply lateWaiting = call(staff, postJson("/api/timesheets/" + late.text("id") + "/submit", "{}"), STAFF);
        assertThat(lateWaiting.text("status")).as(lateWaiting.body().toString()).isEqualTo("PENDING_APPROVAL");

        Iterator<Supplier<Reply>> both = List.<Supplier<Reply>>of(
                        () -> act(director, half, "approve", APPROVER),
                        () -> call(
                                head,
                                withMatch(
                                        postJson("/api/timesheets/" + late.text("id") + "/approve", "{}"), lateWaiting),
                                APPROVER))
                .iterator();
        List<String> outcomes = Concurrency.runTogether(2, Duration.ofSeconds(30), () -> {
                    Supplier<Reply> mine;
                    synchronized (both) {
                        mine = both.next();
                    }
                    return mine.get();
                })
                .stream()
                .map(outcome -> Objects.requireNonNull(outcome.value()))
                .map(reply -> reply.status() == 200 ? reply.text("status") : reply.text("code"))
                .toList();
        assertThat(Set.copyOf(outcomes))
                .isIn(Set.of("APPROVED", "MEP-HR-PAYROLL-CLOSED"), Set.of("POSTED", "MEP-HR-PAYROLL-STALE"));
    }

    @Test
    void threeHundredPeopleAreCalculatedWithinHalfAMinute() {
        company();
        tx(() -> {
            List<UUID> people = java.util.stream.IntStream.rangeClosed(1, 300)
                    .mapToObj(i -> insertEmployee("NV%03d".formatted(i), 15_000_000 + i * 1000L, "DIRECT_LABOR"))
                    .toList();
            return sheet(entity, people, 31);
        });
        act(staff, create(), "calculate", STAFF);
        long started = System.nanoTime();
        drain();
        Duration took = Duration.ofNanos(System.nanoTime() - started);
        System.out.println("PayrollIT: 300 người tính trong " + took.toMillis() + " ms");
        assertThat(count("select headcount from hr.payroll")).isEqualTo(300);
        assertThat(count("select error_count from hr.payroll")).isZero();
        assertThat(took).isLessThan(Duration.ofSeconds(30));
    }

    /** Năm tài chính và quy tắc hạch toán mặc định. */
    private void books() {
        AsTenantUser.callAsUser(
                tenant,
                staff,
                () -> {
                    periods.openYear(2027);
                    tx.executeWithoutResult(status -> initializers.forEach(TenantInitializer::initializeCurrentTenant));
                    return true;
                },
                "accounting.period:create");
    }

    private void rule(String eventCode, String status) {
        tx(() -> jdbc.sql("update acc.posting_rule set status = :status where event_code = :code")
                .param("status", status)
                .param("code", eventCode)
                .update());
    }

    /** Trình rồi duyệt hai cấp. */
    private Reply approved(Reply payroll) {
        Reply waiting = act(staff, payroll, "submit", STAFF);
        assertThat(waiting.text("status")).as(waiting.body().toString()).isEqualTo("PENDING_APPROVAL");
        Reply half = act(head, waiting, "approve", APPROVER);
        Reply done = act(director, half, "approve", APPROVER);
        assertThat(done.status()).as(done.body().toString()).isEqualTo(200);
        return done;
    }

    private Reply reverse(Reply payroll) {
        return call(staff, postJson(path(payroll) + "/reverse", "{}"), STAFF);
    }

    private List<UUID> unitsWithoutPayroll() {
        return tx(() -> hr.unitsWithoutPayroll(YearMonth.of(2027, 1)));
    }

    /** Dòng của bút toán sinh từ sự kiện, Nợ dương. */
    private List<String> entry(String eventCode) {
        return tx(
                () -> jdbc.sql("""
                        select l.account_code || ' ' || (l.debit - l.credit)
                        from acc.posting_event p join acc.journal_line l on l.journal_entry_id = p.journal_entry_id
                        where p.event_code = :code
                        """).param("code", eventCode).query(String.class).list());
    }

    private Map<String, String> balances() {
        return tx(() ->
                jdbc
                        .sql("""
                        select account_code, cast(sum(debit - credit) as text) as net from acc.journal_line
                        group by account_code having sum(debit) <> sum(credit)
                        """)
                        .query((rs, n) -> Map.entry(rs.getString("account_code"), rs.getString("net")))
                        .list()
                        .stream()
                        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue)));
    }

    /** Lý do kỳ tháng 1 chưa khóa được. */
    private String closeJanuary() {
        String january = call(staff, get("/api/fiscal-periods?year=2027"), "accounting.period:read")
                .body()
                .path(0)
                .path("id")
                .asString("");
        Reply seen = call(staff, get("/api/fiscal-periods/" + january), "accounting.period:read");
        return call(
                        staff,
                        withMatch(postJson("/api/fiscal-periods/" + january + "/close", "{}"), seen),
                        "accounting.period:read",
                        "accounting.period:approve")
                .text("detail");
    }

    /** Vùng lương, ngày lễ 01/01 và luồng duyệt hai cấp. */
    private void company() {
        ok(postJson(
                "/api/wage-regions",
                "{\"orgUnitId\":\"" + entity + "\",\"region\":\"I\",\"effectiveFrom\":\"2026-01-01\"}"));
        ok(postJson("/api/holidays", "{\"holidayDate\":\"2027-01-01\",\"name\":\"Tết Dương lịch\"}"));
        AsTenantUser.callAsUser(
                tenant,
                staff,
                () -> flows.create(
                        "PAYROLL",
                        "Bảng lương",
                        null,
                        null,
                        1,
                        true,
                        List.of(roleOf(head, "TPNS"), roleOf(director, "GD"))),
                "platform.role:create",
                "platform.role:read",
                "platform.user:create",
                "platform.user:read",
                "platform.user-role:create",
                "platform.user-role:update",
                "platform.approval-flow:read",
                "platform.approval-flow:create");
    }

    private UUID roleOf(UUID user, String name) {
        UUID role = access.createRole(name, null, Set.of()).role().requireId();
        access.registerUser(user, "Người duyệt " + name);
        access.assignRole(user, role, null, null);
        return role;
    }

    private String component(String code, String appliesTo, String tax) {
        return component(code, "EARNING", appliesTo, tax);
    }

    private String component(String code, String kind, String appliesTo, String tax) {
        String id = ok(postJson(
                        "/api/pay-components",
                        "{\"code\":\"" + code + "\",\"name\":\"" + code + "\",\"kind\":\"" + kind
                                + "\",\"appliesTo\":\"" + appliesTo + "\",\"printOrder\":10}"))
                .text("id");
        Reply version = ok(postJson(
                "/api/pay-components/" + id + "/versions",
                "{\"effectiveFrom\":\"2027-01-01\",\"formula\":\"AMOUNT\",\"taxTreatment\":" + tax + "}"));
        assertThat(call(
                                staff,
                                withMatch(
                                        postJson(
                                                "/api/pay-components/" + id + "/versions/" + version.text("id")
                                                        + "/activate",
                                                "{}"),
                                        version),
                                STAFF)
                        .status())
                .isEqualTo(200);
        return id;
    }

    private String dependent(UUID employee) {
        return ok(postJson(
                        "/api/employees/" + employee + "/dependents",
                        "{\"fullName\":\"Nguyễn Văn Con\",\"relationship\":\"CHILD\",\"taxCode\":\""
                                + (8_000_000_000L + Math.floorMod(employee.getLeastSignificantBits(), 999_999_999L))
                                + "\",\"fromMonth\":\"2027-01-01\"}"))
                .text("id");
    }

    private UUID employee(String code, long wage, @Nullable String costGroup) {
        return tx(() -> insertEmployee(code, wage, costGroup));
    }

    private UUID insertEmployee(String code, long wage, @Nullable String costGroup) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into hr.employee (id, tenant_id, code, full_name, org_unit_id, status, hire_date, cost_group,
                            version, created_at, created_by, updated_at, updated_by)
                        values (:id, :tenant, :code, 'Nhân viên ' || :code, :unit, 'ACTIVE', '2026-01-01', cast(:group as text),
                            0, now(), :user, now(), :user)
                        """)
                .param("id", id)
                .param("tenant", tenant)
                .param("code", code)
                .param("unit", entity)
                .param("group", costGroup)
                .param("user", staff)
                .update();
        jdbc.sql("""
                        insert into hr.contract (id, tenant_id, org_unit_id, doc_date, doc_no, status, retention_class, employee_id, kind,
                            contract_type, effective_from, wage_type, wage, tax_method, social_insurance, health_insurance,
                            unemployment_insurance, version, created_at, created_by, updated_at, updated_by)
                        values (gen_random_uuid(), :tenant, :unit, '2026-01-01', 'HD-' || :code, 'APPROVED', 'R10', :id, 'NEW',
                            'INDEFINITE', '2026-01-01', 'TIME', :wage, 'PROGRESSIVE', true, true, true, 0, now(), :user, now(), :user)
                        """)
                .param("id", id)
                .param("tenant", tenant)
                .param("code", code)
                .param("unit", entity)
                .param("wage", wage)
                .param("user", staff)
                .update();
        return id;
    }

    private void allowance(UUID employee, String component, long amount) {
        tx(() -> jdbc.sql("""
                        insert into hr.contract_component (id, tenant_id, contract_id, component_id, amount, version, created_at,
                            created_by, updated_at, updated_by)
                        select gen_random_uuid(), tenant_id, id, :component, :amount, 0, now(), :user, now(), :user
                        from hr.contract where employee_id = :employee
                        """)
                .param("component", UUID.fromString(component))
                .param("amount", amount)
                .param("employee", employee)
                .param("user", staff)
                .update());
    }

    /** Bảng công đã ghi sổ của tháng 01/2027: làm đủ ngày làm việc tới ngày {@code lastDay}, nghỉ lễ 01/01. */
    private String timesheet(List<UUID> people, int lastDay) {
        return tx(() -> sheet(entity, people, lastDay)).toString();
    }

    private UUID sheet(UUID unit, List<UUID> people, int lastDay) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into hr.timesheet (id, tenant_id, org_unit_id, doc_date, doc_no, status, retention_class, work_month,
                            version, created_at, created_by, updated_at, updated_by)
                        values (:id, :tenant, :unit, '2027-01-31', 'BCC-' || left(cast(:id as text), 8), 'DRAFT', 'R10',
                            '2027-01-01', 0, now(), :user, now(), :user)
                        """)
                .param("id", id)
                .param("tenant", tenant)
                .param("unit", unit)
                .param("user", staff)
                .update();
        jdbc.sql("""
                        insert into hr.timesheet_line (id, tenant_id, timesheet_id, employee_id, work_date, day_type, work_hours,
                            night_hours, overtime_day_hours, overtime_night_hours, leave_type, leave_days, version, created_at,
                            created_by, updated_at, updated_by)
                        select gen_random_uuid(), :tenant, :id, e.id, d.day,
                            case when d.day = date '2027-01-01' then 'HOLIDAY' else 'NORMAL' end,
                            case when d.day = date '2027-01-01' then 0 else 8 end, 0, 0, 0,
                            case when d.day = date '2027-01-01' then 'HOLIDAY' end,
                            case when d.day = date '2027-01-01' then 1 else 0 end, 0, now(), :user, now(), :user
                        from hr.employee e cross join (
                            select cast(g as date) as day
                            from generate_series(timestamp '2027-01-01', timestamp '2027-01-01' + make_interval(days => :last - 1),
                                interval '1 day') g
                            where extract(isodow from g) < 7) d
                        where e.id in (:people)
                        """)
                .param("id", id)
                .param("tenant", tenant)
                .param("people", people)
                .param("last", lastDay)
                .param("user", staff)
                .update();
        jdbc.sql("update hr.timesheet set status = 'POSTED' where id = :id")
                .param("id", id)
                .update();
        return id;
    }

    /** Bảng công nháp của nhà máy cho ngày 30/01 mà bảng công chính bỏ sót. */
    private Reply lateSheet(UUID factory, UUID person) {
        Reply sheet = call(
                staff,
                postJson(
                        "/api/timesheets",
                        "{\"orgUnitId\":\"" + factory
                                + "\",\"workMonth\":\"2027-01-01\",\"docDate\":\"2027-01-31\",\"lines\":[{\"employeeId\":\""
                                + person + "\",\"workDate\":\"2027-01-30\",\"workHours\":8}]}"),
                STAFF);
        assertThat(sheet.status()).as(sheet.body().toString()).isEqualTo(201);
        return new Reply(sheet.status(), sheet.body().path("header"), sheet.etag());
    }

    private UUID factory() {
        return UUID.fromString(send(postJson(
                                "/api/org-units",
                                "{\"code\":\"NM\",\"name\":\"Nhà máy\",\"unitType\":\"FACTORY\",\"parentId\":\""
                                        + entity + "\"}")
                        .with(authentication(TestPrincipals.user(
                                tenant, staff, "masterdata.org-unit:read", "masterdata.org-unit:create"))))
                .text("id"));
    }

    private String entityCode() {
        return tx(() -> jdbc.sql("select code from md.org_unit where id = :id")
                .param("id", entity)
                .query(String.class)
                .single());
    }

    private static String body(UUID unit, String month) {
        return "{\"orgUnitId\":\"" + unit + "\",\"payMonth\":\"" + month + "\",\"payDate\":\"2027-02-28\"}";
    }

    private Reply create() {
        return call(
                staff,
                postJson(
                        BASE,
                        "{\"orgUnitId\":\"" + entity + "\",\"payMonth\":\"2027-01-15\",\"payDate\":\"2027-01-31\"}"),
                STAFF);
    }

    private static String input(UUID employee, String component, String amount) {
        return "{\"employeeId\":\"" + employee + "\",\"componentCode\":\"" + component + "\",\"amount\":\"" + amount
                + "\"}";
    }

    private Reply inputs(Reply payroll, String... inputs) {
        return call(
                staff,
                withMatch(put(path(payroll) + "/inputs"), payroll)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"inputs\":[" + String.join(",", inputs) + "]}"),
                STAFF);
    }

    /** Yêu cầu tính rồi cho worker chạy hết. */
    private Reply calculated(Reply payroll) {
        Reply requested = act(staff, payroll, "calculate", STAFF);
        assertThat(requested.status()).as(requested.body().toString()).isEqualTo(202);
        drain();
        Reply done = reload(payroll);
        assertThat(done.text("calcStatus")).as(done.body().toString()).isEqualTo("DONE");
        return done;
    }

    private void drain() {
        while (processor.processBatch() > 0) {
            // xử lý hết sự kiện đang chờ
        }
    }

    private Reply reload(Reply payroll) {
        return call(staff, get(path(payroll)), STAFF);
    }

    private String issues(Reply payroll) {
        return call(staff, get(path(payroll) + "/issues"), STAFF).body().toString();
    }

    private long lineCount(Reply payroll) {
        long lines = 0;
        for (JsonNode slip :
                call(staff, get(path(payroll) + "/payslips"), STAFF).body().path("items")) {
            lines += call(
                            staff,
                            get(path(payroll) + "/payslips/" + slip.path("id").asString("")),
                            STAFF)
                    .body()
                    .path("lines")
                    .size();
        }
        return lines;
    }

    private long count(String sql) {
        return tx(() -> jdbc.sql(sql).query(Long.class).single());
    }

    private <T> T tx(Supplier<T> action) {
        return Objects.requireNonNull(AsTenantUser.callAsUser(tenant, staff, () -> tx.execute(status -> action.get())));
    }

    private static String pdfText(byte[] body) throws IOException {
        try (PDDocument document = Loader.loadPDF(body)) {
            return new PDFTextStripper().getText(document);
        }
    }

    private static List<List<String>> xlsx(byte[] body) throws IOException {
        try (ReadableWorkbook workbook = new ReadableWorkbook(new ByteArrayInputStream(body))) {
            return workbook.getFirstSheet().read().stream()
                    .map((Row row) -> row.stream()
                            .map(cell -> cell == null ? "" : cell.getRawValue() == null ? "" : cell.getRawValue())
                            .collect(Collectors.toList()))
                    .toList();
        }
    }

    private static String path(Reply payroll) {
        return BASE + "/" + payroll.text("id");
    }

    private Reply act(UUID user, Reply payroll, String action, String... permissions) {
        return call(user, withMatch(postJson(path(payroll) + "/" + action, "{}"), payroll), permissions);
    }

    private static MockHttpServletRequestBuilder withMatch(MockHttpServletRequestBuilder request, Reply seen) {
        return request.header("If-Match", Objects.requireNonNull(seen.etag(), seen.body()::toString));
    }

    private Reply ok(MockHttpServletRequestBuilder request) {
        Reply reply = call(staff, request, STAFF);
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(201);
        return reply;
    }

    private Reply upload(String csv) {
        return upload("PAY_INPUT", csv);
    }

    private Reply upload(String kind, String csv) {
        return call(
                staff,
                post("/api/import-batches")
                        .param("kind", kind)
                        .param("fileName", "nhap.csv")
                        .contentType(MediaType.parseMediaType("text/csv"))
                        .content(csv.getBytes(StandardCharsets.UTF_8)),
                STAFF);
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

    private Reply call(UUID user, MockHttpServletRequestBuilder request, String... permissions) {
        return send(request.with(authentication(TestPrincipals.user(tenant, user, permissions))));
    }

    private byte[] raw(UUID user, MockHttpServletRequestBuilder request, String... permissions) {
        MockHttpServletResponse response =
                perform(request.with(authentication(TestPrincipals.user(tenant, user, permissions))));
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader("Content-Disposition")).contains("attachment");
        return response.getContentAsByteArray();
    }

    private Reply send(MockHttpServletRequestBuilder request) {
        MockHttpServletResponse response = perform(request);
        String body = new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);
        return new Reply(
                response.getStatus(),
                json.readTree(body.startsWith("{") || body.startsWith("[") ? body : "{}"),
                response.getHeader("ETag"));
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request) {
        try {
            return mvc.perform(request).andReturn().getResponse();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
