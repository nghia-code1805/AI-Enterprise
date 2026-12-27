package vn.mep.finance.internal;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.LedgerPosting;
import vn.mep.accounting.internal.gl.LedgerSource;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.kernel.TenantInitializer;
import vn.mep.testsupport.TenantFixtures;

/** Sổ kế toán năm 2026 và các bước lập, duyệt, đảo phiếu chi nộp thuế, dùng chung cho test nộp thuế và test thuế thu nhập doanh nghiệp. */
abstract class TaxPaymentTestSupport extends BankStatementTestSupport {

    static final String DUES = PAYMENTS + "/tax-dues?period=";

    @Autowired
    GeneralLedger ledger;

    @Autowired
    OutboxProcessor processor;

    @Autowired
    List<TenantInitializer> initializers;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    Company books() throws Exception {
        Company company = company();
        clock.setInstant(Instant.parse("2026-07-20T03:00:00Z"));
        mvc.perform(postJson("/api/fiscal-years", "{\"year\":2026}").with(company.as("accounting.period:create")))
                .andExpect(status().isCreated());
        inTenant(company, () -> {
            initializers.forEach(TenantInitializer::initializeCurrentTenant);
            return Boolean.TRUE;
        });
        return company;
    }

    static String tax(String type, String period, String amount) {
        return "{\"taxType\":\"" + type + "\",\"period\":\"" + period + "\",\"amount\":\"" + amount + "\"}";
    }

    static String body(Company company, String date, String amount, String... taxLines) {
        return "{\"kind\":\"TAX\",\"orgUnitId\":\"" + company.orgUnit() + "\",\"docDate\":\"" + date
                + "\",\"cashAccountId\":\"" + company.bank()
                + "\",\"payeeName\":\"Kho bạc Nhà nước\",\"amount\":\"" + amount
                + "\",\"description\":\"Nộp thuế\",\"lines\":[],\"taxLines\":[" + String.join(",", taxLines) + "]}";
    }

    ResultActions create(Company company, String body) throws Exception {
        return mvc.perform(postJson(PAYMENTS, body).with(company.asPaymentMaker()));
    }

    String draft(Company company, String date, String amount, String... taxLines) throws Exception {
        return idOf(create(company, body(company, date, amount, taxLines))
                .andExpect(status().isCreated())
                .andReturn());
    }

    ResultActions submit(Company company, String payment) throws Exception {
        return mvc.perform(postJson(PAYMENTS + "/" + payment + "/submit", "{}").with(company.asPaymentMaker()));
    }

    void approve(Company company, String payment) throws Exception {
        String uri = PAYMENTS + "/" + payment;
        mvc.perform(postJson(uri + "/approve", "{}")
                        .header("If-Match", etagOf(uri, company.asPaymentApprover()))
                        .with(company.asPaymentApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
    }

    void post(Company company, String payment) throws Exception {
        submit(company, payment).andExpect(status().isOk());
        approve(company, payment);
        processor.processBatch();
        mvc.perform(get(PAYMENTS + "/" + payment).with(company.asPaymentMaker()))
                .andExpect(jsonPath("$.status").value("POSTED"));
    }

    String reversalOf(Company company, String payment) throws Exception {
        return idOf(mvc.perform(postJson(
                                PAYMENTS + "/" + payment + "/reverse",
                                "{\"docDate\":\"2026-07-20\",\"reason\":\"Kho bạc trả lại tiền\"}")
                        .with(company.asPaymentMaker()))
                .andExpect(status().isCreated())
                .andReturn());
    }

    void book(Company company, String date, String debit, String credit, String amount) {
        BigDecimal value = new BigDecimal(amount);
        inTenant(
                company,
                () -> ledger.post(new LedgerPosting(
                        company.orgUnit(),
                        LocalDate.parse(date),
                        LedgerSource.MANUAL,
                        "TEST_ENTRY",
                        UUID.randomUUID(),
                        null,
                        null,
                        null,
                        "Số thuế mẫu",
                        List.of(
                                new LedgerLine(debit, value, BigDecimal.ZERO, null, null, null, null),
                                new LedgerLine(credit, BigDecimal.ZERO, value, null, null, null, null)))));
    }

    String balance(Company company, String account) {
        return inTenant(
                company,
                () -> jdbc.sql("select coalesce(sum(debit - credit), 0) from acc.journal_line where account_code = :a")
                        .param("a", account)
                        .query(BigDecimal.class)
                        .single()
                        .toPlainString());
    }

    List<String> entryLines(Company company, String document) {
        return inTenant(
                company,
                () -> jdbc.sql("""
                        select l.account_code || '|' || l.debit || '|' || l.credit
                        from acc.journal_line l join acc.journal_entry e on e.id = l.journal_entry_id
                        where e.source_doc_id = :id order by l.line_no
                        """)
                        .param("id", UUID.fromString(document))
                        .query(String.class)
                        .list());
    }

    <T> T inTenant(Company company, Supplier<T> action) {
        return Objects.requireNonNull(
                TenantFixtures.asTenant(company.tenant(), () -> tx.execute(status -> action.get())));
    }
}
