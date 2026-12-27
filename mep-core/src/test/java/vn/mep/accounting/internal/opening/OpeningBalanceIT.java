package vn.mep.accounting.internal.opening;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.LedgerPosting;
import vn.mep.accounting.internal.gl.LedgerSource;
import vn.mep.platform.internal.document.DocumentIntegrityJob;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Số dư đầu kỳ đi hết quy trình 5 bước của mục 11.2 (ADR 0045): lập chứng từ, nạp bốn tệp qua khung nhập, đối chiếu, duyệt bởi
 * người khác, ghi sổ một bút toán {@code OPENING} ngày chuyển đổi rồi khóa.
 *
 * <p>Bộ số liệu tính tay (đồng), ngày chuyển đổi 01/02/2027: Nợ 111 50.000.000, 112 250.000.000, 131 88.000.000 (K1: HD-0101
 * 33.000.000 hạn 20/02, HD-0102 55.000.000), 211 600.000.000 (thẻ TS-001, hao mòn 150.000.000, còn 45 tháng), 242 36.000.000 (thẻ
 * CP-001, còn 6 tháng); Có 2141 150.000.000, 331 74.000.000 (N1: HD-N-77), 41111 700.000.000, 4211 100.000.000. Tổng Nợ = tổng Có =
 * 1.024.000.000. Bút toán có 10 dòng: 7 dòng tài khoản (131 và 331 không ghi thẳng) cộng 3 dòng hóa đơn có đối tượng.
 */
@MepWorkerIntegrationTest
class OpeningBalanceIT {

    private static final String BASE = "/api/opening-balances";
    private static final MediaType CSV = MediaType.parseMediaType("text/csv");
    private static final String[] MAKER = {
        "accounting.opening-balance:read",
        "accounting.opening-balance:create",
        "platform.import-batch:read",
        "platform.import-batch:create",
        "platform.import-batch:post",
        "platform.import-batch:cancel"
    };
    private static final String[] APPROVER = {"accounting.opening-balance:read", "accounting.opening-balance:approve"};
    private static final String[] READER = {
        "accounting.opening-balance:read",
        "accounting.open-item:read",
        "accounting.fixed-asset:read",
        "accounting.deferred-expense:read"
    };
    private static final String[] PARTNER_MAKER = {
        "masterdata.customer:read",
        "masterdata.customer:create",
        "masterdata.supplier:read",
        "masterdata.supplier:create"
    };
    private static final String[] PARTNER_APPROVER = {
        "masterdata.customer:read",
        "masterdata.customer:approve",
        "masterdata.supplier:read",
        "masterdata.supplier:approve"
    };

    private static final String ACCOUNTS = """
            account_code,debit,credit,description
            111,50000000,,Tiền mặt chuyển sang
            112,250000000,,
            131,88000000,,
            211,600000000,,
            242,36000000,,
            2141,,150000000,
            331,,74000000,
            41111,,700000000,
            4211,,100000000,
            """;

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    @Autowired
    GeneralLedger ledger;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DocumentIntegrityJob integrityJob;

    private record Company(UUID tenant, UUID orgUnit, String orgUnitCode, UUID maker) {

        RequestPostProcessor as(String... permissions) {
            return authentication(TestPrincipals.user(tenant, UUID.randomUUID(), permissions));
        }

        /** Người lập cố định: người tải tệp lên phải là người ghi lô (ADR 0030). */
        RequestPostProcessor asMaker() {
            return authentication(TestPrincipals.user(tenant, maker, MAKER));
        }
    }

    @BeforeEach
    void setUp() {
        clock.setInstant(Instant.parse("2027-02-03T03:00:00Z"));
    }

    @Test
    void fullFlowPostsOneOpeningEntryWithInvoicesAndCards() throws Exception {
        Company company = company();
        UUID k1 = partner(company, "/api/customers", "K1");
        partner(company, "/api/suppliers", "N1");
        String id = create(company, "2027-02-01").get("id").asString();

        load(company, "OPENING_ACCOUNT", ACCOUNTS);
        // Thiếu hóa đơn HD-0102 của K1: chưa khớp 131.
        load(company, "OPENING_OPEN_ITEM", """
                account_code,partner_code,invoice_no,invoice_date,due_date,debit,credit,description
                131,K1,HD-0101,2027-01-21,2027-02-20,33000000,,
                331,N1,HD-N-77,2027-01-25,,,74000000,
                """);
        load(company, "OPENING_FIXED_ASSET", """
                code,name,org_unit_code,asset_account,accumulated_account,expense_account,original_cost,accumulated_depreciation,remaining_months,in_service_date
                TS-001,Máy cưa CNC,%s,211,2141,6274,600000000,150000000,45,2025-04-10
                """.formatted(company.orgUnitCode()));
        load(company, "OPENING_DEFERRED_EXPENSE", """
                code,name,org_unit_code,deferred_account,expense_account,remaining_amount,remaining_periods
                CP-001,Tiền thuê kho trả trước,%s,242,6417,36000000,6
                """.formatted(company.orgUnitCode()));

        JsonNode draft =
                read(mvc.perform(get(BASE + "/" + id).with(company.as(READER))).andExpect(status().isOk()));
        assertThat(draft.get("reconciled").asBoolean()).isFalse();
        mvc.perform(postJson(BASE + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-OPENING-BALANCE-MISMATCH"))
                .andExpect(jsonPath("$.errors[0].field").value("openItems"));

        // Nạp lại phần công nợ đủ hóa đơn: lô mới thay cả phần cũ.
        load(company, "OPENING_OPEN_ITEM", """
                account_code,partner_code,invoice_no,invoice_date,due_date,debit,credit,description
                131,K1,HD-0101,2027-01-21,2027-02-20,33000000,,
                131,K1,HD-0102,2027-01-28,,55000000,,
                331,N1,HD-N-77,2027-01-25,,,74000000,
                """);
        JsonNode ready =
                read(mvc.perform(get(BASE + "/" + id).with(company.as(READER))).andExpect(status().isOk()));
        assertThat(ready.get("reconciled").asBoolean()).isTrue();
        assertThat(ready.get("lineCounts").get("ACCOUNT").asInt()).isEqualTo(9);
        assertThat(ready.get("lineCounts").get("OPEN_ITEM").asInt()).isEqualTo(3);

        MvcResult submitted = mvc.perform(
                        postJson(BASE + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))
                .andReturn();
        String etag = Objects.requireNonNull(submitted.getResponse().getHeader("ETag"));

        // Người lập không tự duyệt (mục 10.3).
        mvc.perform(postJson(BASE + "/" + id + "/approve", "{}")
                        .header("If-Match", etag)
                        .with(authentication(TestPrincipals.user(company.tenant(), company.maker(), APPROVER))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-PLT-SELF-APPROVAL"));

        MvcResult approved = mvc.perform(postJson(BASE + "/" + id + "/approve", "{}")
                        .header("If-Match", etag)
                        .with(company.as(APPROVER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"))
                .andExpect(jsonPath("$.docNo").value(startsWith("SDDK-2027-")))
                .andReturn();

        // Một bút toán OPENING ngày chuyển đổi: 7 dòng tài khoản (trừ 131, 331) + 3 dòng hóa đơn.
        List<BigDecimal[]> lines = inTenant(
                company,
                () -> jdbc.sql("""
                        select l.debit, l.credit from acc.journal_line l join acc.journal_entry e on e.id = l.journal_entry_id
                        where e.source_type = 'OPENING' and e.entry_date = date '2027-02-01'
                        """)
                        .query((rs, n) -> new BigDecimal[] {rs.getBigDecimal(1), rs.getBigDecimal(2)})
                        .list());
        assertThat(lines).hasSize(10);
        assertThat(lines.stream().map(l -> l[0]).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo("1024000000");
        assertThat(lines.stream().map(l -> l[1]).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo("1024000000");
        assertThat(inTenant(company, () -> ledger.openingDate().orElseThrow())).isEqualTo(LocalDate.of(2027, 2, 1));

        // Mỗi hóa đơn là một khoản mở mang số, ngày và hạn của hóa đơn.
        JsonNode items = read(mvc.perform(
                        get("/api/open-items").param("partnerId", k1.toString()).with(company.as(READER)))
                .andExpect(status().isOk()));
        assertThat(items.get("items")).hasSize(2);
        assertThat(items.get("items").get(0).get("sourceDocNo").asString()).isEqualTo("HD-0101");
        assertThat(items.get("items").get(0).get("docDate").asString()).isEqualTo("2027-01-21");
        assertThat(items.get("items").get(0).get("dueDate").asString()).isEqualTo("2027-02-20");
        assertThat(items.get("items").get(0).get("openAmount").asString()).isEqualTo("33000000");
        assertThat(items.get("items").get(1).get("sourceDocNo").asString()).isEqualTo("HD-0102");

        // Thẻ TSCĐ giữ hao mòn mốc; thẻ 242 phân bổ từ tháng chuyển đổi.
        JsonNode assets = read(
                mvc.perform(get("/api/fixed-assets").with(company.as(READER))).andExpect(status().isOk()));
        JsonNode asset = assets.get("items").get(0);
        assertThat(asset.get("code").asString()).isEqualTo("TS-001");
        assertThat(asset.get("accumulatedDepreciation").asString()).isEqualTo("150000000");
        assertThat(asset.get("openingAccumulated").asString()).isEqualTo("150000000");
        JsonNode deferred = read(mvc.perform(get("/api/deferred-expenses").with(company.as(READER)))
                .andExpect(status().isOk()));
        JsonNode card = deferred.get("items").get(0);
        assertThat(card.get("remainingAmount").asString()).isEqualTo("36000000");
        assertThat(card.get("allocationStart").asString()).isEqualTo("2027-02-01");

        // Đã ghi sổ: không xóa, không nạp thêm tệp, không lập chứng từ thứ hai.
        mvc.perform(delete(BASE + "/" + id)
                        .header(
                                "If-Match",
                                Objects.requireNonNull(approved.getResponse().getHeader("ETag")))
                        .with(company.asMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-PLT-DOCUMENT-INVALID-STATE"));

        // Mã băm của chứng từ mới ổn định qua lần nạp lại (ADR 0044): job băm lại không báo lệch.
        integrityJob.run();
        assertThat(inTenant(
                        company,
                        () -> jdbc.sql(
                                        "select count(*) from plt.document_integrity_issue where document_type = 'OPENING_BALANCE'")
                                .query(Long.class)
                                .single()))
                .isZero();
        upload(company, "OPENING_ACCOUNT", ACCOUNTS.replace("Tiền mặt", "Tiền"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.errorRows").value(1));
        mvc.perform(postJson(BASE, createBody(company, "2027-03-01")).with(company.asMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-OPENING-BALANCE-INVALID"));

        // Sổ cái bắt đầu từ ngày chuyển đổi: bút toán tháng 01 bị từ chối dù kỳ còn mở.
        Throwable before = catchThrowable(() -> inTenant(company, () -> ledger.post(posting(company, "2027-01-15"))));
        assertThat(before).isInstanceOf(BusinessException.class);
        assertThat(((BusinessException) before).errorCode().code()).isEqualTo("MEP-ACC-ENTRY-BEFORE-OPENING");
        assertThat(inTenant(company, () -> ledger.post(posting(company, "2027-02-02"))))
                .isNotNull();

        openingCardsAreWrittenOffAndComeBackWithTheirOpeningFigures(
                company, asset.get("id").asString(), card.get("id").asString());

        // Cách ly tenant: tenant khác không thấy chứng từ.
        Company other = company();
        mvc.perform(get(BASE + "/" + id).with(other.as(READER))).andExpect(status().isNotFound());
        mvc.perform(get(BASE + "/current").with(other.as(READER))).andExpect(status().isNotFound());
    }

    @Test
    void conversionDateMustBeFirstOfMonthAndBeforeAnyEntry() throws Exception {
        Company company = company();
        mvc.perform(postJson(BASE, createBody(company, "2027-02-15")).with(company.asMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-OPENING-BALANCE-INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("docDate"));

        // Có bút toán 15/01 thì ngày chuyển đổi 01/02 bị từ chối; 01/01 vẫn được (bút toán không trước ngày đó).
        inTenant(company, () -> ledger.post(posting(company, "2027-01-15")));
        mvc.perform(postJson(BASE, createBody(company, "2027-02-01")).with(company.asMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-OPENING-BALANCE-INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("docDate"));
        mvc.perform(postJson(BASE, createBody(company, "2027-01-01")).with(company.asMaker()))
                .andExpect(status().isCreated());
    }

    @Test
    void draftCanBeDeletedAndRowsAreCheckedAtUpload() throws Exception {
        Company company = company();
        JsonNode created = create(company, "2027-02-01");

        // Sai từng dòng: loại 5, hai bên cùng có số, khách hàng không có.
        JsonNode staged = read(upload(company, "OPENING_ACCOUNT", """
                        account_code,debit,credit,description
                        511,100,,
                        111,100,100,
                        """).andExpect(status().isCreated()));
        assertThat(staged.get("errorRows").asInt()).isEqualTo(2);
        JsonNode items = read(upload(company, "OPENING_OPEN_ITEM", """
                        account_code,partner_code,invoice_no,invoice_date,due_date,debit,credit,description
                        131,KHONG-CO,HD-1,2027-01-02,,100,,
                        131,KHONG-CO,HD-2,2027-02-01,,100,,
                        """).andExpect(status().isCreated()));
        assertThat(items.get("errorRows").asInt()).isEqualTo(2);

        mvc.perform(delete(BASE + "/" + created.get("id").asString())
                        .header("If-Match", "\"" + created.get("version").asLong() + "\"")
                        .with(company.asMaker()))
                .andExpect(status().isNoContent());
        mvc.perform(get(BASE + "/current").with(company.as(READER))).andExpect(status().isNotFound());
        create(company, "2027-02-01");
    }

    // ---------------------------------------------------------------- công cụ

    /** Ghi giảm thẻ đầu kỳ (ADR 0070): khấu hao từ tháng chuyển đổi, đảo thì hao mòn mốc còn nguyên. */
    private void openingCardsAreWrittenOffAndComeBackWithTheirOpeningFigures(Company company, String asset, String tool)
            throws Exception {
        String base = "/api/asset-disposals";
        String body = "{\"orgUnitId\":\"" + company.orgUnit()
                + "\",\"docDate\":\"%s\",\"kind\":\"SCRAP\",\"reason\":\"Máy hỏng không sửa được\",\"minutesNo\":\"BB-1\","
                + "\"minutesDate\":\"2027-01-20\",\"lines\":[{\"fixedAssetId\":\"" + asset
                + "\"},{\"deferredExpenseId\":\"" + tool + "\"}]}";
        RequestPostProcessor maker = company.as("accounting.asset-disposal:create");
        mvc.perform(postJson(base, body.formatted("2027-01-25")).with(maker))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors.length()").value(2));
        JsonNode disposal =
                read(mvc.perform(postJson(base, body.formatted("2027-02-03")).with(maker))
                        .andExpect(status().isCreated()));
        assertThat(disposal.get("totalDepreciation").asString()).isEqualTo("10000000");
        assertThat(disposal.get("totalWrittenOff").asString()).isEqualTo("476000000");
        postDisposal(company, base + "/" + disposal.get("id").asString());

        JsonNode reversal = read(mvc.perform(postJson(
                                base + "/" + disposal.get("id").asString() + "/reverse",
                                "{\"reason\":\"Lập nhầm chứng từ ghi giảm\"}")
                        .with(maker))
                .andExpect(status().isCreated()));
        postDisposal(company, base + "/" + reversal.get("id").asString());
        mvc.perform(get("/api/fixed-assets/" + asset).with(company.as(READER)))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.accumulatedDepreciation").value("150000000"))
                .andExpect(jsonPath("$.openingAccumulated").value("150000000"));
        mvc.perform(get("/api/deferred-expenses/" + tool).with(company.as(READER)))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.remainingAmount").value("36000000"));
    }

    private void postDisposal(Company company, String path) throws Exception {
        MvcResult waiting = mvc.perform(
                        postJson(path + "/submit", "{}").with(company.as("accounting.asset-disposal:create")))
                .andExpect(status().isOk())
                .andReturn();
        mvc.perform(postJson(path + "/approve", "{}")
                        .header(
                                "If-Match",
                                Objects.requireNonNull(waiting.getResponse().getHeader("ETag")))
                        .with(company.as("accounting.asset-disposal:approve")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));
    }

    private Company company() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID orgUnit = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        String code = "DV-" + orgUnit.toString().replace("-", "").substring(0, 20);
        Company company = new Company(tenant, orgUnit, code, UUID.randomUUID());
        mvc.perform(postJson("/api/fiscal-years", "{\"year\":2027}").with(company.as("accounting.period:create")))
                .andExpect(status().isCreated());
        return company;
    }

    private UUID partner(Company company, String uri, String code) throws Exception {
        JsonNode created = read(mvc.perform(postJson(
                                uri,
                                "{\"code\":\"" + code + "\",\"name\":\"Công ty " + code + "\",\"paymentTermDays\":30}")
                        .with(company.as(PARTNER_MAKER)))
                .andExpect(status().isCreated()));
        String id = created.get("id").asString();
        mvc.perform(postJson(uri + "/" + id + "/approve", "{}")
                        .header("If-Match", "\"0\"")
                        .with(company.as(PARTNER_APPROVER)))
                .andExpect(status().isOk());
        return UUID.fromString(id);
    }

    private static String createBody(Company company, String date) {
        return "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"docDate\":\"" + date
                + "\",\"description\":\"Số dư chuyển từ phần mềm cũ\"}";
    }

    private JsonNode create(Company company, String date) throws Exception {
        return read(mvc.perform(postJson(BASE, createBody(company, date)).with(company.asMaker()))
                .andExpect(status().isCreated()));
    }

    private ResultActions upload(Company company, String kind, String csv) throws Exception {
        return mvc.perform(post("/api/import-batches")
                .param("kind", kind)
                .param("fileName", kind.toLowerCase() + ".csv")
                .contentType(CSV)
                .content(csv.getBytes(StandardCharsets.UTF_8))
                .with(company.asMaker()));
    }

    /** Tải tệp lên, đòi không có dòng lỗi, rồi ghi lô. */
    private void load(Company company, String kind, String csv) throws Exception {
        MvcResult staged = upload(company, kind, csv)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.errorRows").value(0))
                .andReturn();
        String batch = json.readTree(staged.getResponse().getContentAsString())
                .get("id")
                .asString();
        mvc.perform(post("/api/import-batches/" + batch + "/commit")
                        .header(
                                "If-Match",
                                Objects.requireNonNull(staged.getResponse().getHeader("ETag")))
                        .header("Idempotency-Key", "commit-" + batch)
                        .with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMMITTED"));
    }

    private JsonNode read(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private static LedgerPosting posting(Company company, String date) {
        return new LedgerPosting(
                company.orgUnit(),
                LocalDate.parse(date),
                LedgerSource.MANUAL,
                "TEST_ENTRY",
                UUID.randomUUID(),
                null,
                null,
                null,
                "Thử ngày chuyển đổi",
                List.of(
                        new LedgerLine("111", BigDecimal.valueOf(1_000_000L), BigDecimal.ZERO, null, null, null, null),
                        new LedgerLine(
                                "41111", BigDecimal.ZERO, BigDecimal.valueOf(1_000_000L), null, null, null, null)),
                null);
    }

    private <T> T inTenant(Company company, Supplier<T> action) {
        return Objects.requireNonNull(
                TenantFixtures.asTenant(company.tenant(), () -> tx.execute(status -> action.get())));
    }
}
