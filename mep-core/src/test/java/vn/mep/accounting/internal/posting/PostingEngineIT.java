package vn.mep.accounting.internal.posting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import vn.mep.platform.OutboxMessage;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Bộ hạch toán đi hết đường thật (ADR 0003, ADR 0033): chứng từ phát sự kiện vào outbox → worker chạy handler kế toán → quy tắc
 * của tenant dựng bút toán → sổ cái, hàng đợi {@code acc.posting_event} và cổng "Đã ghi sổ" của module nguồn. Lỗi nghiệp vụ thành
 * dòng {@code ERROR} (outbox vẫn {@code DONE}), kế toán hạch toán lại hoặc bỏ qua; lỗi kỹ thuật rollback và outbox thử lại; một
 * sự kiện không bao giờ thành hai bút toán; khóa kỳ chờ hàng đợi.
 * <p>
 * Mỗi test một tenant mới; {@code processBatch} xử lý sự kiện đến hạn của mọi tenant, nên test chỉ khẳng định về sự kiện của mình.
 */
@MepWorkerIntegrationTest
class PostingEngineIT {

    private static final String[] CHIEF = {
        "accounting.period:read",
        "accounting.period:create",
        "accounting.period:approve",
        "accounting.period:reopen",
        "accounting.posting-rule:read",
        "accounting.posting-rule:create",
        "accounting.posting-rule:update",
        "accounting.posting-event:read",
        "accounting.posting-event:post",
        "accounting.posting-event:cancel"
    };

    private static final Instant NOW = Instant.parse("2026-06-01T03:00:00Z");

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    PlatformApi platform;

    @Autowired
    OutboxProcessor processor;

    @Autowired
    PostingEngine engine;

    @Autowired
    PostingProbeTarget target;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    private record Company(UUID tenant, UUID orgUnit, UUID chief) {

        RequestPostProcessor asChief() {
            return authentication(TestPrincipals.user(tenant, chief, CHIEF));
        }
    }

    private record Event(UUID eventId, UUID documentId) {}

    @BeforeEach
    void setUp() {
        clock.setInstant(NOW);
        seedCatalog();
    }

    @Test
    void anEventIsPostedByTheTenantRuleAndTheSourceDocumentIsMarkedPosted() throws Exception {
        Company company = company();
        openYear(company, 2026);
        createRule(company, "2026-01-01", "981");

        Event event = publish(
                company,
                "2026-03-10",
                "1000000",
                List.of(credit("982", "600000"), credit("982", 400000), credit("982", "0")));
        processor.processBatch();

        Map<String, Object> row = postingEvent(company.tenant(), event.eventId());
        assertThat(row.get("status")).isEqualTo("POSTED");
        assertThat(row.get("doc_no")).isEqualTo("PRB-2026-000001");
        UUID entry = (UUID) Objects.requireNonNull(row.get("journal_entry_id"));
        List<Map<String, Object>> lines = inTenant(
                company.tenant(),
                () -> jdbc.sql("select account_code, debit, credit from acc.journal_line where journal_entry_id = :e"
                                + " order by line_no")
                        .param("e", entry)
                        .query()
                        .listOfRows());
        assertThat(lines).as("dòng số tiền 0 bị bỏ").hasSize(3);
        assertThat(lines.get(0).get("account_code")).isEqualTo("981");
        assertThat((BigDecimal) lines.get(0).get("debit")).isEqualByComparingTo("1000000");
        BigDecimal credit =
                lines.stream().map(l -> (BigDecimal) l.get("credit")).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(credit).as("Nợ = Có").isEqualByComparingTo("1000000");
        Map<String, Object> source = inTenant(
                company.tenant(),
                () -> jdbc.sql("select source_type, source_event_id, source_doc_type, source_doc_id, description"
                                + " from acc.journal_entry where id = :e")
                        .param("e", entry)
                        .query()
                        .singleRow());
        assertThat(source.get("source_type")).isEqualTo("EVENT");
        assertThat(source.get("source_event_id")).isEqualTo(event.eventId());
        assertThat(source.get("source_doc_type")).isEqualTo(PostingProbeTarget.DOCUMENT_TYPE);
        assertThat(source.get("source_doc_id")).isEqualTo(event.documentId());
        assertThat(source.get("description")).isEqualTo("TST-PRB PRB-2026-000001");
        assertThat(target.isMarked(event.documentId())).isTrue();
        assertThat(outboxStatus(company.tenant(), event.eventId())).isEqualTo("DONE");

        // Handler chạy lại (giả lập worker chết sau commit, trước khi ghi outbox_handled): không có bút toán thứ hai.
        UUID again = TenantFixtures.asTenant(
                company.tenant(),
                () -> asPoster(
                        company,
                        () -> tx.execute(status -> engine.receive(
                                        new OutboxMessage(
                                                event.eventId(),
                                                company.tenant(),
                                                PostingProbeHandler.EVENT_TYPE,
                                                "tst.posting_probe",
                                                event.documentId(),
                                                NOW,
                                                null),
                                        PostingProbeHandler.EVENT_CODE,
                                        json.readTree("{}"))
                                .getJournalEntryId())));
        assertThat(again).isEqualTo(entry);
        assertThat(count(
                        company.tenant(),
                        "select count(*) from acc.journal_entry where source_event_id = '" + event.eventId() + "'"))
                .isEqualTo(1);

        mvc.perform(get("/api/posting-events").param("status", "POSTED").with(company.asChief()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].journalEntryId").value(entry.toString()));
    }

    @Test
    void aMissingRuleIsQueuedAsErrorAndPostsOnRetryAfterTheRuleIsAdded() throws Exception {
        Company company = company();
        openYear(company, 2026);

        Event event = publish(company, "2026-02-05", "500000", List.of(credit("982", "500000")));
        processor.processBatch();

        Map<String, Object> row = postingEvent(company.tenant(), event.eventId());
        assertThat(row.get("status")).isEqualTo("ERROR");
        assertThat(row.get("error_code")).isEqualTo("MEP-ACC-POSTING-RULE-NOT-FOUND");
        assertThat(outboxStatus(company.tenant(), event.eventId()))
                .as("lỗi nghiệp vụ không làm hỏng outbox")
                .isEqualTo("DONE");
        assertThat(target.isMarked(event.documentId())).isFalse();
        String id = row.get("id").toString();

        MvcResult detail = mvc.perform(get("/api/posting-events/" + id).with(company.asChief()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ERROR"))
                .andExpect(jsonPath("$.payload.total").value("500000"))
                .andReturn();

        // Danh sách nói luôn lý do bằng câu, không phải mở từng sự kiện (LO-56).
        mvc.perform(get("/api/posting-events?status=ERROR&documentId=" + event.documentId())
                        .with(company.asChief()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].errorDetail").isNotEmpty());
        mvc.perform(get("/api/posting-events?q=khong co chung tu nay").with(company.asChief()))
                .andExpect(jsonPath("$.totalItems").value(0));

        createRule(company, "2026-01-01", "981");
        mvc.perform(postJson("/api/posting-events/" + id + "/retry", "{}")
                        .header("If-Match", etag(detail))
                        .with(company.asChief()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"))
                .andExpect(jsonPath("$.attempts").value(2))
                .andExpect(jsonPath("$.errorCode").doesNotExist());
        assertThat(target.isMarked(event.documentId())).isTrue();

        mvc.perform(postJson("/api/posting-events/" + id + "/retry", "{}")
                        .header("If-Match", "\"1\"")
                        .with(company.asChief()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-POSTING-EVENT-INVALID-STATE"));
    }

    @Test
    void aRetryThatStillFailsStaysErrorWithTheNewReason() throws Exception {
        Company company = company();
        openYear(company, 2026);
        createRule(company, "2026-01-01", "981");

        Event event = publish(company, "2027-01-05", "700000", List.of(credit("982", "700000")));
        processor.processBatch();
        Map<String, Object> row = postingEvent(company.tenant(), event.eventId());
        assertThat(row.get("error_code")).isEqualTo("MEP-ACC-PERIOD-NOT-OPEN");

        mvc.perform(postJson("/api/posting-events/" + row.get("id") + "/retry", "{}")
                        .header("If-Match", "\"0\"")
                        .with(company.asChief()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ERROR"))
                .andExpect(jsonPath("$.errorCode").value("MEP-ACC-PERIOD-NOT-OPEN"))
                .andExpect(jsonPath("$.attempts").value(2));

        openYear(company, 2027);
        mvc.perform(postJson("/api/posting-events/" + row.get("id") + "/retry", "{}")
                        .header("If-Match", "\"1\"")
                        .with(company.asChief()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));
    }

    @Test
    void unbalancedOrMalformedContentIsAnErrorNotAnOutboxFailure() {
        Company company = company();
        openYear(company, 2026);
        createRule(company, "2026-01-01", "981");

        Event unbalanced = publish(company, "2026-04-02", "1000000", List.of(credit("982", "999999")));
        Event fractional = publish(company, "2026-04-03", "1000000.5", List.of(credit("982", "1000000.5")));
        Event floating = publish(company, "2026-04-04", 1000000.0, List.of(credit("982", "1000000")));
        Event unknownAccount = publish(company, "2026-04-05", "1000000", List.of(credit("98299", "1000000")));
        processor.processBatch();

        assertThat(postingEvent(company.tenant(), unbalanced.eventId()).get("error_code"))
                .isEqualTo("MEP-ACC-UNBALANCED");
        assertThat(postingEvent(company.tenant(), fractional.eventId()).get("error_code"))
                .isEqualTo("MEP-ACC-POSTING-FIELD-INVALID");
        assertThat(postingEvent(company.tenant(), floating.eventId()).get("error_code"))
                .isEqualTo("MEP-ACC-POSTING-FIELD-INVALID");
        Map<String, Object> wrongLine = postingEvent(company.tenant(), unknownAccount.eventId());
        assertThat(wrongLine.get("error_code")).isEqualTo("MEP-ACC-ACCOUNT-NOT-POSTABLE");
        assertThat(wrongLine.get("error_detail").toString())
                .as("nói dòng thứ mấy, không nêu tên trường")
                .contains("Dòng 2: ")
                .doesNotContain("lines[");
        assertThat(count(company.tenant(), "select count(*) from acc.journal_entry"))
                .isZero();
    }

    @Test
    void aTechnicalFailureRollsBackAndTheOutboxRetries() {
        Company company = company();
        openYear(company, 2026);
        createRule(company, "2026-01-01", "981");

        UUID document = UUID.randomUUID();
        target.failFor(document);
        Event event = publish(company, document, "2026-05-06", "300000", List.of(credit("982", "300000")));
        processor.processBatch();

        assertThat(outboxStatus(company.tenant(), event.eventId())).isEqualTo("PENDING");
        assertThat(count(company.tenant(), "select count(*) from acc.posting_event"))
                .isZero();
        assertThat(count(company.tenant(), "select count(*) from acc.journal_entry"))
                .as("bút toán rollback cùng lỗi của module nguồn")
                .isZero();

        target.recover(document);
        clock.setInstant(NOW.plusSeconds(3600));
        processor.processBatch();
        assertThat(postingEvent(company.tenant(), event.eventId()).get("status"))
                .isEqualTo("POSTED");
        assertThat(outboxStatus(company.tenant(), event.eventId())).isEqualTo("DONE");
    }

    @Test
    void closingAPeriodWaitsForUnhandledAndErrorEventsAndIgnoringNeedsAReason() throws Exception {
        Company company = company();
        openYear(company, 2026);
        UUID january = periodId(company, 2026, 1);

        Event event = publish(company, "2026-01-20", "400000", List.of(credit("982", "400000")));
        close(company, january, 0)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-PERIOD-HAS-PENDING"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("chờ bộ hạch toán")));

        processor.processBatch();
        Map<String, Object> row = postingEvent(company.tenant(), event.eventId());
        assertThat(row.get("error_code")).isEqualTo("MEP-ACC-POSTING-RULE-NOT-FOUND");
        close(company, january, 0)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("sự kiện hạch toán lỗi")));

        String id = row.get("id").toString();
        mvc.perform(postJson("/api/posting-events/" + id + "/ignore", "{\"reason\":\"ngắn\"}")
                        .header("If-Match", "\"0\"")
                        .with(company.asChief()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"));
        mvc.perform(postJson("/api/posting-events/" + id + "/ignore", "{\"reason\":\"Chứng từ thử, không vào sổ\"}")
                        .header("If-Match", "\"0\"")
                        .with(authentication(TestPrincipals.user(
                                company.tenant(), company.chief(), "accounting.posting-event:post"))))
                .andExpect(status().isForbidden());
        mvc.perform(postJson("/api/posting-events/" + id + "/ignore", "{\"reason\":\"Chứng từ thử, không vào sổ\"}")
                        .header("If-Match", "\"0\"")
                        .with(company.asChief()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IGNORED"))
                .andExpect(jsonPath("$.ignoreReason").value("Chứng từ thử, không vào sổ"));
        assertThat(target.isMarked(event.documentId()))
                .as("bỏ qua không đặt chứng từ nguồn sang POSTED")
                .isFalse();

        close(company, january, 0)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"));
    }

    @Test
    void ruleSelectionFollowsTheDocumentDate() {
        Company company = company();
        openYear(company, 2026);
        createRule(company, "2026-01-01", "981");
        createRule(company, "2026-07-01", "982");

        Event before = publish(company, "2026-06-30", "100", List.of(credit("982", "100")));
        Event after = publish(company, "2026-07-01", "100", List.of(credit("981", "100")));
        processor.processBatch();

        assertThat(debitAccount(company.tenant(), before.eventId())).isEqualTo("981");
        assertThat(debitAccount(company.tenant(), after.eventId())).isEqualTo("982");
    }

    // ---------------------------------------------------------------- công cụ

    private Company company() {
        UUID tenant = TenantFixtures.newTenant();
        UUID orgUnit = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        return new Company(tenant, orgUnit, UUID.randomUUID());
    }

    private void openYear(Company company, int year) {
        perform(() -> mvc.perform(
                        postJson("/api/fiscal-years", "{\"year\":" + year + "}").with(company.asChief()))
                .andExpect(status().isCreated()));
    }

    private UUID periodId(Company company, int year, int periodNo) throws Exception {
        JsonNode periods = json.readTree(mvc.perform(get("/api/fiscal-periods")
                        .param("year", String.valueOf(year))
                        .with(company.asChief()))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        return UUID.fromString(periods.get(periodNo - 1).get("id").asString());
    }

    private org.springframework.test.web.servlet.ResultActions close(Company company, UUID period, long version)
            throws Exception {
        return mvc.perform(postJson("/api/fiscal-periods/" + period + "/close", "{}")
                .header("If-Match", "\"" + version + "\"")
                .with(company.asChief()));
    }

    /** Quy tắc {@code TST-PRB}: Nợ {@code debit} theo {@code total}, Có theo từng phần tử {@code lines} (tài khoản trong phần tử). */
    private void createRule(Company company, String effectiveFrom, String debit) {
        String body = "{\"eventCode\":\"" + PostingProbeHandler.EVENT_CODE + "\",\"effectiveFrom\":\"" + effectiveFrom
                + "\",\"description\":\"Quy tắc thử\",\"lines\":["
                + "{\"side\":\"DEBIT\",\"accountCode\":\"" + debit + "\",\"amountField\":\"total\"},"
                + "{\"side\":\"CREDIT\",\"accountField\":\"line.account\",\"amountField\":\"line.amount\","
                + "\"foreachField\":\"lines\"}]}";
        perform(() -> mvc.perform(postJson("/api/posting-rules", body).with(company.asChief()))
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"0\"")));
    }

    private static Map<String, Object> credit(String account, Object amount) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("account", account);
        line.put("amount", amount);
        return line;
    }

    private Event publish(Company company, String docDate, Object total, List<Map<String, Object>> lines) {
        return publish(company, UUID.randomUUID(), docDate, total, lines);
    }

    private Event publish(
            Company company, UUID document, String docDate, Object total, List<Map<String, Object>> lines) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("documentType", PostingProbeTarget.DOCUMENT_TYPE);
        payload.put("documentId", document.toString());
        payload.put("docNo", "PRB-" + docDate.substring(0, 4) + "-000001");
        payload.put("docDate", docDate);
        payload.put("orgUnitId", company.orgUnit().toString());
        payload.put("total", total);
        payload.put("lines", lines);
        UUID eventId = TenantFixtures.asTenant(
                company.tenant(),
                () -> tx.execute(status ->
                        platform.publish(PostingProbeHandler.EVENT_TYPE, "tst.posting_probe", document, payload)));
        return new Event(Objects.requireNonNull(eventId), document);
    }

    private Map<String, Object> postingEvent(UUID tenant, UUID eventId) {
        return inTenant(
                tenant,
                () -> jdbc.sql("select * from acc.posting_event where event_id = :e")
                        .param("e", eventId)
                        .query()
                        .singleRow());
    }

    private String debitAccount(UUID tenant, UUID eventId) {
        return inTenant(
                tenant,
                () -> jdbc.sql("""
                                select l.account_code from acc.journal_line l
                                join acc.journal_entry e on e.id = l.journal_entry_id
                                where e.source_event_id = :e and l.debit > 0
                                """).param("e", eventId).query(String.class).single());
    }

    private String outboxStatus(UUID tenant, UUID eventId) {
        return inTenant(
                tenant,
                () -> jdbc.sql("select status from plt.outbox_event where id = :e")
                        .param("e", eventId)
                        .query(String.class)
                        .single());
    }

    private long count(UUID tenant, String sql) {
        return inTenant(tenant, () -> jdbc.sql(sql).query(Long.class).single());
    }

    private <T> T inTenant(UUID tenant, java.util.function.Supplier<T> action) {
        return Objects.requireNonNull(TenantFixtures.asTenant(tenant, () -> tx.execute(status -> action.get())));
    }

    private static <T> T asPoster(Company company, java.util.function.Supplier<T> action) {
        SecurityContextHolder.getContext()
                .setAuthentication(
                        TestPrincipals.user(company.tenant(), company.chief(), PostingEngine.POST_PERMISSION));
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static String etag(MvcResult result) {
        return Objects.requireNonNull(result.getResponse().getHeader("ETag"), "ETag");
    }

    private interface Call {
        void run() throws Exception;
    }

    private static void perform(Call call) {
        try {
            call.run();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Tài khoản danh mục thử 981/982 ({@code source_doc = 'test'}, như {@code LedgerTestData}). */
    private static void seedCatalog() {
        MepPostgres.jdbcAs(MepPostgres.OWNER).update("""
                insert into acc.system_account (id, code, name, account_level, parent_code, source_doc, effective_from,
                                                effective_to, created_at, created_by) values
                  (gen_random_uuid(), '981', 'Thử sổ cái Nợ', 1, null, 'test', date '2000-01-01', null, now(), gen_random_uuid()),
                  (gen_random_uuid(), '982', 'Thử sổ cái Có', 1, null, 'test', date '2000-01-01', null, now(), gen_random_uuid())
                on conflict (code) do nothing
                """);
    }
}
