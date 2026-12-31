package vn.mep.accounting.internal.voucher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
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
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Phiếu kế toán, sổ cái và kỳ kế toán qua HTTP (ADR 0032): lập → trình → duyệt ghi sổ, tự duyệt bị chặn, cân Nợ/Có, tài khoản
 * hạch toán được, kỳ mở/khóa theo thứ tự, phiếu đảo, sửa nháp có {@code If-Match}, quyền và cách ly tenant.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
class JournalVoucherApiIT {

    private static final String[] MAKER = {
        "accounting.journal:read", "accounting.journal:create", "accounting.period:read"
    };
    private static final String[] APPROVER = {"accounting.journal:read", "accounting.journal:approve"};
    private static final String[] CHIEF = {
        "accounting.period:read",
        "accounting.period:create",
        "accounting.period:approve",
        "accounting.period:reopen",
        "accounting.journal:read",
        "accounting.account:read",
        "accounting.account:create",
        "accounting.account:update"
    };

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    GeneralLedger ledger;

    @Autowired
    TransactionTemplate transactions;

    /** Một doanh nghiệp mới cho mỗi test: đơn vị lập phiếu và ba người (lập, duyệt, kế toán trưởng). */
    private record Company(UUID tenant, UUID orgUnit, UUID maker, UUID approver, UUID chief) {

        RequestPostProcessor asMaker() {
            return as(tenant, maker, MAKER);
        }

        RequestPostProcessor asApprover() {
            return as(tenant, approver, APPROVER);
        }

        RequestPostProcessor asChief() {
            return as(tenant, chief, CHIEF);
        }
    }

    @BeforeEach
    void seedCatalog() {
        LedgerTestData.seedCatalog();
    }

    @Test
    void anApprovedVoucherIsPostedToTheLedgerInTheSameTransaction() throws Exception {
        Company company = company();
        openYear(company, 2026);

        MvcResult created = mvc.perform(postJson(
                                "/api/journal-vouchers",
                                voucher(
                                        company,
                                        "2026-03-10",
                                        line("981", "1500000", "0"),
                                        line("982", "0", "1500000")))
                        .with(company.asMaker()))
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.docNo").doesNotExist())
                .andExpect(jsonPath("$.totalDebit").value("1500000"))
                .andExpect(jsonPath("$.lines.length()").value(2))
                .andReturn();
        String id = field(created, "id");

        MvcResult submitted = submit(company, id)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))
                .andReturn();

        mvc.perform(postJson("/api/journal-vouchers/" + id + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(as(company.tenant(), company.maker(), "accounting.journal:approve")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-PLT-SELF-APPROVAL"));

        MvcResult approved = mvc.perform(
                        postJson("/api/journal-vouchers/" + id + "/approve", "{\"comment\":\"Đồng ý\"}")
                                .header("If-Match", etag(submitted))
                                .with(company.asApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"))
                .andExpect(jsonPath("$.docNo").value(org.hamcrest.Matchers.matchesPattern("PKT-2026-\\d{6}")))
                .andReturn();
        String docNo = field(approved, "docNo");

        JsonNode entries = body(mvc.perform(get("/api/journal-entries")
                        .param("from", "2026-03-01")
                        .param("to", "2026-03-31")
                        .with(company.asMaker()))
                .andExpect(status().isOk())
                .andReturn());
        assertThat(entries.get("totalItems").asInt()).isEqualTo(1);
        JsonNode entry = entries.get("items").get(0);
        assertThat(entry.get("sourceType").asString()).isEqualTo("MANUAL");
        assertThat(entry.get("sourceDocType").asString()).isEqualTo("JOURNAL_VOUCHER");
        assertThat(entry.get("sourceDocId").asString()).isEqualTo(id);
        assertThat(entry.get("sourceDocNo").asString()).isEqualTo(docNo);
        assertThat(entry.get("totalAmount").asString()).isEqualTo("1500000");

        mvc.perform(get("/api/journal-entries/" + entry.get("id").asString()).with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines.length()").value(2))
                .andExpect(jsonPath("$.lines[0].accountCode").value("981"))
                .andExpect(jsonPath("$.lines[0].systemCode").value("981"))
                .andExpect(jsonPath("$.lines[0].debit").value("1500000"))
                .andExpect(jsonPath("$.lines[1].credit").value("1500000"));

        String document = "/api/journal-entries/of-document?documentType=JOURNAL_VOUCHER&documentId=";
        mvc.perform(get(document + id).with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].entry.sourceDocNo").value(docNo))
                .andExpect(jsonPath("$[0].lines.length()").value(2))
                .andExpect(jsonPath("$[0].lines[1].accountCode").value("982"));
        mvc.perform(get(document + UUID.randomUUID()).with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        String march = "/api/journal-entries?from=2026-03-01&to=2026-03-31";
        mvc.perform(get(march + "&accountCode=98&q=" + docNo).with(company.asMaker()))
                .andExpect(jsonPath("$.totalItems").value(1));
        mvc.perform(get(march + "&accountCode=99").with(company.asMaker()))
                .andExpect(jsonPath("$.totalItems").value(0));

        mvc.perform(get("/api/journal-vouchers/" + id + "/history").with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.action == 'APPROVE')].comment").value("Đồng ý"));

        // Đã ghi sổ: không sửa, không xóa.
        mvc.perform(delete("/api/journal-vouchers/" + id)
                        .header("If-Match", etag(approved))
                        .with(company.asMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-PLT-DOCUMENT-INVALID-STATE"));
    }

    @Test
    void submitRejectsUnbalancedVouchersAndAccountsThatCannotBePosted() throws Exception {
        Company company = company();
        openYear(company, 2026);

        String unbalanced =
                create(company, voucher(company, "2026-04-02", line("981", "100", "0"), line("982", "0", "90")));
        submit(company, unbalanced)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-UNBALANCED"));
        String single = create(company, voucher(company, "2026-04-02", line("981", "100", "0")));
        submit(company, single)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-UNBALANCED"));

        String summary =
                create(company, voucher(company, "2026-04-02", line("983", "100", "0"), line("982", "0", "100")));
        submit(company, summary)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ACCOUNT-NOT-POSTABLE"))
                .andExpect(jsonPath("$.errors[0].field").value("lines[0].accountCode"));
        String unknown =
                create(company, voucher(company, "2026-04-02", line("981", "100", "0"), line("989999", "0", "100")));
        submit(company, unknown)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("lines[1].accountCode"));
        // 984 hết hiệu lực sau 31/03/2026: hạch toán được ngày 31/03, không được ngày 02/04.
        String expired =
                create(company, voucher(company, "2026-04-02", line("984", "100", "0"), line("982", "0", "100")));
        submit(company, expired)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ACCOUNT-NOT-POSTABLE"));
        String beforeExpiry =
                create(company, voucher(company, "2026-03-31", line("984", "100", "0"), line("982", "0", "100")));
        submit(company, beforeExpiry).andExpect(status().isOk());

        // Dòng sai dạng bị chặn ngay khi lập nháp.
        mvc.perform(postJson(
                                "/api/journal-vouchers",
                                voucher(company, "2026-04-02", line("981", "100", "100"), line("982", "0", "1.5")))
                        .with(company.asMaker()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"))
                .andExpect(jsonPath("$.errors[*].field")
                        .value(org.hamcrest.Matchers.hasItems("lines[0].debit", "lines[1].credit")));
        // Quá 19 chữ số (kể cả viết dạng khoa học) là lỗi theo field, không phải tràn số ở database.
        mvc.perform(postJson(
                                "/api/journal-vouchers",
                                voucher(company, "2026-04-02", line("981", "1E+30", "0"), line("982", "0", "1E+30")))
                        .with(company.asMaker()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"))
                .andExpect(jsonPath("$.errors[*].field")
                        .value(org.hamcrest.Matchers.hasItems("lines[0].debit", "lines[1].credit")));
        mvc.perform(postJson(
                                "/api/journal-vouchers",
                                voucher(
                                        company,
                                        "2026-04-02",
                                        line("981", "9000000000000000000", "0"),
                                        line("981", "9000000000000000000", "0"),
                                        line("982", "0", "9000000000000000000"),
                                        line("982", "0", "9000000000000000000")))
                        .with(company.asMaker()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("lines"));
    }

    @Test
    void partnersAndOrgUnitsMustBeUsable() throws Exception {
        Company company = company();
        openYear(company, 2026);
        UUID active = LedgerTestData.customer(company.tenant(), "ACTIVE");
        UUID inactive = LedgerTestData.customer(company.tenant(), "INACTIVE");

        String ok = create(
                company,
                voucher(company, "2026-05-05", partnerLine("981", "200", "0", active), line("982", "0", "200")));
        submit(company, ok).andExpect(status().isOk());

        String stopped = create(
                company,
                voucher(company, "2026-05-05", partnerLine("981", "200", "0", inactive), line("982", "0", "200")));
        submit(company, stopped)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"))
                .andExpect(jsonPath("$.errors[0].field").value("lines[0].partnerId"));

        String badOrg = create(
                company,
                voucher(
                        company.tenant(),
                        UUID.randomUUID(),
                        "2026-05-05",
                        line("981", "200", "0"),
                        line("982", "0", "200")));
        submit(company, badOrg)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("orgUnitId"));
    }

    /**
     * Phiếu đảo là đường sửa sai duy nhất (ADR 0032): khách hàng và đơn vị của phiếu gốc nay đã ngừng dùng thì phiếu đảo vẫn
     * trình, duyệt và ghi sổ được; phiếu mới cho khách hàng đó vẫn bị chặn.
     */
    @Test
    void aReversalStillPostsWhenThePartnerOrOrgUnitWasDeactivated() throws Exception {
        Company company = company();
        openYear(company, 2026);
        UUID customer = LedgerTestData.customer(company.tenant(), "ACTIVE");
        UUID costCentre = TenantFixtures.ensureOrgUnit(company.tenant(), UUID.randomUUID());
        String original = post(
                company,
                voucher(
                        company,
                        "2026-05-06",
                        partnerLine("981", "300", "0", customer),
                        "{\"accountCode\":\"982\",\"debit\":\"0\",\"credit\":\"300\",\"orgUnitId\":\"" + costCentre
                                + "\"}"));
        String originalEntry = entryOf(company, original);

        // Nới kiểm chỉ dành cho ảnh đổi bên của bút toán gốc: đổi đối tượng sang một khách hàng đã ngừng dùng khác là
        // lỗi.
        UUID otherInactive = LedgerTestData.customer(company.tenant(), "INACTIVE");
        LedgerPosting tampered = new LedgerPosting(
                company.orgUnit(),
                LocalDate.parse("2026-05-08"),
                LedgerSource.MANUAL,
                "TEST",
                UUID.randomUUID(),
                null,
                null,
                UUID.fromString(originalEntry),
                "Đảo sai",
                List.of(
                        new LedgerLine(
                                "981",
                                BigDecimal.ZERO,
                                new BigDecimal("300"),
                                null,
                                PartnerType.CUSTOMER,
                                otherInactive,
                                null),
                        new LedgerLine("982", new BigDecimal("300"), BigDecimal.ZERO, null, null, null, costCentre)));
        assertThatThrownBy(() -> TenantFixtures.asTenant(
                        company.tenant(), () -> transactions.execute(status -> ledger.post(tampered))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ảnh đổi bên");

        LedgerTestData.customerStatus(company.tenant(), customer, "INACTIVE");
        commitOrgUnitStatus(company.tenant(), costCentre);

        String fresh = create(
                company, voucher(company, "2026-05-07", partnerLine("981", "1", "0", customer), line("982", "0", "1")));
        submit(company, fresh)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("lines[0].partnerId"));

        String reversal = field(
                mvc.perform(postJson("/api/journal-vouchers/" + original + "/reverse", "{}")
                                .with(company.asMaker()))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "id");
        approveFully(company, reversal);
        JsonNode entry = body(mvc.perform(get("/api/journal-entries/" + entryOf(company, reversal))
                        .with(company.asMaker()))
                .andExpect(status().isOk())
                .andReturn());
        assertThat(entry.get("entry").get("reversalOfId").asString()).isEqualTo(originalEntry);
    }

    /**
     * ADR 0023, nhóm "ghi đảo chứng từ đã ghi sổ": không có quyền riêng cho việc đảo (ADR 0032) nên duyệt phiếu đảo tự đòi đăng
     * nhập hai lớp; phiếu thường vẫn duyệt được với token chưa qua MFA.
     */
    @Test
    void approvingAReversalNeedsTwoFactorLoginButAnOrdinaryVoucherDoesNot() throws Exception {
        Company company = company();
        openYear(company, 2026);
        RequestPostProcessor approverWithoutMfa =
                authentication(TestPrincipals.userWithoutMfa(company.tenant(), company.approver(), APPROVER));

        String ordinary =
                create(company, voucher(company, "2026-06-01", line("981", "700", "0"), line("982", "0", "700")));
        MvcResult submittedOrdinary =
                submit(company, ordinary).andExpect(status().isOk()).andReturn();
        mvc.perform(postJson("/api/journal-vouchers/" + ordinary + "/approve", "{}")
                        .header("If-Match", etag(submittedOrdinary))
                        .with(approverWithoutMfa))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));

        String reversal = field(
                mvc.perform(postJson("/api/journal-vouchers/" + ordinary + "/reverse", "{}")
                                .with(company.asMaker()))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "id");
        MvcResult submittedReversal =
                submit(company, reversal).andExpect(status().isOk()).andReturn();
        mvc.perform(postJson("/api/journal-vouchers/" + reversal + "/approve", "{}")
                        .header("If-Match", etag(submittedReversal))
                        .with(approverWithoutMfa))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("MEP-PLT-MFA-REQUIRED"))
                .andExpect(jsonPath("$.acr_values").value("mep-mfa"));
        mvc.perform(get("/api/journal-vouchers/" + reversal).with(company.asMaker()))
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"));

        mvc.perform(postJson("/api/journal-vouchers/" + reversal + "/approve", "{}")
                        .header("If-Match", etag(submittedReversal))
                        .with(company.asApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));
    }

    @Test
    void periodsOpenCloseInOrderAndBlockPostingWhenClosed() throws Exception {
        Company company = company();
        String noYear =
                create(company, voucher(company, "2031-01-15", line("981", "100", "0"), line("982", "0", "100")));
        submit(company, noYear)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-PERIOD-NOT-OPEN"));

        openYear(company, 2031);
        mvc.perform(postJson("/api/fiscal-years", "{\"year\":2031}").with(company.asChief()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-FISCAL-YEAR-INVALID"));
        mvc.perform(postJson("/api/fiscal-years", "{\"year\":2033}").with(company.asChief()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-FISCAL-YEAR-INVALID"));
        mvc.perform(postJson("/api/fiscal-years", "{\"year\":2031}").with(company.asMaker()))
                .andExpect(status().isForbidden());

        JsonNode periods = body(
                mvc.perform(get("/api/fiscal-periods").param("year", "2031").with(company.asMaker()))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.length()").value(12))
                        .andExpect(jsonPath("$[1].startDate").value("2031-02-01"))
                        .andExpect(jsonPath("$[1].endDate").value("2031-02-28"))
                        .andReturn());
        String january = periods.get(0).get("id").asString();
        String february = periods.get(1).get("id").asString();

        // Còn phiếu nháp ngày 15/01 nên chưa khóa được tháng 1; tháng 2 phải chờ tháng 1.
        close(company, january, "\"0\"")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-PERIOD-HAS-PENDING"));
        close(company, february, "\"0\"")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-PERIOD-ORDER"));
        mvc.perform(delete("/api/journal-vouchers/" + noYear)
                        .header("If-Match", "\"0\"")
                        .with(company.asMaker()))
                .andExpect(status().isNoContent());
        mvc.perform(postJson("/api/fiscal-periods/" + january + "/close", "{}").with(company.asChief()))
                .andExpect(status().isPreconditionRequired());
        MvcResult closed = close(company, january, "\"0\"")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.closedBy").value(company.chief().toString()))
                .andReturn();
        mvc.perform(postJson("/api/fiscal-years", "{\"year\":2030}").with(company.asChief()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-FISCAL-YEAR-INVALID"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("trước các kỳ đã khóa")));

        String late = create(company, voucher(company, "2031-01-20", line("981", "100", "0"), line("982", "0", "100")));
        submit(company, late)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-PERIOD-NOT-OPEN"));

        // Mở lại: bắt buộc lý do 10–500 ký tự, ngược thứ tự (tháng 2 đang mở nên mở lại tháng 1 được).
        mvc.perform(postJson("/api/fiscal-periods/" + january + "/reopen", "{\"reason\":\"ngắn\"}")
                        .header("If-Match", etag(closed))
                        .with(company.asChief()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"));
        mvc.perform(postJson("/api/fiscal-periods/" + january + "/reopen", "{\"reason\":\"Bổ sung chi phí tháng 1\"}")
                        .header("If-Match", etag(closed))
                        .with(as(company.tenant(), company.chief(), "accounting.period:approve")))
                .andExpect(status().isForbidden());
        mvc.perform(postJson("/api/fiscal-periods/" + january + "/reopen", "{\"reason\":\"Bổ sung chi phí tháng 1\"}")
                        .header("If-Match", etag(closed))
                        .with(company.asChief()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.reopenReason").value("Bổ sung chi phí tháng 1"));
        submit(company, late).andExpect(status().isOk());
    }

    @Test
    void aPostedVoucherIsCorrectedOnlyByOneApprovedReversal() throws Exception {
        Company company = company();
        openYear(company, 2026);
        String original =
                post(company, voucher(company, "2026-06-01", line("981", "700", "0"), line("982", "0", "700")));
        String originalEntry = entryOf(company, original);

        MvcResult reversal = mvc.perform(
                        postJson("/api/journal-vouchers/" + original + "/reverse", "{\"docDate\":\"2026-06-20\"}")
                                .with(company.asMaker()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.reversalOfId").value(original))
                .andExpect(jsonPath("$.docDate").value("2026-06-20"))
                .andExpect(jsonPath("$.lines[0].accountCode").value("981"))
                .andExpect(jsonPath("$.lines[0].credit").value("700"))
                .andExpect(jsonPath("$.lines[1].debit").value("700"))
                .andReturn();
        String reversalId = field(reversal, "id");

        mvc.perform(postJson("/api/journal-vouchers/" + original + "/reverse", "{}")
                        .with(company.asMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ALREADY-REVERSED"));
        mvc.perform(put("/api/journal-vouchers/" + reversalId)
                        .header("If-Match", etag(reversal))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(voucher(company, "2026-06-20", line("981", "0", "1"), line("982", "1", "0")))
                        .with(company.asMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-PLT-DOCUMENT-INVALID-STATE"));
        mvc.perform(postJson("/api/journal-vouchers/" + reversalId + "/reverse", "{}")
                        .with(company.asMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-NOT-REVERSIBLE"));

        approveFully(company, reversalId);
        String reversalEntry = entryOf(company, reversalId);
        mvc.perform(get("/api/journal-entries/" + reversalEntry).with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entry.reversalOfId").value(originalEntry))
                .andExpect(jsonPath("$.lines[0].credit").value("700"));
        mvc.perform(postJson("/api/journal-vouchers/" + reversalId + "/reverse", "{}")
                        .with(company.asMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-NOT-REVERSIBLE"));

        // Phiếu nháp không đảo được.
        String draft = create(company, voucher(company, "2026-06-02", line("981", "1", "0"), line("982", "0", "1")));
        mvc.perform(postJson("/api/journal-vouchers/" + draft + "/reverse", "{}")
                        .with(company.asMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-NOT-REVERSIBLE"));
    }

    @Test
    void aDraftIsEditedWithIfMatchAndItsLinesAreReplaced() throws Exception {
        Company company = company();
        String id = create(
                company,
                voucher(company, "2026-07-01", line("981", "10", "0"), line("982", "0", "5"), line("982", "0", "5")));
        String body = voucher(company, "2026-07-02", line("982", "0", "30"), line("981", "30", "0"));

        mvc.perform(put("/api/journal-vouchers/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .with(company.asMaker()))
                .andExpect(status().isPreconditionRequired());
        MvcResult updated = mvc.perform(put("/api/journal-vouchers/" + id)
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.docDate").value("2026-07-02"))
                .andExpect(jsonPath("$.lines.length()").value(2))
                .andExpect(jsonPath("$.lines[0].accountCode").value("982"))
                .andExpect(jsonPath("$.lines[0].credit").value("30"))
                .andExpect(jsonPath("$.totalDebit").value("30"))
                .andReturn();
        assertThat(etag(updated)).isNotEqualTo("\"0\"");
        mvc.perform(put("/api/journal-vouchers/" + id)
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .with(company.asMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-API-CONFLICT"));

        mvc.perform(get("/api/journal-vouchers")
                        .param("from", "2026-07-01")
                        .param("to", "2026-07-31")
                        .param("status", "DRAFT")
                        .with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1));
        mvc.perform(get("/api/journal-vouchers")
                        .param("from", "2026-07-31")
                        .param("to", "2026-07-01")
                        .with(company.asMaker()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-INVALID-PARAMETER"));
        mvc.perform(delete("/api/journal-vouchers/" + id)
                        .header("If-Match", etag(updated))
                        .with(company.asMaker()))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/journal-vouchers/" + id).with(company.asMaker())).andExpect(status().isNotFound());
    }

    @Test
    void accountsWithEntriesCannotBecomeSummaryAndAccountsWithBalanceCannotBeDeactivated() throws Exception {
        Company company = company();
        openYear(company, 2026);
        MvcResult detail = mvc.perform(postJson(
                                "/api/accounts",
                                "{\"code\":\"98501\",\"name\":\"Chi tiết thử\",\"catalogCode\":\"985\"}")
                        .with(company.asChief()))
                .andExpect(status().isCreated())
                .andReturn();
        post(company, voucher(company, "2026-08-08", line("98501", "400", "0"), line("982", "0", "400")));

        mvc.perform(postJson(
                                "/api/accounts",
                                "{\"code\":\"985011\",\"name\":\"Con\",\"catalogCode\":\"985\",\"parentId\":\""
                                        + field(detail, "id") + "\"}")
                        .with(company.asChief()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ACCOUNT-HAS-ENTRIES"));
        // 982 là lá của danh mục đã có bút toán: không mở tài khoản chi tiết dưới nó.
        mvc.perform(postJson("/api/accounts", "{\"code\":\"98201\",\"name\":\"Con\",\"catalogCode\":\"982\"}")
                        .with(company.asChief()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ACCOUNT-HAS-ENTRIES"));

        mvc.perform(put("/api/accounts/" + field(detail, "id"))
                        .header("If-Match", etag(detail))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Chi tiết thử\",\"status\":\"INACTIVE\"}")
                        .with(company.asChief()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ACCOUNT-HAS-BALANCE"));

        // 985 giờ đã có tài khoản chi tiết nên là tài khoản tổng hợp: không hạch toán thẳng được.
        String summary = create(company, voucher(company, "2026-08-09", line("985", "1", "0"), line("982", "0", "1")));
        submit(company, summary)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ACCOUNT-NOT-POSTABLE"));
    }

    /**
     * Ghi sổ hỏng thì hỏng cả lần duyệt (ADR 0032): trình xong mà tài khoản trở thành tổng hợp trước khi duyệt thì duyệt ra
     * 422, phiếu vẫn chờ duyệt, không có bút toán, và số {@code PKT} không bị tiêu (ADR 0025: rollback thì trả số).
     */
    @Test
    void aFailedPostingFailsTheWholeApproval() throws Exception {
        Company company = company();
        openYear(company, 2026);
        String id = create(company, voucher(company, "2026-07-01", line("985", "250", "0"), line("982", "0", "250")));
        MvcResult submitted = submit(company, id).andExpect(status().isOk()).andReturn();

        mvc.perform(postJson("/api/accounts", "{\"code\":\"98501\",\"name\":\"Chi tiết\",\"catalogCode\":\"985\"}")
                        .with(company.asChief()))
                .andExpect(status().isCreated());
        mvc.perform(postJson("/api/journal-vouchers/" + id + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(company.asApprover()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ACCOUNT-NOT-POSTABLE"));

        mvc.perform(get("/api/journal-vouchers/" + id).with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.docNo").doesNotExist());
        assertThat(AsTenantUser.count(
                        MepPostgres.OWNER,
                        company.tenant(),
                        "select count(*) from acc.journal_entry where source_doc_id = '" + id + "'"))
                .isZero();

        String next = post(company, voucher(company, "2026-07-02", line("98501", "250", "0"), line("982", "0", "250")));
        mvc.perform(get("/api/journal-vouchers/" + next).with(company.asMaker()))
                .andExpect(jsonPath("$.docNo").value("PKT-2026-000001"));
    }

    /**
     * Ghi sổ (khóa chia sẻ {@code acc.account}) đua với mở tài khoản con dưới đúng tài khoản đó (khóa độc quyền): đúng một bên
     * thành công, bên kia bị từ chối đúng mã, không bao giờ có bút toán trên tài khoản đã thành tổng hợp, không deadlock.
     */
    @Test
    void postingAndOpeningAChildAccountNeverBothSucceed() throws Exception {
        for (int round = 0; round < 4; round++) {
            Company company = company();
            openYear(company, 2026);
            String id = create(company, voucher(company, "2026-11-03", line("985", "70", "0"), line("982", "0", "70")));
            String ifMatch = etag(submit(company, id).andExpect(status().isOk()).andReturn());
            AtomicInteger next = new AtomicInteger();

            var outcomes = Concurrency.runTogether(2, Duration.ofSeconds(30), () -> {
                if (next.getAndIncrement() == 0) {
                    return "approve:"
                            + outcome(mvc.perform(postJson("/api/journal-vouchers/" + id + "/approve", "{}")
                                            .header("If-Match", ifMatch)
                                            .with(company.asApprover()))
                                    .andReturn());
                }
                return "account:"
                        + outcome(mvc.perform(postJson(
                                                "/api/accounts",
                                                "{\"code\":\"98501\",\"name\":\"Con\",\"catalogCode\":\"985\"}")
                                        .with(company.asChief()))
                                .andReturn());
            });

            Set<String> results = Set.of(
                    Objects.requireNonNull(outcomes.get(0).value()),
                    Objects.requireNonNull(outcomes.get(1).value()));
            assertThat(results)
                    .as("vòng %d", round)
                    .isIn(
                            Set.of("approve:200", "account:409:MEP-ACC-ACCOUNT-HAS-ENTRIES"),
                            Set.of("approve:422:MEP-ACC-ACCOUNT-NOT-POSTABLE", "account:201"));
            assertThat(AsTenantUser.count(
                            MepPostgres.OWNER,
                            company.tenant(),
                            "select count(*) from acc.journal_line where account_code = '985'"
                                    + " and exists (select 1 from acc.account where code = '98501')"))
                    .as("vòng %d: không có bút toán trên tài khoản đã có con", round)
                    .isZero();
        }
    }

    /**
     * Duyệt (ghi sổ giữ kỳ {@code FOR SHARE}) đua với khóa đúng kỳ đó: duyệt luôn qua, khóa kỳ hoặc qua sau khi bút toán đã
     * vào sổ hoặc bị từ chối vì phiếu còn chờ duyệt; không deadlock, không có bút toán của phiếu chưa vào sổ khi kỳ khóa.
     */
    @Test
    void approvingAndClosingThePeriodRaceSafely() throws Exception {
        for (int round = 0; round < 4; round++) {
            Company company = company();
            openYear(company, 2026);
            String january = body(mvc.perform(get("/api/fiscal-periods")
                                    .param("year", "2026")
                                    .with(company.asChief()))
                            .andExpect(status().isOk())
                            .andReturn())
                    .get(0)
                    .get("id")
                    .asString();
            String id = create(company, voucher(company, "2026-01-10", line("981", "90", "0"), line("982", "0", "90")));
            String ifMatch = etag(submit(company, id).andExpect(status().isOk()).andReturn());
            AtomicInteger next = new AtomicInteger();

            var outcomes = Concurrency.runTogether(2, Duration.ofSeconds(30), () -> {
                if (next.getAndIncrement() == 0) {
                    return "approve:"
                            + outcome(mvc.perform(postJson("/api/journal-vouchers/" + id + "/approve", "{}")
                                            .header("If-Match", ifMatch)
                                            .with(company.asApprover()))
                                    .andReturn());
                }
                return "close:" + outcome(close(company, january, "\"0\"").andReturn());
            });

            Set<String> results = Set.of(
                    Objects.requireNonNull(outcomes.get(0).value()),
                    Objects.requireNonNull(outcomes.get(1).value()));
            assertThat(results)
                    .as("vòng %d", round)
                    .isIn(
                            Set.of("approve:200", "close:200"),
                            Set.of("approve:200", "close:409:MEP-ACC-PERIOD-HAS-PENDING"));
            assertThat(AsTenantUser.count(
                            MepPostgres.OWNER,
                            company.tenant(),
                            "select count(*) from acc.journal_entry where source_doc_id = '" + id + "'"))
                    .as("vòng %d: phiếu đã duyệt có đúng một bút toán", round)
                    .isEqualTo(1);
        }
    }

    @Test
    void anotherTenantSeesNothingAndPermissionsAreCheckedInTheService() throws Exception {
        Company a = company();
        Company b = company();
        openYear(a, 2026);
        String id = post(a, voucher(a, "2026-09-09", line("981", "5", "0"), line("982", "0", "5")));

        mvc.perform(get("/api/journal-vouchers/" + id).with(b.asMaker()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MEP-API-NOT-FOUND"));
        mvc.perform(get("/api/journal-entries")
                        .param("from", "2026-01-01")
                        .param("to", "2026-12-31")
                        .with(b.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(0));
        mvc.perform(get("/api/fiscal-periods").param("year", "2026").with(b.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        mvc.perform(get("/api/journal-vouchers/" + id).with(as(a.tenant(), a.maker(), "accounting.period:read")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-API-FORBIDDEN"));
        mvc.perform(postJson("/api/journal-vouchers", voucher(a, "2026-09-09", line("981", "5", "0")))
                        .with(a.asApprover()))
                .andExpect(status().isForbidden());
        mvc.perform(postJson(
                                "/api/journal-vouchers",
                                voucher(a, "2026-09-09", line("981", "5", "0"))
                                        .replaceFirst("\\{", "{\"tenantId\":\"" + b.tenant() + "\","))
                        .with(a.asMaker()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-MALFORMED-BODY"));
    }

    // ---------------------------------------------------------------- công cụ

    private Company company() {
        UUID tenant = TenantFixtures.newTenant();
        UUID orgUnit = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        return new Company(tenant, orgUnit, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    }

    private void openYear(Company company, int year) throws Exception {
        mvc.perform(postJson("/api/fiscal-years", "{\"year\":" + year + "}").with(company.asChief()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.length()").value(12))
                .andExpect(jsonPath("$[0].status").value("OPEN"));
    }

    private ResultActions close(Company company, String periodId, String ifMatch) throws Exception {
        return mvc.perform(postJson("/api/fiscal-periods/" + periodId + "/close", "{}")
                .header("If-Match", ifMatch)
                .with(company.asChief()));
    }

    private String create(Company company, String body) throws Exception {
        return field(
                mvc.perform(postJson("/api/journal-vouchers", body).with(company.asMaker()))
                        .andExpect(status().isCreated())
                        .andReturn(),
                "id");
    }

    private ResultActions submit(Company company, String id) throws Exception {
        return mvc.perform(
                postJson("/api/journal-vouchers/" + id + "/submit", "{}").with(company.asMaker()));
    }

    /** Lập, trình và duyệt (đủ một cấp) một phiếu; trả id. */
    private String post(Company company, String body) throws Exception {
        String id = create(company, body);
        approveFully(company, id);
        return id;
    }

    private void approveFully(Company company, String id) throws Exception {
        MvcResult submitted = submit(company, id).andExpect(status().isOk()).andReturn();
        mvc.perform(postJson("/api/journal-vouchers/" + id + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(company.asApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));
    }

    /** Id của bút toán MANUAL sinh từ phiếu {@code voucherId}. */
    private String entryOf(Company company, String voucherId) throws Exception {
        JsonNode page = body(mvc.perform(get("/api/journal-entries")
                        .param("from", "2000-01-01")
                        .param("to", "2099-12-31")
                        .param("size", "200")
                        .with(company.asMaker()))
                .andExpect(status().isOk())
                .andReturn());
        for (JsonNode entry : page.get("items")) {
            if (entry.get("sourceDocId").asString().equals(voucherId)) {
                return entry.get("id").asString();
            }
        }
        throw new AssertionError("Không có bút toán của phiếu " + voucherId);
    }

    private static String voucher(Company company, String docDate, String... lines) {
        return voucher(company.tenant(), company.orgUnit(), docDate, lines);
    }

    private static String voucher(UUID tenant, UUID orgUnit, String docDate, String... lines) {
        Objects.requireNonNull(tenant, "tenant");
        return "{\"orgUnitId\":\"" + orgUnit + "\",\"docDate\":\"" + docDate
                + "\",\"description\":\"Phiếu thử\",\"lines\":[" + String.join(",", List.of(lines)) + "]}";
    }

    private static String line(String account, String debit, String credit) {
        return "{\"accountCode\":\"" + account + "\",\"debit\":\"" + debit + "\",\"credit\":\"" + credit + "\"}";
    }

    private static String partnerLine(String account, String debit, String credit, UUID customer) {
        return "{\"accountCode\":\"" + account + "\",\"debit\":\"" + debit + "\",\"credit\":\"" + credit
                + "\",\"partnerType\":\"CUSTOMER\",\"partnerId\":\"" + customer + "\"}";
    }

    /** Ngừng dùng một đơn vị bằng role chủ bảng và commit (giả lập ngừng dùng sau khi đã ghi sổ). */
    private static void commitOrgUnitStatus(UUID tenant, UUID orgUnit) {
        MepPostgres.jdbcAs(MepPostgres.OWNER).execute((java.sql.Connection connection) -> {
            connection.setAutoCommit(false);
            try (var setTenant = connection.prepareStatement("select set_config('app.tenant_id', ?, true)");
                    var update =
                            connection.prepareStatement("update md.org_unit set status = 'INACTIVE' where id = ?")) {
                setTenant.setString(1, tenant.toString());
                setTenant.execute();
                update.setObject(1, orgUnit);
                assertThat(update.executeUpdate()).isEqualTo(1);
                connection.commit();
            } finally {
                connection.setAutoCommit(true);
            }
            return null;
        });
    }

    /** {@code "<status>"} khi 2xx, không thì {@code "<status>:<mã lỗi>"}. */
    private String outcome(MvcResult result) throws Exception {
        int code = result.getResponse().getStatus();
        if (code < 300) {
            return String.valueOf(code);
        }
        return code + ":" + body(result).get("code").asString();
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString());
    }

    private String field(MvcResult result, String name) throws Exception {
        return body(result).get(name).asString();
    }

    private static String etag(MvcResult result) {
        return Objects.requireNonNull(result.getResponse().getHeader("ETag"), "ETag");
    }

    private static RequestPostProcessor as(UUID tenant, UUID user, String... permissions) {
        return authentication(TestPrincipals.user(tenant, user, permissions));
    }
}
