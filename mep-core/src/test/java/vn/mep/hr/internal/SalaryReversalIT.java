package vn.mep.hr.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Supplier;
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
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.LedgerPosting;
import vn.mep.accounting.internal.gl.LedgerSource;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.TenantInitializer;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.PayrollFixtures;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Đảo phiếu chi lương, tạm ứng, bảo hiểm; phiếu thu hoàn lương; hủy tạm ứng (ADR 0067). Tình huống 4, 5, 7 so từng số với
 * {@code docs/phases/bo-sung/data/README.md}: đỏ thì xem lại phép tính của chương trình, không sửa số. Tình huống 6 cần bảng lương tính thật nên ở
 * {@code PayrollIT}. Bảng lương ở đây ghi thẳng.
 */
@MepWorkerIntegrationTest
class SalaryReversalIT {

    private static final String PAYMENTS = "/api/payments";
    private static final String RECEIPTS = "/api/receipts";
    private static final String PAYOUTS = "/api/salary-payouts";
    private static final String ADVANCES = "/api/salary-advances";
    private static final String STATEMENTS = "/api/bank-statements";
    private static final String NOT_REVERSIBLE = "MEP-FIN-NOT-REVERSIBLE";
    private static final String[] HR = {
        "hr.payroll:read",
        "hr.payroll:update",
        "hr.payroll:create",
        "hr.salary:read",
        "hr.salary-advance:read",
        "hr.salary-advance:create"
    };
    private static final String[] MAKER = {
        "finance.payment:read",
        "finance.payment:create",
        "finance.receipt:read",
        "finance.receipt:create",
        "finance.bank-statement:read",
        "finance.bank-statement:create",
        "finance.bank-statement:update",
        "accounting.payroll-reconciliation:read"
    };
    private static final String[] APPROVER = {
        "finance.payment:read",
        "finance.payment:approve",
        "finance.receipt:read",
        "finance.receipt:approve",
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
    GeneralLedger ledger;

    @Autowired
    FiscalPeriodService periods;

    @Autowired
    PayrollPayments payrollPayments;

    @Autowired
    List<TenantInitializer> initializers;

    private UUID tenant = new UUID(0, 0);
    private UUID entity = new UUID(0, 0);
    private UUID p1 = new UUID(0, 0);
    private UUID p2 = new UUID(0, 0);
    private UUID p3 = new UUID(0, 0);
    private UUID bank = new UUID(0, 0);
    private UUID cash = new UUID(0, 0);
    private final UUID hrStaff = UUID.randomUUID();
    private final UUID maker = UUID.randomUUID();
    private final UUID approver = UUID.randomUUID();

    @BeforeEach
    void company() {
        tenant = TenantFixtures.newTenant();
        entity = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        p1 = employee("P1");
        p2 = employee("P2");
        p3 = employee("P3");
        tx(() -> {
            PayrollFixtures.bankAccount(jdbc, tenant, p1, "0011000001");
            PayrollFixtures.bankAccount(jdbc, tenant, p2, "0011000002");
            PayrollFixtures.bankAccount(jdbc, tenant, p3, "0011000003");
            bank = PayrollFixtures.cashAccount(jdbc, tenant, entity, "BANK", "112");
            cash = PayrollFixtures.cashAccount(jdbc, tenant, entity, "CASH", "111");
            return true;
        });
        AsTenantUser.callAsUser(
                tenant,
                maker,
                () -> {
                    periods.openYear(2027);
                    tx.executeWithoutResult(status -> initializers.forEach(TenantInitializer::initializeCurrentTenant));
                    return true;
                },
                "accounting.period:create");
    }

    // ---- Tình huống tính tay

    @Test
    void aReturnedSalaryIsReceivedBackAndPaidAgain() {
        String payroll = januaryWages();
        assertPayable("2027-01-31", "30000000", "30000000");
        String payout = payout(payroll);
        Reply paid = posted(PAYMENTS, payment("SALARY", bank, "2027-02-05", "30000000", payable(payout)));
        assertPayable("2027-02-05", "0", "0");

        String line = markReturned(payout, p2, "2027-02-07");
        assertPayable("2027-02-07", "0", "12000000");
        Reply waiting = call(maker, get(RECEIPTS + "/salary-returns"), MAKER);
        assertThat(waiting.body()).hasSize(1);
        assertThat(waiting.body().path(0).path("payoutLineId").asString("")).isEqualTo(line);
        assertThat(waiting.body().path(0).path("accountSuffix").asString("")).isEqualTo("0002");
        assertThat(waiting.body().toString())
                .as("kế toán không thấy đó là lương của ai")
                .doesNotContain(p2.toString(), "Nhân viên", "0011000002");
        Reply receipt = posted(RECEIPTS, salaryReceipt(bank, "2027-02-08", "12000000", line));
        assertThat(entry("FIN-SAL-RET")).containsExactlyInAnyOrder("112 12000000", "334 -12000000");
        assertThat(call(maker, get(RECEIPTS + "/salary-returns"), MAKER).body()).isEmpty();
        assertThat(receipt.body()
                        .path("salaryLines")
                        .path(0)
                        .path("accountSuffix")
                        .asString(""))
                .isEqualTo("0002");
        assertPayable("2027-02-07", "0", "12000000");
        assertPayable("2027-02-08", "12000000", "12000000");

        Reply again = posted(PAYMENTS, payment("SALARY", bank, "2027-02-10", "12000000", payable(payout(payroll))));
        assertPayable("2027-02-10", "0", "0");

        String statement = statement(
                "SK-02",
                "30000000",
                "0",
                line("2027-02-05", "OUT", "30000000", "Chi luong " + paid.text("docNo"), "R1"),
                line("2027-02-08", "IN", "12000000", "Hoan tra " + receipt.text("docNo"), "R2"),
                line("2027-02-10", "OUT", "12000000", "Chi luong " + again.text("docNo"), "R3"));
        Reply matched = call(maker, postJson(STATEMENTS + "/" + statement + "/auto-match", "{}"), MAKER);
        assertThat(matched.text("matched")).as(matched.body().toString()).isEqualTo("3");
    }

    @Test
    void reversingTheWholeSalaryPaymentMakesEveryonePayableAgain() {
        String payroll = januaryWages();
        String payout = payout(payroll);
        Reply paid = posted(PAYMENTS, payment("SALARY", bank, "2027-02-05", "30000000", payable(payout)));
        Reply reversal = reversed(PAYMENTS, paid, "2027-02-06");
        assertThat(entry("FIN-PAY-REV")).containsExactlyInAnyOrder("334 -30000000", "112 30000000");
        assertPayable("2027-02-06", "30000000", "30000000");
        assertPayable("2027-02-05", "0", "0");

        Reply seen = call(hrStaff, get(PAYOUTS + "/" + payout), HR);
        assertThat(seen.body().path("payout").path("paidOn").asString("")).isEqualTo("2027-02-05");
        assertThat(seen.body().path("lines")).hasSize(3).allSatisfy(line -> {
            assertThat(line.path("status").asString("")).isEqualTo("RETURNED");
            assertThat(line.path("returnedOn").asString("")).isEqualTo("2027-02-06");
            assertThat(line.path("returnDocId").asString("")).isEqualTo(reversal.text("id"));
            assertThat(line.path("awaitsReceipt").asBoolean(true)).isFalse();
        });
        assertThat(call(maker, get(RECEIPTS + "/salary-returns"), MAKER).body())
                .as("cả phiếu đã đảo thì không cần phiếu thu")
                .isEmpty();

        String statement = statement(
                "SK-03",
                "30000000",
                "30000000",
                line("2027-02-05", "OUT", "30000000", "Chi luong " + paid.text("docNo"), "R1"),
                line("2027-02-06", "IN", "10000000", "Hoan tra " + paid.text("docNo"), "R2"),
                line("2027-02-06", "IN", "12000000", "Hoan tra " + paid.text("docNo"), "R3"),
                line("2027-02-06", "IN", "8000000", "Hoan tra " + paid.text("docNo"), "R4"));
        Reply matched = call(maker, postJson(STATEMENTS + "/" + statement + "/auto-match", "{}"), MAKER);
        assertThat(matched.text("matched")).as(matched.body().toString()).isEqualTo("4");

        posted(PAYMENTS, payment("SALARY", bank, "2027-02-09", "30000000", payable(payout(payroll))));
        assertPayable("2027-02-09", "0", "0");
        assertPayable("2027-02-06", "30000000", "30000000");
    }

    @Test
    void reversingAnInsurancePaymentRaisesWhatIsStillOwed() {
        payroll(
                Map.of(p1, 17_900_000L),
                Map.of(
                        "WAGE", 20_000_000L,
                        "EMPLOYER_COST", 4_300_000L,
                        "SOCIAL_INSURANCE", 5_100_000L,
                        "HEALTH_INSURANCE", 900_000L,
                        "UNEMPLOYMENT_INSURANCE", 400_000L));
        accrue("6421 24300000", "334 -17900000", "3383 -5100000", "3384 -900000", "3386 -400000");
        assertInsurance("2027-01-31", "5100000", "900000", "400000");
        Reply paid = posted(PAYMENTS, insurance("2027-02-20", 6_400_000));
        assertInsurance("2027-02-20", "0", "0", "0");

        reversed(PAYMENTS, paid, "2027-02-25");
        assertInsurance("2027-02-25", "5100000", "900000", "400000");
        assertInsurance("2027-02-20", "0", "0", "0");
        assertThat(due().toString()).contains("5100000", "900000", "400000");
        assertThat(insurance("2027-02-26", 6_400_001).text("code")).isEqualTo("MEP-FIN-PAYMENT-INVALID");
        posted(PAYMENTS, insurance("2027-02-26", 6_400_000));
        assertInsurance("2027-02-26", "0", "0", "0");
    }

    // ---- Điều kiện

    @Test
    void aPayoutWithOnePersonReturnedIsNotReversedAsAWhole() {
        String payout = payout(januaryWages());
        Reply paid = posted(PAYMENTS, payment("SALARY", bank, "2027-02-05", "30000000", payable(payout)));
        Reply draft = reverse(PAYMENTS, paid, "2027-02-06");
        assertThat(draft.status()).as(draft.body().toString()).isEqualTo(201);
        Reply submitted = submit(PAYMENTS, draft);
        markReturned(payout, p2, "2027-02-07");
        Reply refused = approve(PAYMENTS, submitted);
        assertThat(refused.text("code")).as("kiểm lại lúc duyệt").isEqualTo(NOT_REVERSIBLE);
        assertThat(refused.text("detail")).contains("phiếu thu hoàn lương");
        Reply seen = call(hrStaff, get(PAYOUTS + "/" + payout), HR);
        assertThat(seen.body().path("lines").toString()).contains("ACTIVE");
    }

    @Test
    void aSalaryReceiptMustMatchTheReturnsItTakesAndHoldsThemWhileWaiting() {
        String payout = payout(januaryWages());
        posted(PAYMENTS, payment("SALARY", bank, "2027-02-05", "30000000", payable(payout)));
        String second = markReturned(payout, p2, "2027-02-07");
        String third = markReturned(payout, p3, "2027-02-07");

        assertThat(salaryReceipt(bank, "2027-02-08", "12000000", second, third).error())
                .contains("MEP-FIN-RECEIPT-INVALID", "amount");
        assertThat(salaryReceipt(bank, "2027-02-06", "12000000", second).error())
                .contains("MEP-FIN-RECEIPT-INVALID", "docDate");
        assertThat(salaryReceipt(cash, "2027-02-08", "12000000", second).error())
                .contains("MEP-FIN-REFERENCE-INVALID", "cashAccountId");
        assertThat(salaryReceipt(
                                bank,
                                "2027-02-08",
                                "12000000",
                                UUID.randomUUID().toString())
                        .error())
                .contains("MEP-FIN-RECEIPT-INVALID", "salaryReturnIds[0]");
        assertThat(salaryReceipt(bank, "2027-02-08", "24000000", second, second).error())
                .contains("MEP-API-VALIDATION", "salaryReturnIds");
        assertThat(call(maker, postJson(RECEIPTS, receiptBody(bank, "2027-02-08", "12000000", "")), MAKER)
                        .error())
                .as("phiếu thu tiền khách hàng vẫn cần khách hàng")
                .contains("MEP-API-VALIDATION", "customerId");

        ConcurrentLinkedQueue<Reply> drafts = new ConcurrentLinkedQueue<>(List.of(
                salaryReceipt(bank, "2027-02-08", "12000000", second),
                salaryReceipt(bank, "2027-02-09", "12000000", second)));
        List<Reply> outcomes = Concurrency.runTogether(
                        2, Duration.ofSeconds(30), () -> submit(RECEIPTS, Objects.requireNonNull(drafts.poll())))
                .stream()
                .map(outcome -> Objects.requireNonNull(outcome.value()))
                .toList();
        assertThat(outcomes)
                .extracting(reply -> reply.status() == 200 ? reply.text("status") : reply.text("code"))
                .containsExactlyInAnyOrder("PENDING_APPROVAL", "MEP-HR-PAYABLE-NOT-OPEN");
        Reply held = outcomes.stream()
                .filter(reply -> reply.status() == 200)
                .findFirst()
                .orElseThrow();
        assertThat(openReturns()).containsExactly(third);
        Reply returned = call(
                approver,
                withMatch(postJson(RECEIPTS + "/" + held.text("id") + "/return", "{\"comment\":\"Chờ sao kê\"}"), held),
                APPROVER);
        assertThat(returned.text("status")).isEqualTo("DRAFT");
        assertThat(openReturns()).containsExactlyInAnyOrder(second, third);

        Reply receipt = posted(RECEIPTS, salaryReceipt(bank, "2027-02-10", "20000000", second, third));
        assertPayable("2027-02-10", "20000000", "20000000");
        reversed(RECEIPTS, receipt, "2027-02-11");
        assertThat(openReturns()).as("đảo phiếu thu thì chờ thu lại").containsExactlyInAnyOrder(second, third);
        assertThat(balance("334", "2027-02-11")).isEqualTo("0");
    }

    @Test
    void aDraftSalaryReceiptIsEditedAndDeletedButKeepsItsKind() {
        String payout = payout(januaryWages());
        posted(PAYMENTS, payment("SALARY", bank, "2027-02-05", "30000000", payable(payout)));
        String second = markReturned(payout, p2, "2027-02-07");
        String third = markReturned(payout, p3, "2027-02-07");
        Reply draft = salaryReceipt(bank, "2027-02-08", "20000000", second, third);
        assertThat(draft.body().path("salaryLines")).hasSize(2);
        assertThat(draft.body().path("customerId").isNull()).isTrue();
        assertThat(draft.text("unallocatedAmount")).isEqualTo("0");

        Reply edited = edit(
                draft,
                receiptBody(
                        bank,
                        "2027-02-08",
                        "8000000",
                        ",\"kind\":\"SALARY_RETURN\",\"salaryReturnIds\":[\"" + third + "\"]"));
        assertThat(edited.status()).as(edited.body().toString()).isEqualTo(200);
        assertThat(edited.body().path("salaryLines")).hasSize(1);
        assertThat(edited.body()
                        .path("salaryLines")
                        .path(0)
                        .path("payoutLineId")
                        .asString(""))
                .isEqualTo(third);
        assertThat(edit(edited, receiptBody(bank, "2027-02-08", "8000000", "")).error())
                .contains("MEP-API-VALIDATION", "kind");
        assertThat(call(maker, withMatch(delete(RECEIPTS + "/" + draft.text("id")), edited), MAKER)
                        .status())
                .isEqualTo(204);
        assertThat(openReturns()).containsExactlyInAnyOrder(second, third);
    }

    private Reply edit(Reply seen, String body) {
        return call(
                maker,
                withMatch(put(RECEIPTS + "/" + seen.text("id")), seen)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body),
                MAKER);
    }

    @Test
    void aPayrollIsReversibleOnceItsPaymentsAreReversed() {
        String payroll = payroll(Map.of(p1, 9_000_000L), Map.of("WAGE", 10_000_000L, "INCOME_TAX", 1_000_000L));
        accrue("6421 10000000", "334 -9000000", "3335 -1000000");
        Reply salary = posted(PAYMENTS, payment("SALARY", bank, "2027-02-05", "9000000", payable(payout(payroll))));
        Reply tax = posted(
                PAYMENTS, payment("INCOME_TAX", bank, "2027-02-05", "1000000", contribution(0, 0, 0, 1_000_000)));
        assertThat(requireUnpaid(payroll)).contains("đợt chi");
        reversed(PAYMENTS, salary, "2027-02-06");
        assertThat(requireUnpaid(payroll)).contains("thuế");
        reversed(PAYMENTS, tax, "2027-02-06");
        assertThat(requireUnpaid(payroll)).isEmpty();
    }

    @Test
    void anApprovedAdvanceIsCancelledOnlyWhileNobodyHoldsIt() {
        Reply approved = approvedAdvance();
        String cancel = ADVANCES + "/" + approved.text("id") + "/cancel";
        String reason = "{\"reason\":\"Người lao động không cần ứng nữa\"}";
        assertThat(call(hrStaff, withMatch(postJson(cancel, reason), approved), HR)
                        .status())
                .as("cần quyền duyệt tạm ứng")
                .isEqualTo(403);
        assertThat(call(approver, withMatch(postJson(cancel, "{\"reason\":\"ngắn\"}"), approved), APPROVER)
                        .error())
                .contains("MEP-API-VALIDATION", "reason");
        Reply waiting = submit(
                PAYMENTS, payment("SALARY_ADVANCE", bank, "2027-01-15", "5000000", payable(approved.text("id"))));
        Reply seen = call(hrStaff, get(ADVANCES + "/" + approved.text("id")), HR);
        assertThat(call(approver, withMatch(postJson(cancel, reason), seen), APPROVER)
                        .text("code"))
                .isEqualTo("MEP-HR-PAYABLE-NOT-OPEN");
        call(
                approver,
                withMatch(
                        postJson(PAYMENTS + "/" + waiting.text("id") + "/return", "{\"comment\":\"Không chi nữa\"}"),
                        waiting),
                APPROVER);
        seen = call(hrStaff, get(ADVANCES + "/" + approved.text("id")), HR);
        Reply cancelled = call(approver, withMatch(postJson(cancel, reason), seen), APPROVER);
        assertThat(cancelled.status()).as(cancelled.body().toString()).isEqualTo(200);
        assertThat(cancelled.text("docNo")).isEqualTo(approved.text("docNo"));
        assertThat(cancelled.text("cancelledOn")).isNotEmpty();
        assertThat(call(maker, get(PAYMENTS + "/payables"), MAKER).body()).isEmpty();
        assertThat(payment("SALARY_ADVANCE", bank, "2027-01-16", "5000000", payable(approved.text("id")))
                        .error())
                .contains("payableId");
        assertThat(call(approver, withMatch(postJson(cancel, reason), cancelled), APPROVER)
                        .text("code"))
                .isEqualTo("MEP-HR-PAYABLE-NOT-OPEN");
    }

    @Test
    void otherTenantsAndTheReportingRoleSeeNothing() {
        String payout = payout(januaryWages());
        posted(PAYMENTS, payment("SALARY", bank, "2027-02-05", "30000000", payable(payout)));
        String line = markReturned(payout, p2, "2027-02-07");
        posted(RECEIPTS, salaryReceipt(bank, "2027-02-08", "12000000", line));
        assertThat(tx(() -> jdbc.sql("select count(*) from fin.receipt_salary_line")
                        .query(Long.class)
                        .single()))
                .isEqualTo(1);
        Long seen = AsTenantUser.callAsUser(
                TenantFixtures.newTenant(),
                maker,
                () -> tx.execute(status -> jdbc.sql("select count(*) from fin.receipt_salary_line")
                        .query(Long.class)
                        .single()));
        assertThat(seen).isEqualTo(0L);
        assertThat(tx(() -> jdbc.sql("select has_table_privilege('mep_readonly', 'fin.receipt_salary_line', 'select')")
                        .query(Boolean.class)
                        .single()))
                .isFalse();
    }

    // ---- Dữ liệu

    /** Bảng lương tháng 1: P1 10 triệu, P2 12 triệu, P3 8 triệu; sổ cái đã có 334. */
    private String januaryWages() {
        String payroll = payroll(Map.of(p1, 10_000_000L, p2, 12_000_000L, p3, 8_000_000L), Map.of("WAGE", 30_000_000L));
        accrue("6421 30000000", "334 -30000000");
        return payroll;
    }

    private String payroll(Map<UUID, Long> nets, Map<String, Long> costs) {
        return tx(() -> {
                    UUID id = PayrollFixtures.payroll(
                            jdbc,
                            tenant,
                            entity,
                            YearMonth.of(2027, 1),
                            "DRAFT",
                            2,
                            nets.keySet().toArray(UUID[]::new));
                    jdbc.sql("update hr.payroll set pay_date = '2027-02-05' where id = :id")
                            .param("id", id)
                            .update();
                    nets.forEach((person, net) -> jdbc.sql("""
                                    update hr.payslip set net = :net, gross = :net where payroll_id = :payroll and employee_id = :person
                                    """)
                            .param("net", net)
                            .param("payroll", id)
                            .param("person", person)
                            .update());
                    List<String> kinds = new ArrayList<>(costs.keySet());
                    for (String kind : kinds) {
                        jdbc.sql("""
                                        insert into hr.payroll_cost_line (id, tenant_id, payroll_id, line_no, kind, account_code,
                                            org_unit_id, amount, version,
                                            created_at, created_by, updated_at, updated_by)
                                        values (gen_random_uuid(), :tenant, :payroll, :no, :kind,
                                            case when :kind in ('WAGE', 'EMPLOYER_COST') then '6421' end,
                                            case when :kind in ('WAGE', 'EMPLOYER_COST') then cast(:unit as uuid) end, :amount, 0, now(), :payroll,
                                            now(), :payroll)
                                        """)
                                .param("tenant", tenant)
                                .param("payroll", id)
                                .param("no", kinds.indexOf(kind) + 1)
                                .param("kind", kind)
                                .param("unit", entity)
                                .param("amount", costs.get(kind))
                                .update();
                    }
                    jdbc.sql("update hr.payroll set status = 'POSTED'").update();
                    return id;
                })
                .toString();
    }

    /** Bút toán lương ngày 31/01, mỗi dòng "tài khoản số tiền", Nợ dương. */
    private void accrue(String... lines) {
        List<LedgerLine> entry = List.of(lines).stream()
                .map(line -> {
                    String[] parts = line.split(" ");
                    BigDecimal amount = new BigDecimal(parts[1]);
                    return new LedgerLine(
                            parts[0],
                            amount.max(BigDecimal.ZERO),
                            amount.negate().max(BigDecimal.ZERO),
                            null,
                            null,
                            null,
                            null);
                })
                .toList();
        tx(() -> ledger.post(new LedgerPosting(
                entity,
                LocalDate.of(2027, 1, 31),
                LedgerSource.MANUAL,
                "TST_PAYROLL",
                UUID.randomUUID(),
                null,
                null,
                null,
                "Lương tháng 1",
                entry)));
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

    /** Đợt chuyển khoản cho mọi người chưa được trả. */
    private String payout(String payroll) {
        Reply payout = call(hrStaff, postJson(PAYOUTS, "{\"payrollId\":\"" + payroll + "\",\"method\":\"BANK\"}"), HR);
        assertThat(payout.status()).as(payout.body().toString()).isEqualTo(201);
        return payout.body().path("payout").path("id").asString("");
    }

    /** Nhân sự ghi ngân hàng trả lại tiền của {@code person}; trả id dòng. */
    private String markReturned(String payout, UUID person, String date) {
        Reply seen = call(hrStaff, get(PAYOUTS + "/" + payout), HR);
        String line = "";
        for (JsonNode candidate : seen.body().path("lines")) {
            if (candidate.path("employeeId").asString("").equals(person.toString())) {
                line = candidate.path("id").asString("");
            }
        }
        Reply marked = call(
                hrStaff,
                withMatch(
                        postJson(
                                PAYOUTS + "/" + payout + "/lines/" + line + "/return",
                                "{\"returnedOn\":\"" + date + "\",\"reason\":\"Ngân hàng báo tài khoản đã đóng\"}"),
                        seen),
                HR);
        assertThat(marked.status()).as(marked.body().toString()).isEqualTo(200);
        return line;
    }

    private Reply approvedAdvance() {
        Reply draft = call(
                hrStaff,
                postJson(
                        ADVANCES,
                        "{\"orgUnitId\":\"" + entity + "\",\"docDate\":\"2027-01-10\",\"method\":\"BANK\",\"lines\":"
                                + "[{\"employeeId\":\"" + p1 + "\",\"amount\":\"5000000\"}]}"),
                HR);
        Reply waiting = call(hrStaff, postJson(ADVANCES + "/" + draft.text("id") + "/submit", "{}"), HR);
        Reply approved = approve(ADVANCES, waiting);
        assertThat(approved.text("status")).as(approved.body().toString()).isEqualTo("APPROVED");
        return approved;
    }

    private static String payable(String id) {
        return "\"payableId\":\"" + id + "\"";
    }

    private static String contribution(long social, long health, long unemployment, long tax) {
        return "\"contribution\":{\"month\":\"2027-01-01\",\"socialInsurance\":\"" + social
                + "\",\"healthInsurance\":\"" + health + "\",\"unemploymentInsurance\":\"" + unemployment
                + "\",\"unionFee\":\"0\",\"incomeTax\":\"" + tax + "\"}";
    }

    private Reply insurance(String date, long total) {
        return payment(
                "INSURANCE", bank, date, Long.toString(total), contribution(total - 1_300_000, 900_000, 400_000, 0));
    }

    private Reply payment(String kind, UUID cashAccount, String date, String amount, String detail) {
        return call(
                maker,
                postJson(
                        PAYMENTS,
                        "{\"orgUnitId\":\"" + entity + "\",\"docDate\":\"" + date + "\",\"cashAccountId\":\""
                                + cashAccount + "\",\"kind\":\"" + kind
                                + "\",\"payeeName\":\"Người lao động\",\"amount\":\"" + amount
                                + "\",\"description\":\"Chi lương\",\"lines\":[]," + detail + "}"),
                MAKER);
    }

    private Reply salaryReceipt(UUID cashAccount, String date, String amount, String... lines) {
        String chosen = String.join(
                ",", List.of(lines).stream().map(id -> "\"" + id + "\"").toList());
        return call(
                maker,
                postJson(
                        RECEIPTS,
                        receiptBody(
                                cashAccount,
                                date,
                                amount,
                                ",\"kind\":\"SALARY_RETURN\",\"salaryReturnIds\":[" + chosen + "]")),
                MAKER);
    }

    private String receiptBody(UUID cashAccount, String date, String amount, String detail) {
        return "{\"orgUnitId\":\"" + entity + "\",\"docDate\":\"" + date + "\",\"cashAccountId\":\"" + cashAccount
                + "\",\"payerName\":\"Vietcombank\",\"amount\":\"" + amount
                + "\",\"description\":\"Lương bị trả lại\",\"lines\":[]" + detail + "}";
    }

    private String statement(String number, String opening, String closing, String... lines) {
        Reply created = call(
                maker,
                postJson(
                        STATEMENTS,
                        "{\"cashAccountId\":\"" + bank + "\",\"statementNo\":\"" + number
                                + "\",\"periodFrom\":\"2027-02-01\",\"periodTo\":\"2027-02-28\",\"openingBalance\":\""
                                + opening + "\",\"closingBalance\":\"" + closing + "\",\"lines\":["
                                + String.join(",", lines) + "]}"),
                MAKER);
        assertThat(created.status()).as(created.body().toString()).isEqualTo(201);
        return created.text("id");
    }

    private static String line(String date, String direction, String amount, String description, String reference) {
        return "{\"txDate\":\"" + date + "\",\"direction\":\"" + direction + "\",\"amount\":\"" + amount
                + "\",\"description\":\"" + description + "\",\"bankRef\":\"" + reference + "\"}";
    }

    // ---- Vòng đời phiếu

    private Reply submit(String path, Reply draft) {
        assertThat(draft.text("id")).as(draft.body().toString()).isNotEmpty();
        return call(maker, postJson(path + "/" + draft.text("id") + "/submit", "{}"), MAKER);
    }

    private Reply approve(String path, Reply waiting) {
        assertThat(waiting.text("status")).as(waiting.body().toString()).isEqualTo("PENDING_APPROVAL");
        return call(
                approver, withMatch(postJson(path + "/" + waiting.text("id") + "/approve", "{}"), waiting), APPROVER);
    }

    /** Trình, duyệt rồi cho bộ hạch toán ghi sổ. */
    private Reply posted(String path, Reply draft) {
        Reply approved = approve(path, submit(path, draft));
        assertThat(approved.status()).as(approved.body().toString()).isEqualTo(200);
        while (processor.processBatch() > 0) {
            // xử lý hết sự kiện đang chờ
        }
        Reply posted = call(maker, get(path + "/" + draft.text("id")), MAKER);
        assertThat(posted.text("status")).as(posted.body().toString()).isEqualTo("POSTED");
        return posted;
    }

    private Reply reverse(String path, Reply original, String date) {
        return call(
                maker,
                postJson(
                        path + "/" + original.text("id") + "/reverse",
                        "{\"docDate\":\"" + date + "\",\"reason\":\"Ngân hàng trả lại toàn bộ\"}"),
                MAKER);
    }

    private Reply reversed(String path, Reply original, String date) {
        Reply draft = reverse(path, original, date);
        assertThat(draft.status()).as(draft.body().toString()).isEqualTo(201);
        return posted(path, draft);
    }

    // ---- Đọc kết quả

    /** Số dư Có 334 trên sổ cái và số còn phải trả theo nhân sự ở cuối ngày. */
    private void assertPayable(String date, String booked, String payable) {
        JsonNode account = accounts(date).get("334");
        assertThat(account).isNotNull();
        assertThat(List.of(
                        account.path("ledgerBalance").asString(""),
                        account.path("payrollBalance").asString("")))
                .as("334 cuối ngày " + date)
                .containsExactly(booked, payable);
    }

    private void assertInsurance(String date, String social, String health, String unemployment) {
        Map<String, JsonNode> accounts = accounts(date);
        Map<String, String> expected = Map.of("3383", social, "3384", health, "3386", unemployment);
        expected.forEach((code, amount) -> {
            JsonNode account = Objects.requireNonNull(accounts.get(code));
            assertThat(List.of(
                            account.path("ledgerBalance").asString(""),
                            account.path("payrollBalance").asString("")))
                    .as(code + " cuối ngày " + date)
                    .containsExactly(amount, amount);
        });
    }

    private Map<String, JsonNode> accounts(String date) {
        Reply reply = call(maker, get("/api/payroll-reconciliation?date=" + date), MAKER);
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(200);
        Map<String, JsonNode> accounts = new LinkedHashMap<>();
        reply.body()
                .path("accounts")
                .forEach(account -> accounts.put(account.path("accountCode").asString(""), account));
        return accounts;
    }

    private String balance(String account, String date) {
        return Objects.requireNonNull(accounts(date).get(account))
                .path("ledgerBalance")
                .asString("");
    }

    private JsonNode due() {
        return call(maker, get(PAYMENTS + "/contributions-due?orgUnitId=" + entity + "&month=2027-01-01"), MAKER)
                .body();
    }

    private List<String> openReturns() {
        List<String> open = new ArrayList<>();
        call(maker, get(RECEIPTS + "/salary-returns"), MAKER)
                .body()
                .forEach(item -> open.add(item.path("payoutLineId").asString("")));
        return open;
    }

    /** Dòng của các bút toán sinh từ mã sự kiện, Nợ dương. */
    private List<String> entry(String eventCode) {
        return tx(
                () -> jdbc.sql("""
                        select l.account_code || ' ' || (l.debit - l.credit)
                        from acc.posting_event p join acc.journal_line l on l.journal_entry_id = p.journal_entry_id
                        where p.event_code = :code
                        """).param("code", eventCode).query(String.class).list());
    }

    /** Lý do bảng lương chưa đảo được; trống là đảo được. */
    private String requireUnpaid(String payroll) {
        try {
            return tx(() -> {
                payrollPayments.requireUnpaid(UUID.fromString(payroll), entity, YearMonth.of(2027, 1));
                return "";
            });
        } catch (BusinessException refused) {
            return Objects.requireNonNull(refused.getMessage());
        }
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
        try {
            MockHttpServletResponse response = mvc.perform(
                            request.with(authentication(TestPrincipals.user(tenant, user, permissions))))
                    .andReturn()
                    .getResponse();
            String body = new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);
            return new Reply(
                    response.getStatus(),
                    json.readTree(body.startsWith("{") || body.startsWith("[") ? body : "{}"),
                    response.getHeader("ETag"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
