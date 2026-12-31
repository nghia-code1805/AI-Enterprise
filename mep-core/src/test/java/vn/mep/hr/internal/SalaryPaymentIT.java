package vn.mep.hr.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.YearMonth;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Supplier;
import org.dhatim.fastexcel.reader.ReadableWorkbook;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.PayrollFixtures;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Tạm ứng, đợt chi lương và phiếu chi FIN-SAL (ADR 0059): không ai được trả hai lần, tài khoản nhận không đổi lén giữa chừng, ngày chi đúng tháng đã tính
 * thuế, không nộp quá số phải nộp. Bảng lương ghi thẳng; đường đi đủ từ lúc tính ở {@code PayrollIT}.
 */
@MepWorkerIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class SalaryPaymentIT {

    private static final String ADVANCES = "/api/salary-advances";
    private static final String PAYOUTS = "/api/salary-payouts";
    private static final String PAYMENTS = "/api/payments";
    private static final String ORDERS = "/api/transfer-orders";
    private static final String[] HR = {
        "hr.payroll:read",
        "hr.payroll:update",
        "hr.payroll:export",
        "hr.salary:read",
        "hr.employee-bank-account:read",
        "hr.salary-advance:read",
        "hr.salary-advance:create"
    };
    private static final String[] MAKER = {"finance.payment:read", "finance.payment:create"};
    private static final String[] APPROVER = {
        "finance.payment:read", "finance.payment:approve", "hr.salary-advance:read", "hr.salary-advance:approve"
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
    MutableClock clock;

    private UUID tenant = new UUID(0, 0);
    private UUID entity = new UUID(0, 0);
    private UUID an = new UUID(0, 0);
    private UUID binh = new UUID(0, 0);
    private UUID chi = new UUID(0, 0);
    private UUID payroll = new UUID(0, 0);
    private UUID bank = new UUID(0, 0);
    private UUID cash = new UUID(0, 0);
    private final UUID hrStaff = UUID.randomUUID();
    private final UUID maker = UUID.randomUUID();
    private final UUID approver = UUID.randomUUID();

    /** Bảng lương tháng 01/2027 đã ghi sổ: An 10 triệu và Bình 20 triệu có tài khoản, Chi 5 triệu không có. */
    @BeforeEach
    void company() {
        tenant = TenantFixtures.newTenant();
        entity = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        an = employee("NV01");
        binh = employee("NV02");
        chi = employee("NV03");
        payroll = tx(() -> {
            PayrollFixtures.bankAccount(jdbc, tenant, an, "0011000001");
            PayrollFixtures.bankAccount(jdbc, tenant, binh, "0011000002");
            bank = PayrollFixtures.cashAccount(jdbc, tenant, entity, "BANK", "112");
            cash = PayrollFixtures.cashAccount(jdbc, tenant, entity, "CASH", "111");
            UUID id = PayrollFixtures.payroll(jdbc, tenant, entity, YearMonth.of(2027, 1), "DRAFT", 2, an, binh, chi);
            net(id, an, 10_000_000);
            net(id, binh, 20_000_000);
            net(id, chi, 5_000_000);
            List<String> kinds = List.of(
                    "SOCIAL_INSURANCE", "HEALTH_INSURANCE", "UNEMPLOYMENT_INSURANCE", "UNION_FEE", "INCOME_TAX");
            for (int i = 0; i < kinds.size(); i++) {
                jdbc.sql("""
                                insert into hr.payroll_cost_line (id, tenant_id, payroll_id, line_no, kind, amount, version,
                                    created_at, created_by, updated_at, updated_by)
                                values (gen_random_uuid(), :tenant, :payroll, :no, :kind, 1000000, 0, now(), :payroll, now(),
                                    :payroll)
                                """)
                        .param("tenant", tenant)
                        .param("payroll", id)
                        .param("no", i + 1)
                        .param("kind", kinds.get(i))
                        .update();
            }
            jdbc.sql("update hr.payroll set status = 'POSTED'").update();
            return id;
        });
    }

    @Test
    void everyPersonIsInAtMostOneLivePayout() throws IOException {
        Reply byBank = payout("BANK");
        assertThat(byBank.status()).as(byBank.body().toString()).isEqualTo(201);
        assertThat(byBank.body().path("payout").path("total").asString("")).isEqualTo("30000000");
        assertThat(byBank.body().path("lines")).hasSize(2);
        assertThat(byBank.body().toString()).contains("****0001").doesNotContain("0011000001");
        assertThat(payout("BANK").error()).contains("MEP-HR-PAYOUT-INVALID");
        assertThat(payout("CASH", an).error()).contains("MEP-HR-PAYOUT-INVALID", "employeeIds[0]");
        assertThat(payout("BANK", chi).error()).as("chưa có tài khoản").contains("employeeIds[0]");
        Reply byCash = payout("CASH");
        assertThat(byCash.body().path("payout").path("total").asString("")).isEqualTo("5000000");

        MockHttpServletResponse file = perform(get(PAYOUTS + "/" + id(byBank) + "/payees")
                .with(authentication(TestPrincipals.user(tenant, hrStaff, HR))));
        assertThat(file.getStatus()).isEqualTo(200);
        try (ReadableWorkbook workbook = new ReadableWorkbook(new ByteArrayInputStream(file.getContentAsByteArray()))) {
            assertThat(workbook.getFirstSheet().read().toString()).contains("0011000001", "0011000002", "30000000");
        }
        assertThat(call(
                                hrStaff,
                                get(PAYOUTS + "/" + id(byBank) + "/payees"),
                                "hr.payroll:read",
                                "hr.payroll:export",
                                "hr.salary:read")
                        .status())
                .as("xuất số tài khoản đầy đủ cần quyền xem tài khoản")
                .isEqualTo(403);
        assertThat(call(hrStaff, get(PAYOUTS + "/" + id(byBank)), "hr.payroll:read")
                        .status())
                .isEqualTo(403);
        assertThat(call(hrStaff, get(PAYOUTS + "?payrollId=" + payroll), "hr.payroll:read")
                        .body()
                        .path("items"))
                .hasSize(2);

        Reply cancelled = call(hrStaff, withMatch(postJson(PAYOUTS + "/" + id(byBank) + "/cancel", "{}"), byBank), HR);
        assertThat(cancelled.body().path("payout").path("status").asString("")).isEqualTo("CANCELLED");
        assertThat(payout("BANK", an).status())
                .as("hủy thì người đó chờ trả lại")
                .isEqualTo(201);
    }

    @Test
    void onePayoutIsPaidByOnePaymentEvenWhenTwoAreSubmittedTogether() {
        String payout = id(payout("BANK"));
        assertThat(payment("SALARY", cash, "2027-01-31", "30000000", payable(payout))
                        .error())
                .contains("MEP-FIN-PAYMENT-INVALID", "cashAccountId");
        assertThat(payment("SALARY", bank, "2027-01-31", "29000000", payable(payout))
                        .error())
                .contains("MEP-FIN-PAYMENT-INVALID", "amount");
        assertThat(payment("SALARY_ADVANCE", bank, "2027-01-31", "30000000", payable(payout))
                        .error())
                .contains("payableId");
        Reply first = payment("SALARY", bank, "2027-01-31", "30000000", payable(payout));
        Reply second = payment("SALARY", bank, "2027-01-30", "30000000", payable(payout));
        assertThat(first.status()).as(first.body().toString()).isEqualTo(201);

        ConcurrentLinkedQueue<Reply> drafts = new ConcurrentLinkedQueue<>(List.of(first, second));
        List<Reply> outcomes =
                Concurrency.runTogether(2, Duration.ofSeconds(30), () -> submit(Objects.requireNonNull(drafts.poll())))
                        .stream()
                        .map(outcome -> Objects.requireNonNull(outcome.value()))
                        .toList();
        assertThat(outcomes)
                .extracting(reply -> reply.status() == 200 ? reply.text("status") : reply.text("code"))
                .containsExactlyInAnyOrder("PENDING_APPROVAL", "MEP-HR-PAYABLE-NOT-OPEN");
        Reply waiting = outcomes.stream()
                .filter(reply -> reply.status() == 200)
                .findFirst()
                .orElseThrow();
        Reply loser = waiting.text("id").equals(first.text("id")) ? second : first;

        Reply held = call(hrStaff, get(PAYOUTS + "/" + payout), HR);
        assertThat(held.body().path("payout").path("status").asString("")).isEqualTo("CLAIMED");
        assertThat(call(hrStaff, withMatch(postJson(PAYOUTS + "/" + payout + "/cancel", "{}"), held), HR)
                        .text("code"))
                .isEqualTo("MEP-HR-PAYABLE-NOT-OPEN");
        assertThat(call(maker, get(PAYMENTS + "/payables"), MAKER).body()).isEmpty();

        Reply returned = call(
                approver,
                withMatch(
                        postJson(
                                PAYMENTS + "/" + waiting.text("id") + "/return",
                                "{\"comment\":\"Chọn phiếu còn lại\"}"),
                        waiting),
                APPROVER);
        assertThat(returned.text("status")).as(returned.body().toString()).isEqualTo("DRAFT");
        assertThat(call(maker, get(PAYMENTS + "/payables"), MAKER).body()).hasSize(1);
        Reply approved = approve(submit(loser));
        assertThat(approved.text("status")).as(approved.body().toString()).isEqualTo("APPROVED");
        assertThat(call(hrStaff, get(PAYOUTS + "/" + payout), HR)
                        .body()
                        .path("payout")
                        .path("paidOn")
                        .asString(""))
                .isEqualTo(loser.text("docDate"));
        assertThat(submit(returned).text("code")).isEqualTo("MEP-HR-PAYABLE-NOT-OPEN");
        assertThat(tx(() -> jdbc.sql("select event_type from plt.outbox_event where aggregate_type = 'fin.payment'")
                        .query(String.class)
                        .list()))
                .containsExactly("fin.SalaryPaid");
    }

    @Test
    void aChangedAccountStopsThePaymentBeforeAndDuringApproval() {
        String payout = id(payout("BANK"));
        Reply draft = payment("SALARY", bank, "2027-01-31", "30000000", payable(payout));
        Reply waiting = submit(draft);
        assertThat(call(approver, get(PAYMENTS + "/" + draft.text("id") + "/payable"), APPROVER)
                        .text("changedAccounts"))
                .isEqualTo("0");
        changeAccount(binh, "9999999999");

        assertThat(call(approver, get(PAYMENTS + "/" + draft.text("id") + "/payable"), APPROVER)
                        .text("changedAccounts"))
                .isEqualTo("1");
        assertThat(approve(waiting).text("code")).isEqualTo("MEP-HR-PAYEE-CHANGED");
        Reply returned = call(
                approver,
                withMatch(
                        postJson(PAYMENTS + "/" + draft.text("id") + "/return", "{\"comment\":\"Tài khoản đã đổi\"}"),
                        waiting),
                APPROVER);
        assertThat(submit(returned).text("code")).isEqualTo("MEP-HR-PAYEE-CHANGED");
        Reply open = call(hrStaff, get(PAYOUTS + "/" + payout), HR);
        assertThat(open.body().path("payout").path("status").asString(""))
                .as("trình hỏng thì không giữ đợt chi")
                .isEqualTo("OPEN");
        call(hrStaff, withMatch(postJson(PAYOUTS + "/" + payout + "/cancel", "{}"), open), HR);
        Reply again = payment("SALARY", bank, "2027-01-31", "30000000", payable(id(payout("BANK"))));
        assertThat(approve(submit(again)).text("status")).isEqualTo("APPROVED");
    }

    @Test
    void salaryIsPaidInTheTaxedMonthUnlessItIsTheRemainderWithAReason() {
        String first = id(payout("BANK", an));
        String second = id(payout("BANK", binh));
        String late = ",\"lateReason\":\"Tài khoản của Bình bị khóa tới tháng 2\"";
        assertThat(payment("SALARY", bank, "2027-02-03", "20000000", payable(second) + late)
                        .text("code"))
                .as("chưa chi phần nào trong tháng trả dự kiến")
                .isEqualTo("MEP-FIN-PAYROLL-DATE");
        approve(submit(payment("SALARY", bank, "2027-01-31", "10000000", payable(first))));
        assertThat(payment("SALARY", bank, "2027-02-03", "20000000", payable(second))
                        .error())
                .contains("MEP-FIN-PAYROLL-DATE", "lateReason");
        assertThat(payment("SALARY", bank, "2026-12-31", "20000000", payable(second) + late)
                        .text("code"))
                .isEqualTo("MEP-FIN-PAYROLL-DATE");
        Reply paid = approve(submit(payment("SALARY", bank, "2027-02-03", "20000000", payable(second) + late)));
        assertThat(paid.text("status")).as(paid.body().toString()).isEqualTo("APPROVED");

        Reply seen = call(hrStaff, get(PAYOUTS + "/" + second), HR);
        String line = PAYOUTS + "/" + second + "/lines/"
                + seen.body().path("lines").path(0).path("id").asString("") + "/return";
        assertThat(call(hrStaff, withMatch(postJson(line, returned("2027-02-01")), seen), HR)
                        .text("code"))
                .isEqualTo("MEP-HR-PAYOUT-INVALID");
        Reply marked = call(hrStaff, withMatch(postJson(line, returned("2027-02-04")), seen), HR);
        assertThat(marked.body().path("lines").path(0).path("status").asString(""))
                .as(marked.body().toString())
                .isEqualTo("RETURNED");
        assertThat(call(hrStaff, withMatch(postJson(line, returned("2027-02-04")), seen), HR)
                        .text("code"))
                .isEqualTo("MEP-API-CONFLICT");
        assertThat(payout("CASH", binh).status())
                .as("lập đợt khác cho người bị trả lại")
                .isEqualTo(201);
    }

    @Test
    void thePayrollTransferFileComesFromTheApprovedPayoutAndIsKeptNowhere(CapturedOutput output) throws IOException {
        String payout = id(payout("BANK"));
        Reply payment = approve(submit(payment("SALARY", bank, "2027-01-31", "30000000", payable(payout))));
        String[] treasury = {
            "finance.transfer-order:read",
            "finance.transfer-order:create",
            "finance.transfer-order:export",
            "finance.payment:read"
        };
        Reply order = call(
                maker,
                postJson(
                        ORDERS,
                        "{\"cashAccountId\":\"" + bank + "\",\"orderDate\":\"2027-01-31\",\"paymentIds\":[\""
                                + payment.text("id") + "\"]}"),
                treasury);
        assertThat(order.text("kind")).as(order.body().toString()).isEqualTo("PAYROLL");
        String exports = ORDERS + "/" + order.text("id") + "/exports";
        assertThat(call(maker, withMatch(postJson(exports, "{}"), order), treasury)
                        .status())
                .as("kế toán viên không được xem lương")
                .isEqualTo(403);

        String[] staff = {
            "finance.transfer-order:read",
            "finance.transfer-order:export",
            "hr.payroll:export",
            "hr.salary:read",
            "hr.employee-bank-account:read"
        };
        changeAccount(binh, "9999999999");
        Reply exported = call(hrStaff, withMatch(postJson(exports, "{}"), order), staff);
        assertThat(exported.text("rowCount")).as(exported.body().toString()).isEqualTo("2");
        assertThat(exported.text("total")).isEqualTo("30000000");
        MockHttpServletResponse file = perform(get(exports + "/" + exported.text("id") + "/file")
                .with(authentication(TestPrincipals.user(tenant, hrStaff, staff))));
        try (ReadableWorkbook workbook = new ReadableWorkbook(new ByteArrayInputStream(file.getContentAsByteArray()))) {
            assertThat(workbook.getFirstSheet().read().toString())
                    .as("theo bản chụp lúc duyệt")
                    .contains("0011000001", "0011000002", "10000000", "20000000", "PC-2027-000001 LCT-2027-000001")
                    .doesNotContain("9999999999");
        }

        assertThat(output.getAll()).doesNotContain("0011000001", "0011000002");
        assertThat(tx(() -> jdbc.sql("select count(*) from plt.idempotency_record where convert_from(response_body,"
                                + " 'UTF8') like '%0011000001%'")
                        .query(Long.class)
                        .single()))
                .isZero();
        assertThat(tx(() -> jdbc.sql("select count(*) from plt.audit_log where entity_type like 'fin.transfer%'"
                                + " and to_jsonb(audit_log)::text like '%0011000001%'")
                        .query(Long.class)
                        .single()))
                .isZero();

        Reply seen = call(hrStaff, get(PAYOUTS + "/" + payout), HR);
        String line = PAYOUTS + "/" + payout + "/lines/"
                + seen.body().path("lines").path(0).path("id").asString("") + "/return";
        assertThat(call(hrStaff, withMatch(postJson(line, returned("2027-02-01")), seen), HR)
                        .status())
                .isEqualTo(200);
        Reply again = call(maker, get(ORDERS + "/" + order.text("id")), treasury);
        assertThat(call(hrStaff, withMatch(postJson(exports, "{}"), again), staff)
                        .text("code"))
                .as("một người đã bị trả lại tiền thì danh sách không còn bằng phiếu")
                .isEqualTo("MEP-FIN-TRANSFER-ORDER-STALE");
    }

    @Test
    void contributionsNeverExceedWhatThePayrollOwes() {
        assertThat(payment("INCOME_TAX", bank, "2027-02-15", "1000001", contribution(0, 1_000_001))
                        .error())
                .contains("MEP-FIN-PAYMENT-INVALID", "contribution");
        assertThat(payment("INCOME_TAX", bank, "2027-02-15", "900000", contribution(0, 800_000))
                        .error())
                .contains("MEP-API-VALIDATION", "amount");
        assertThat(payment("INSURANCE", bank, "2027-02-15", "4500000", contribution(1_000_000, 500_000))
                        .error())
                .as("bảo hiểm và thuế là hai phiếu")
                .contains("MEP-API-VALIDATION");
        Reply insurance = payment("INSURANCE", bank, "2027-02-15", "4000000", contribution(1_000_000, 0));
        assertThat(insurance.status()).as(insurance.body().toString()).isEqualTo(201);
        Reply first = submit(payment("INCOME_TAX", bank, "2027-02-15", "600000", contribution(0, 600_000)));
        Reply second = submit(payment("INCOME_TAX", bank, "2027-02-16", "600000", contribution(0, 600_000)));
        assertThat(approve(first).text("status")).isEqualTo("APPROVED");
        assertThat(approve(second).text("code")).isEqualTo("MEP-FIN-PAYMENT-INVALID");
        assertThat(call(maker, get(PAYMENTS + "/contributions-due?orgUnitId=" + entity + "&month=2027-01-20"), MAKER)
                        .text("incomeTax"))
                .isEqualTo("400000");
        UUID branch = TenantFixtures.newBranch(tenant, entity);
        assertThat(call(maker, get(PAYMENTS + "/contributions-due?orgUnitId=" + branch + "&month=2027-01-20"), MAKER)
                        .text("incomeTax"))
                .as("quỹ ở chi nhánh vẫn ra số của pháp nhân")
                .isEqualTo("400000");
    }

    @Test
    void anAdvanceIsApprovedByAnotherPersonAndHidesTheAmounts() {
        String wrong = "[{\"employeeId\":\"" + UUID.randomUUID() + "\",\"amount\":\"1000000\"},{\"employeeId\":\"" + an
                + "\",\"amount\":\"0\"}]";
        assertThat(advance(wrong).error()).contains("MEP-HR-ADVANCE-INVALID", "lines[0].employeeId", "lines[1].amount");
        assertThat(submitAdvance(advance("[{\"employeeId\":\"" + chi + "\",\"amount\":\"1000000\"}]"))
                        .error())
                .as("chuyển khoản mà chưa có tài khoản")
                .contains("MEP-HR-ADVANCE-INVALID", "lines[0].employeeId");
        Reply draft = advance("[{\"employeeId\":\"" + an + "\",\"amount\":\"1000000\"}]");
        Reply changed = call(
                hrStaff,
                withMatch(put(ADVANCES + "/" + draft.text("id")), draft)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(advanceBody("[{\"employeeId\":\"" + an + "\",\"amount\":\"3000000\"}]")),
                HR);
        assertThat(changed.text("total")).as(changed.body().toString()).isEqualTo("3000000");
        Reply waiting = submitAdvance(changed);
        String approve = ADVANCES + "/" + draft.text("id") + "/approve";
        assertThat(call(hrStaff, withMatch(postJson(approve, "{}"), waiting), APPROVER)
                        .text("code"))
                .isEqualTo("MEP-PLT-SELF-APPROVAL");
        assertThat(payment("SALARY_ADVANCE", bank, "2027-01-15", "3000000", payable(draft.text("id")))
                        .error())
                .as("chưa duyệt thì chưa chi được")
                .contains("payableId");
        Reply approved = call(approver, withMatch(postJson(approve, "{}"), waiting), APPROVER);
        assertThat(approved.text("status")).isEqualTo("APPROVED");
        assertThat(approved.body().path("lines").path(0).path("amount").isNull())
                .as("không có quyền xem lương thì chỉ thấy số tổng")
                .isTrue();

        Reply paying = submit(payment("SALARY_ADVANCE", bank, "2027-01-15", "3000000", payable(draft.text("id"))));
        assertThat(paying.text("status")).as(paying.body().toString()).isEqualTo("PENDING_APPROVAL");
        changeAccount(an, "7777777777");
        assertThat(approve(paying).text("code")).isEqualTo("MEP-HR-PAYEE-CHANGED");
        Reply returned = call(
                approver,
                withMatch(
                        postJson(PAYMENTS + "/" + paying.text("id") + "/return", "{\"comment\":\"Tài khoản đã đổi\"}"),
                        paying),
                APPROVER);
        Reply again = submit(returned);
        Reply paid = approve(again);
        assertThat(paid.text("status"))
                .as("trình lại thì chụp tài khoản mới, người đã trả về duyệt được: " + paid.body())
                .isEqualTo("APPROVED");
    }

    @Test
    void theKindOfAPaymentIsFixedAndItsFieldsDoNotMix() {
        String payout = id(payout("BANK"));
        Reply draft = payment("SALARY", bank, "2027-01-31", "30000000", payable(payout));
        Reply changed = call(
                maker,
                withMatch(put(PAYMENTS + "/" + draft.text("id")), draft)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(paymentBody("INCOME_TAX", bank, "2027-02-15", "1000000", contribution(0, 1_000_000))),
                MAKER);
        assertThat(changed.error()).contains("MEP-FIN-PAYMENT-INVALID", "kind");
        assertThat(payment("SUPPLIER", bank, "2027-01-31", "30000000", payable(payout))
                        .error())
                .contains("MEP-API-VALIDATION", "supplierId");
        assertThat(payment(
                                "SALARY",
                                bank,
                                "2027-01-31",
                                "30000000",
                                payable(payout) + ",\"supplierId\":\"" + UUID.randomUUID() + "\"")
                        .error())
                .contains("MEP-API-VALIDATION", "supplierId");
    }

    @Test
    void otherTenantsAndTheReportingRoleSeeNothing() {
        String payout = id(payout("BANK"));
        String advance = advance("[{\"employeeId\":\"" + an + "\",\"amount\":\"1000000\"}]")
                .text("id");
        approve(submit(payment("INCOME_TAX", bank, "2027-02-15", "1000000", contribution(0, 1_000_000))));
        UUID other = TenantFixtures.newTenant();
        for (String path : List.of(PAYOUTS + "/" + payout, ADVANCES + "/" + advance)) {
            assertThat(send(get(path).with(authentication(TestPrincipals.user(other, hrStaff, HR))))
                            .status())
                    .isEqualTo(404);
        }
        for (String table : List.of(
                "salary_advance",
                "salary_advance_line",
                "salary_payout",
                "salary_payout_line",
                "contribution_payment")) {
            assertThat(AsTenantUser.count("mep_app", tenant, "select count(*) from hr." + table))
                    .isPositive();
            assertThat(AsTenantUser.count("mep_app", other, "select count(*) from hr." + table))
                    .isZero();
            assertThat(AsTenantUser.sqlState("mep_readonly", tenant, "select * from hr." + table))
                    .isEqualTo("42501");
        }
        assertThat(AsTenantUser.sqlState("mep_app", tenant, "update hr.contribution_payment set income_tax = 0"))
                .as("số đã nộp chỉ thêm")
                .isNotNull();
    }

    private UUID employee(String code) {
        UUID id = UUID.randomUUID();
        tx(() -> jdbc.sql("""
                        insert into hr.employee (id, tenant_id, code, full_name, org_unit_id, status, hire_date, version, created_at,
                            created_by, updated_at, updated_by)
                        values (:id, :tenant, :code, 'Nhân viên ' || :code, :unit, 'ACTIVE', '2026-01-01', 0, now(), :id, now(), :id)
                        """)
                .param("id", id)
                .param("tenant", tenant)
                .param("code", code)
                .param("unit", entity)
                .update());
        return id;
    }

    private void net(UUID payrollId, UUID employee, long net) {
        jdbc.sql(
                        "update hr.payslip set net = :net, gross = :net where payroll_id = :payroll and employee_id = :employee")
                .param("net", net)
                .param("payroll", payrollId)
                .param("employee", employee)
                .update();
    }

    private void changeAccount(UUID employee, String accountNo) {
        tx(() -> jdbc.sql("""
                        update hr.employee_bank_account set account_no = :no, details_changed_at = :at where employee_id = :employee
                        """)
                .param("no", accountNo)
                .param("at", Timestamp.from(clock.instant()))
                .param("employee", employee)
                .update());
    }

    private Reply payout(String method, UUID... employees) {
        String chosen = employees.length == 0
                ? ""
                : ",\"employeeIds\":["
                        + String.join(
                                ",",
                                List.of(employees).stream()
                                        .map(id -> "\"" + id + "\"")
                                        .toList())
                        + "]";
        return call(
                hrStaff,
                postJson(PAYOUTS, "{\"payrollId\":\"" + payroll + "\",\"method\":\"" + method + "\"" + chosen + "}"),
                HR);
    }

    private static String id(Reply payout) {
        String id = payout.body().path("payout").path("id").asString("");
        assertThat(id).as(payout.body().toString()).isNotEmpty();
        return id;
    }

    private static String returned(String date) {
        return "{\"returnedOn\":\"" + date + "\",\"reason\":\"Ngân hàng báo tài khoản đã đóng\"}";
    }

    private static String payable(String id) {
        return "\"payableId\":\"" + id + "\"";
    }

    /** Bốn số bảo hiểm và KPCĐ bằng nhau, và số thuế. */
    private static String contribution(long each, long tax) {
        return "\"contribution\":{\"month\":\"2027-01-01\",\"socialInsurance\":\"" + each + "\",\"healthInsurance\":\""
                + each
                + "\",\"unemploymentInsurance\":\"" + each + "\",\"unionFee\":\"" + each + "\",\"incomeTax\":\"" + tax
                + "\"}";
    }

    private String paymentBody(String kind, UUID cashAccount, String date, String amount, String detail) {
        return "{\"orgUnitId\":\"" + entity + "\",\"docDate\":\"" + date + "\",\"cashAccountId\":\"" + cashAccount
                + "\",\"kind\":\"" + kind + "\",\"payeeName\":\"Người lao động\",\"amount\":\"" + amount
                + "\",\"description\":\"Chi lương\",\"lines\":[]," + detail + "}";
    }

    private Reply payment(String kind, UUID cashAccount, String date, String amount, String detail) {
        return call(maker, postJson(PAYMENTS, paymentBody(kind, cashAccount, date, amount, detail)), MAKER);
    }

    private Reply submit(Reply payment) {
        assertThat(payment.text("id")).as(payment.body().toString()).isNotEmpty();
        return call(maker, postJson(PAYMENTS + "/" + payment.text("id") + "/submit", "{}"), MAKER);
    }

    private Reply approve(Reply payment) {
        assertThat(payment.text("id")).as(payment.body().toString()).isNotEmpty();
        return call(
                approver,
                withMatch(postJson(PAYMENTS + "/" + payment.text("id") + "/approve", "{}"), payment),
                APPROVER);
    }

    private String advanceBody(String lines) {
        return "{\"orgUnitId\":\"" + entity + "\",\"docDate\":\"2027-01-10\",\"method\":\"BANK\",\"lines\":" + lines
                + "}";
    }

    private Reply advance(String lines) {
        return call(hrStaff, postJson(ADVANCES, advanceBody(lines)), HR);
    }

    private Reply submitAdvance(Reply advance) {
        return call(hrStaff, postJson(ADVANCES + "/" + advance.text("id") + "/submit", "{}"), HR);
    }

    private <T> T tx(Supplier<T> action) {
        return Objects.requireNonNull(
                AsTenantUser.callAsUser(tenant, hrStaff, () -> tx.execute(status -> action.get())));
    }

    private static MockHttpServletRequestBuilder withMatch(MockHttpServletRequestBuilder request, Reply seen) {
        return request.header("If-Match", Objects.requireNonNull(seen.etag(), seen.body()::toString));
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
