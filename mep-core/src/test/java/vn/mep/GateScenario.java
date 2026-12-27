package vn.mep;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import vn.mep.inventory.InventoryApi;
import vn.mep.platform.internal.document.DocumentIntegrityJob;
import vn.mep.platform.internal.integration.IntegrationDispatchJob;
import vn.mep.platform.internal.integration.IntegrationResultJob;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.security.ServiceClient;
import vn.mep.platform.internal.tenant.TenantOperatorService;
import vn.mep.platform.internal.tenant.TenantProvisioningJob;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Nền chung của các test cổng giai đoạn chạy cả doanh nghiệp mẫu qua REST ({@link Gd2GateIT}, {@link Gd3GateIT},
 * {@link Gd4GateIT}, {@link OpeningProductionIT}): đăng ký doanh nghiệp bằng job thật, người dùng mang đúng quyền của <b>vai trò mẫu</b> đọc từ bảng
 * {@code plt}, và các bước lập, trình, duyệt, khẳng định bút toán, tồn kho.
 */
abstract class GateScenario {

    static final String MOVES = "/api/stock-moves";
    static final String PURCHASE_ORDERS = "/api/purchase-orders";
    static final String SUPPLIER_INVOICES = "/api/supplier-invoices";
    static final String SALES_ORDERS = "/api/sales-orders";
    static final String SALES_INVOICES = "/api/sales-invoices";
    static final String SALES_RETURNS = "/api/sales-returns";

    static final String VOUCHERS = "/api/journal-vouchers";
    static final String BATCHES = "/api/import-batches";

    /** Quyền nhập tệp mà vai trò mẫu của người nhập chưa có. */
    static final String[] IMPORT = {
        "platform.import-batch:read", "platform.import-batch:create", "platform.import-batch:post"
    };

    private static final String PURCHASING_MANAGER_ROLE = "Trưởng phòng mua";

    /** Người của doanh nghiệp mẫu và vai trò của họ. */
    enum Who {
        ADMIN("Quản trị doanh nghiệp"),
        SELLER("Nhân viên bán hàng"),
        SALES_MANAGER("Trưởng phòng kinh doanh"),
        BUYER("Nhân viên mua hàng"),
        BUYER_2("Nhân viên mua hàng"),
        PURCHASING_MANAGER(PURCHASING_MANAGER_ROLE),
        KEEPER("Thủ kho"),
        KEEPER_2("Thủ kho"),
        ACCOUNTANT("Kế toán viên"),
        CHIEF("Kế toán trưởng"),
        CHIEF_2("Kế toán trưởng"),
        CASHIER("Thủ quỹ"),
        DIRECTOR("Giám đốc"),
        FOREMAN("Quản đốc, kế hoạch"),
        FOREMAN_2("Quản đốc, kế hoạch"),
        HR("Nhân sự"),
        HR_MANAGER("Trưởng phòng nhân sự");

        private final String role;

        Who(String role) {
            this.role = role;
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    TenantOperatorService operator;

    @Autowired
    TenantProvisioningJob provisioning;

    @Autowired
    OutboxProcessor processor;

    @Autowired
    IntegrationDispatchJob dispatchJob;

    @Autowired
    InventoryApi inventory;

    @Autowired
    IntegrationResultJob resultJob;

    @Autowired
    DocumentIntegrityJob integrityJob;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    final Map<Who, UUID> users = new EnumMap<>(Who.class);
    final Map<Who, Set<String>> permissions = new EnumMap<>(Who.class);
    final Map<UUID, String> partnerCodes = new LinkedHashMap<>();

    UUID tenant;
    UUID org;

    /** Đăng ký doanh nghiệp mới và khởi tạo bằng job thật. */
    void registerCompany(String prefix, String name) {
        UUID admin = UUID.randomUUID();
        users.put(Who.ADMIN, admin);
        String code =
                prefix + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        tenant = asOperator(() -> operator.register(code, name, null, admin, "Quản trị"));
        provisioning.run();
    }

    /** Người dùng của mọi vai trò mẫu, thêm vai trò "Trưởng phòng mua" do quản trị doanh nghiệp tạo. Trả vai trò theo tên. */
    Map<String, UUID> createPeople() throws Exception {
        ok(
                Who.ADMIN,
                postJson(
                        "/api/roles",
                        text(body(
                                "name",
                                PURCHASING_MANAGER_ROLE,
                                "permissions",
                                List.of(
                                        "purchasing.requisition:read",
                                        "purchasing.requisition:approve",
                                        "purchasing.order:read",
                                        "purchasing.order:approve",
                                        "purchasing.price:read")))));
        Map<String, UUID> roles = new LinkedHashMap<>();
        for (JsonNode role : items(Who.ADMIN, "/api/roles?size=100")) {
            roles.put(role.get("name").asString(), id(role));
        }
        for (Who who : Who.values()) {
            if (who == Who.ADMIN) {
                continue;
            }
            UUID user = UUID.randomUUID();
            users.put(who, user);
            ok(Who.ADMIN, postJson("/api/users", text(body("userId", user, "displayName", who.role + " " + who))));
            ok(
                    Who.ADMIN,
                    postJson(
                            "/api/users/" + user + "/roles",
                            text(body("roleId", Objects.requireNonNull(roles.get(who.role), who.role)))));
        }
        return roles;
    }

    UUID customer(String code, int termDays, String creditLimit) throws Exception {
        return customer(code, null, termDays, creditLimit);
    }

    UUID customer(String code, String taxCode, int termDays, String creditLimit) throws Exception {
        UUID id = create(
                Who.SELLER,
                "/api/customers",
                body("code", code, "name", "Khách hàng " + code, "taxCode", taxCode, "paymentTermDays", termDays));
        approvePartner(Who.SALES_MANAGER, "/api/customers", id);
        // Tăng hạn mức cần người khác duyệt (ADR 0050).
        MvcResult requested = call(
                Who.SALES_MANAGER,
                put("/api/customers/" + id + "/credit-limit")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(text(body("creditLimit", creditLimit, "reason", "Hạn mức theo hợp đồng năm 2027")))
                        .header("If-Match", etag(Who.SALES_MANAGER, "/api/customers", id)));
        assertThat(requested.getResponse().getStatus()).isEqualTo(202);
        String change = Objects.requireNonNull(requested.getResponse().getHeader("Location"));
        ok(Who.CHIEF, postJson(change + "/approve", "{}").header("If-Match", etag(call(Who.CHIEF, get(change)))));
        assertAmount(read(Who.SELLER, "/api/customers", id), "creditLimit", creditLimit);
        return id;
    }

    void approvePartner(Who approver, String base, UUID id) throws Exception {
        ok(approver, approval(approver, base, id));
    }

    void flow(Map<String, UUID> roles, String docType, String name, String min, String max, Who... levels)
            throws Exception {
        List<UUID> roleIds = new ArrayList<>();
        for (Who level : levels) {
            roleIds.add(Objects.requireNonNull(roles.get(level.role)));
        }
        Map<String, Object> request =
                body("docType", docType, "name", name, "priority", 0, "active", true, "roleIds", roleIds);
        if (min != null) {
            request.put("minAmount", min);
        }
        if (max != null) {
            request.put("maxAmount", max);
        }
        ok(Who.ADMIN, postJson("/api/approval-flows", text(request)));
    }

    /** Đơn vị; pháp nhân có mã số thuế mẫu. */
    UUID unit(String code, String type, UUID parent) throws Exception {
        Map<String, Object> request = body("code", code, "name", "Đơn vị " + code, "unitType", type);
        if (parent == null) {
            request.put("taxCode", "0101234567");
        } else {
            request.put("parentId", parent);
        }
        return create(Who.ADMIN, "/api/org-units", request);
    }

    /** Dòng phiếu kế toán, số âm là bên Có. */
    static Map<String, Object> line(String account, String amount, UUID unit) {
        Map<String, Object> line = amount.startsWith("-")
                ? body("accountCode", account, "credit", amount.substring(1))
                : body("accountCode", account, "debit", amount);
        if (unit != null) {
            line.put("orgUnitId", unit);
        }
        return line;
    }

    static Map<String, Object> voucherBody(String day, String text, UUID unit, Object... lines) {
        return body("orgUnitId", unit, "docDate", day, "description", text, "lines", List.of(lines));
    }

    void voucher(String day, String text, UUID unit, Object... lines) throws Exception {
        UUID voucher = submitted(Who.ACCOUNTANT, VOUCHERS, voucherBody(day, text, unit, lines));
        approve(Who.CHIEF, VOUCHERS, voucher, "POSTED");
    }

    MvcResult rawUpload(Who who, String kind, String csv) throws Exception {
        return callAs(
                who,
                post(BATCHES)
                        .param("kind", kind)
                        .param("fileName", kind.toLowerCase(java.util.Locale.ROOT) + ".csv")
                        .contentType(MediaType.parseMediaType("text/csv"))
                        .content(csv.getBytes(StandardCharsets.UTF_8)),
                IMPORT);
    }

    JsonNode upload(Who who, String kind, String csv) throws Exception {
        MvcResult staged = rawUpload(who, kind, csv);
        assertThat(staged.getResponse().getStatus()).as(content(staged)).isEqualTo(201);
        return tree(staged);
    }

    void load(Who who, String kind, String csv) throws Exception {
        MvcResult staged = rawUpload(who, kind, csv);
        assertThat(staged.getResponse().getStatus()).as(content(staged)).isEqualTo(201);
        JsonNode batch = tree(staged);
        assertThat(batch.get("errorRows").asInt()).as(batch.toString()).isZero();
        MvcResult committed = callAs(
                who, postJson(BATCHES + "/" + id(batch) + "/commit", "{}").header("If-Match", etag(staged)), IMPORT);
        assertThat(committed.getResponse().getStatus()).as(content(committed)).isEqualTo(200);
    }

    static Map<String, Object> fromSource(String type, UUID source, String day, Object... lines) {
        return body("sourceDocType", type, "sourceDocId", source, "docDate", day, "lines", List.of(lines));
    }

    /** Worker gửi việc, gateway trả số hóa đơn, worker áp kết quả rồi hạch toán. */
    void issue(String docType, UUID document, String number, String day) throws Exception {
        byte[] xml = ("<HDon>" + number + "</HDon>").getBytes(StandardCharsets.UTF_8);
        Map<String, Object> result = body(
                "outcome",
                "SUCCEEDED",
                "einvoice",
                body("series", "1C27TAA", "number", number, "issuedOn", day, "lookupCode", "TRA" + number),
                "documentBase64",
                Base64.getEncoder().encodeToString(xml),
                "documentSha256",
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(xml)));
        answer(docType, document, result);
        String base = "SALES_INVOICE".equals(docType) ? SALES_INVOICES : SALES_RETURNS;
        JsonNode issued = assertStatus(Who.ACCOUNTANT, base, document, "POSTED");
        assertThat(issued.get("einvoiceStatus").asString()).isEqualTo("ISSUED");
        assertThat(issued.get("einvoiceNo").asString()).isEqualTo(number);
    }

    /** Nhà cung cấp hóa đơn từ chối dứt khoát hóa đơn bán. */
    void reject(UUID invoice, String error) throws Exception {
        answer("SALES_INVOICE", invoice, body("outcome", "FAILED", "error", error));
        assertThat(assertStatus(Who.ACCOUNTANT, SALES_INVOICES, invoice, "APPROVED")
                        .get("einvoiceStatus")
                        .asString())
                .isEqualTo("FAILED");
    }

    /** Worker gửi việc của chứng từ, gateway trả {@code result}, worker áp kết quả rồi hạch toán. */
    private void answer(String docType, UUID document, Map<String, Object> result) throws Exception {
        dispatchJob.run();
        Map<String, Object> job = inTenant(() -> jdbc.sql(
                        "select id, status from plt.integration_job where source_doc_type = :t and source_doc_id = :d")
                .param("t", docType)
                .param("d", document)
                .query()
                .singleRow());
        assertThat(job.get("status")).isEqualTo("SENT");
        MvcResult accepted = mvc.perform(postJson("/api/integration/jobs/" + job.get("id") + "/result", text(result))
                        .with(authentication(new MepAuthenticationToken(
                                new ServiceClient("mep-integration", Set.of("integration.callback:write"))))))
                .andReturn();
        assertThat(accepted.getResponse().getStatus()).as(content(accepted)).isEqualTo(204);
        resultJob.run();
        drain();
    }

    /** Bút toán của chứng từ, cộng theo tài khoản (và đối tượng), Nợ dương Có âm. */
    void assertEntry(String docType, UUID document, String... lines) {
        List<String> actual = inTenant(() -> jdbc.sql("""
                        select jl.account_code, jl.partner_id, sum(jl.debit - jl.credit) as amount
                        from acc.journal_line jl join acc.journal_entry je on je.id = jl.journal_entry_id
                        where je.source_doc_type = :t and je.source_doc_id = :d
                        group by jl.account_code, jl.partner_id
                        """)
                .param("t", docType)
                .param("d", document)
                .query((rs, i) ->
                        account(rs.getString(1), rs.getObject(2, UUID.class)) + " " + plain(rs.getBigDecimal(3)))
                .list());
        assertThat(actual).as("bút toán của %s", docType).containsExactlyInAnyOrder(lines);
    }

    Map<String, String> ledgerBalances() {
        Map<String, String> balances = new TreeMap<>();
        inTenant(() -> jdbc.sql(
                                "select account_code, partner_id, sum(debit - credit) from acc.journal_line group by 1, 2")
                        .query((rs, i) -> Map.entry(
                                account(rs.getString(1), rs.getObject(2, UUID.class)), plain(rs.getBigDecimal(3))))
                        .list())
                .forEach(row -> balances.put(row.getKey(), row.getValue()));
        return balances;
    }

    String account(String code, UUID partner) {
        return partner == null ? code : code + ":" + partnerCodes.get(partner);
    }

    long entryCount() {
        return count("select count(*) from acc.journal_entry");
    }

    long count(String sql) {
        return inTenant(() -> jdbc.sql(sql).query(Long.class).single());
    }

    void assertStock(UUID item, UUID warehouse, String quantity, String reserved, String available, String value)
            throws Exception {
        JsonNode rows = items(Who.ACCOUNTANT, "/api/stock-balances?itemId=" + item + "&warehouseId=" + warehouse);
        assertThat(rows.size()).isEqualTo(1);
        assertAmount(rows.get(0), "quantity", quantity);
        assertAmount(rows.get(0), "reservedQuantity", reserved);
        assertAmount(rows.get(0), "availableQuantity", available);
        assertAmount(rows.get(0), "value", value);
    }

    /** Phát sinh, còn mở và hạn của khoản công nợ do chứng từ sinh ra. */
    String openItem(UUID partner, UUID document) throws Exception {
        for (JsonNode item : items(Who.ACCOUNTANT, "/api/open-items?size=100&partnerId=" + partner)) {
            if (item.get("sourceDocId").asString().equals(document.toString())) {
                return plain(new BigDecimal(item.get("amount").asString())) + " "
                        + plain(new BigDecimal(item.get("openAmount").asString())) + " "
                        + item.get("dueDate").asString();
            }
        }
        throw new AssertionError("Không có khoản mở của chứng từ " + document);
    }

    void assertOrderLine(Who who, String base, UUID order, UUID item, String field, String expected) throws Exception {
        for (JsonNode line : read(who, base, order).get("lines")) {
            if (line.get("itemId").asString().equals(item.toString())) {
                assertAmount(line, field, expected);
                return;
            }
        }
        throw new AssertionError("Đơn không có dòng của mặt hàng " + item);
    }

    static void assertAmount(JsonNode node, String field, String expected) {
        assertThat(new BigDecimal(node.get(field).asString())).as(field).isEqualByComparingTo(expected);
    }

    static BigDecimal amount(JsonNode node, String field) {
        return new BigDecimal(node.get(field).asString());
    }

    static boolean isNull(JsonNode node, String field) {
        return node.get(field) == null || node.get(field).isNull();
    }

    JsonNode assertStatus(Who who, String base, UUID id, String status) throws Exception {
        JsonNode view = read(who, base, id);
        assertThat(view.get("status").asString()).as(base).isEqualTo(status);
        return view;
    }

    /**
     * Các nhóm của báo cáo doanh thu đúng thứ tự, mỗi nhóm {@code "<mã hoặc -> <thuần> <giá vốn> <lãi gộp> <%>[ <số lượng>]"}, rồi dòng
     * tổng cùng dạng không có mã.
     */
    void assertSales(String from, String to, String groupBy, String total, String... groups) throws Exception {
        JsonNode report =
                tree(call(Who.CHIEF, get("/api/reports/sales?from=" + from + "&to=" + to + "&groupBy=" + groupBy)));
        List<String> actual = new ArrayList<>();
        for (JsonNode row : report.get("rows").get("items")) {
            String code = isNull(row, "code") ? "-" : row.get("code").asString();
            String quantity = isNull(row, "quantity")
                    ? ""
                    : " " + plain(new BigDecimal(row.get("quantity").asString()));
            actual.add(code + " " + salesAmounts(row.get("amounts")) + quantity);
        }
        assertThat(actual).as("doanh thu theo %s", groupBy).containsExactly(groups);
        assertThat(salesAmounts(report.get("total"))).as("tổng").isEqualTo(total);
    }

    private static String salesAmounts(JsonNode amounts) {
        return Stream.of("netRevenue", "cost", "grossProfit", "grossMarginPercent")
                .map(field -> isNull(amounts, field) ? "-" : amounts.get(field).asString())
                .collect(Collectors.joining(" "));
    }

    /**
     * Đối chiếu doanh thu với sổ cái: doanh thu khớp {@code revenue}; giá vốn {@code "<báo cáo> <lệch thời điểm> <vượt mức> <632>"}; không
     * phần nào chưa giải thích được; {@code uninvoiced} là {@code "<số dòng> <giá vốn>"} đã giao chưa lên hóa đơn.
     */
    void assertSalesReconciled(String from, String to, String revenue, String cost, String uninvoiced)
            throws Exception {
        JsonNode result = tree(call(Who.CHIEF, get("/api/reports/sales/reconciliation?from=" + from + "&to=" + to)));
        assertThat(texts(result.get("revenue"), "report", "ledger", "difference"))
                .as("doanh thu %s – %s", from, to)
                .isEqualTo(revenue + " " + revenue + " 0");
        assertThat(texts(result.get("cost"), "report", "timingDifference", "excessCost", "ledger", "difference"))
                .as("giá vốn %s – %s", from, to)
                .isEqualTo(cost + " 0");
        assertThat(result.get("uninvoiced").get("lines").asInt() + " "
                        + result.get("uninvoiced").get("cost").asString())
                .isEqualTo(uninvoiced);
    }

    /** Một báo cáo xem bằng quyền Kế toán trưởng. */
    JsonNode report(String uri) throws Exception {
        MvcResult result = call(Who.CHIEF, get("/api/reports/" + uri));
        assertThat(result.getResponse().getStatus()).as(uri).isEqualTo(200);
        return tree(result);
    }

    /** Các dòng của một báo cáo: {@code "<mã> <số>…"}, số lấy ở {@code amounts} khi dòng có, bỏ số 0 thừa sau dấu phẩy. */
    static List<String> reportRows(JsonNode report, String... fields) {
        List<String> rows = new ArrayList<>();
        for (JsonNode row : report.get("rows").get("items")) {
            rows.add((isNull(row, "code") ? "-" : row.get("code").asString()) + " "
                    + figures(row.has("amounts") ? row.get("amounts") : row, fields));
        }
        return rows;
    }

    static String figures(JsonNode amounts, String... fields) {
        return Stream.of(fields)
                .map(field -> isNull(amounts, field)
                        ? "-"
                        : plain(new BigDecimal(amounts.get(field).asString())))
                .collect(Collectors.joining(" "));
    }

    /** Giá trị tồn cuối kỳ trên báo cáo vòng quay bằng giá trị tồn mà kho tính cho cùng ngày. */
    void assertTurnoverMatchesValuation(String fromMonth, String toMonth) throws Exception {
        JsonNode turnover = report(
                "inventory-turnover?groupBy=WAREHOUSE&fromMonth=" + fromMonth + "-01&toMonth=" + toMonth + "-01");
        LocalDate end = LocalDate.parse(turnover.get("to").asString());
        BigDecimal valued = inTenant(() -> inventory.valuation(end).stream()
                .map(InventoryApi.StockValue::value)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
        assertThat(new BigDecimal(turnover.get("total").get("closingValue").asString()))
                .as("giá trị tồn cuối %s", end)
                .isEqualByComparingTo(valued);
    }

    private static String texts(JsonNode node, String... fields) {
        return Stream.of(fields).map(field -> node.get(field).asString()).collect(Collectors.joining(" "));
    }

    void assertRefused(MvcResult result, String code) throws Exception {
        assertThat(tree(result).get("code").asString()).as(content(result)).isEqualTo(code);
    }

    /** Lập, trình hoặc duyệt phải bị từ chối bằng {@code code}; bản nháp bị xóa để không ảnh hưởng nghiệp vụ sau. */
    void refused(Who maker, Who approver, String base, String path, Map<String, Object> request, String code)
            throws Exception {
        MvcResult created = call(maker, postJson(path, text(request)));
        if (failed(created)) {
            assertRefused(created, code);
            return;
        }
        UUID id = id(tree(created));
        MvcResult submitted = call(maker, postJson(base + "/" + id + "/submit", "{}"));
        if (failed(submitted)) {
            assertRefused(submitted, code);
            discard(maker, base, id);
        } else {
            refusedApproval(maker, approver, base, id, code);
        }
    }

    /** Chứng từ đang chờ duyệt bị từ chối lúc duyệt bằng {@code code}, trả về nháp rồi xóa. */
    void refusedApproval(Who maker, Who approver, String base, UUID id, String code) throws Exception {
        assertRefused(call(approver, approval(approver, base, id)), code);
        ok(
                approver,
                postJson(base + "/" + id + "/return", text(body("comment", "Không đủ số lượng")))
                        .header("If-Match", etag(approver, base, id)));
        discard(maker, base, id);
    }

    void discard(Who maker, String base, UUID id) throws Exception {
        MvcResult deleted = call(maker, delete(base + "/" + id).header("If-Match", etag(maker, base, id)));
        assertThat(deleted.getResponse().getStatus()).as(content(deleted)).isEqualTo(204);
    }

    String updatesVersion(Who who) throws Exception {
        return tree(call(who, get("/api/updates"))).get("version").asString();
    }

    /** Các id đã đổi của một chủ đề, {@code null} là mọi chủ đề. */
    List<UUID> changedIds(Who who, String since, String topic) throws Exception {
        JsonNode updates = tree(call(who, get("/api/updates").param("since", since)));
        assertThat(updates.get("reset").asBoolean()).isFalse();
        List<UUID> ids = new ArrayList<>();
        for (JsonNode change : updates.get("changes")) {
            if (topic == null || topic.equals(change.get("topic").asString())) {
                change.get("ids").forEach(id -> ids.add(UUID.fromString(id.asString())));
            }
        }
        return ids;
    }

    UUID create(Who who, String path, Map<String, Object> request) throws Exception {
        return id(ok(who, postJson(path, text(request))));
    }

    UUID submitted(Who maker, String base, Map<String, Object> request) throws Exception {
        return submitted(maker, base, base, request);
    }

    UUID submitted(Who maker, String base, String path, Map<String, Object> request) throws Exception {
        UUID id = create(maker, path, request);
        submit(maker, base, id);
        return id;
    }

    /** Trình chứng từ; mọi loại chứng từ chờ duyệt phải hiện ở lần hỏi {@code GET /api/updates} kế tiếp (ADR 0007). */
    void submit(Who maker, String base, UUID id) throws Exception {
        String since = updatesVersion(maker);
        ok(maker, postJson(base + "/" + id + "/submit", "{}"));
        assertThat(changedIds(maker, since, null))
                .as("%s chờ duyệt có trong /api/updates", base)
                .contains(id);
    }

    JsonNode approve(Who approver, String base, UUID id, String status) throws Exception {
        JsonNode result = ok(approver, approval(approver, base, id));
        JsonNode view = head(result);
        assertThat(view.get("status").asString())
                .as("%s sau khi %s duyệt", base, approver)
                .isEqualTo(status);
        return view;
    }

    MockHttpServletRequestBuilder approval(Who reader, String base, UUID id) throws Exception {
        return postJson(base + "/" + id + "/approve", "{}").header("If-Match", etag(reader, base, id));
    }

    JsonNode update(Who who, String base, UUID id, Map<String, Object> request) throws Exception {
        return ok(
                who,
                put(base + "/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(text(request))
                        .header("If-Match", etag(who, base, id)));
    }

    JsonNode read(Who who, String base, UUID id) throws Exception {
        return ok(who, get(base + "/" + id));
    }

    JsonNode items(Who who, String uri) throws Exception {
        return ok(who, get(uri)).get("items");
    }

    String etag(Who who, String base, UUID id) throws Exception {
        return etag(call(who, get(base + "/" + id)));
    }

    static String etag(MvcResult result) throws Exception {
        return Objects.requireNonNull(result.getResponse().getHeader("ETag"), () -> "Thiếu ETag");
    }

    JsonNode ok(Who who, MockHttpServletRequestBuilder request) throws Exception {
        MvcResult result = call(who, request);
        assertThat(failed(result))
                .as(
                        "%s %s %s: %s",
                        who,
                        result.getRequest().getMethod(),
                        result.getRequest().getRequestURI(),
                        content(result))
                .isFalse();
        return tree(result);
    }

    MvcResult call(Who who, MockHttpServletRequestBuilder request) throws Exception {
        return callAs(who, request);
    }

    MvcResult callAs(Who who, MockHttpServletRequestBuilder request, String... extraPermissions) throws Exception {
        Set<String> granted = new HashSet<>(permissionsOf(who));
        granted.addAll(List.of(extraPermissions));
        return mvc.perform(request.with(
                        authentication(TestPrincipals.user(tenant, Objects.requireNonNull(users.get(who)), granted))))
                .andReturn();
    }

    /** Quyền đọc từ bảng {@code plt} theo vai trò đã giao, không cấp tay. */
    Set<String> permissionsOf(Who who) {
        return permissions.computeIfAbsent(
                who,
                w -> new HashSet<>(inTenant(() -> jdbc.sql("""
                                select p.code
                                from plt.user_role ur
                                join plt.role_permission rp on rp.tenant_id = ur.tenant_id and rp.role_id = ur.role_id
                                join plt.permission p on p.id = rp.permission_id
                                where ur.user_id = :user
                                """)
                        .param("user", users.get(w))
                        .query(String.class)
                        .list())));
    }

    static boolean failed(MvcResult result) {
        return result.getResponse().getStatus() >= 300;
    }

    static String content(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    JsonNode tree(MvcResult result) throws Exception {
        return json.readTree(content(result));
    }

    String text(Map<String, Object> request) {
        return json.writeValueAsString(request);
    }

    static Map<String, Object> body(Object... pairs) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            values.put((String) pairs[i], pairs[i + 1]);
        }
        return values;
    }

    /** Phần đầu của phản hồi gồm đầu và chi tiết: lệnh kèm danh sách thiếu vật tư, bảng công kèm dòng, đợt chi kèm dòng. */
    private static JsonNode head(JsonNode view) {
        for (String field : List.of("order", "header", "payout")) {
            if (view.has(field)) {
                return view.get(field);
            }
        }
        return view;
    }

    static UUID id(JsonNode view) {
        return UUID.fromString(head(view).get("id").asString());
    }

    static UUID lineOf(JsonNode document, UUID item) {
        for (JsonNode line : document.get("lines")) {
            if (line.get("itemId").asString().equals(item.toString())) {
                return id(line);
            }
        }
        throw new AssertionError("Chứng từ không có dòng của mặt hàng " + item);
    }

    static UUID movedLine(JsonNode lines, UUID move, UUID item) {
        for (JsonNode line : lines) {
            if (line.get("stockMoveId").asString().equals(move.toString())
                    && line.get("itemId").asString().equals(item.toString())) {
                return id(line);
            }
        }
        throw new AssertionError("Không có dòng của phiếu kho " + move);
    }

    /** Đặt đồng hồ về 10 giờ sáng (giờ Việt Nam) của ngày nghiệp vụ. */
    void on(String day) {
        clock.setInstant(LocalDate.parse(day).atTime(3, 0).toInstant(ZoneOffset.UTC));
    }

    void drain() {
        while (processor.processBatch() > 0) {
            // xử lý hết sự kiện đang chờ
        }
    }

    static String plain(BigDecimal value) {
        return value.signum() == 0 ? "0" : value.stripTrailingZeros().toPlainString();
    }

    <T> T inTenant(Supplier<T> action) {
        return Objects.requireNonNull(TenantFixtures.asTenant(tenant, () -> tx.execute(status -> action.get())));
    }

    static <T> T asOperator(Supplier<T> action) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new MepAuthenticationToken(
                new ServiceClient("mep-ops", Set.of("operator.tenant:create", "operator.tenant:update"))));
        SecurityContextHolder.setContext(context);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
