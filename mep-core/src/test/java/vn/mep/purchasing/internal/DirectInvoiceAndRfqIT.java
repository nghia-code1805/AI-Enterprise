package vn.mep.purchasing.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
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
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.partner.SupplierService;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.masterdata.internal.warehouse.WarehouseService;
import vn.mep.platform.internal.document.DocumentIntegrityJob;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.kernel.TenantInitializer;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.SqlStates;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Hóa đơn mua không qua kho và yêu cầu báo giá (GĐ 2 lát 5c, thiết kế GĐ 2 mục 5.1, 5.3 và 19) qua API thật: PUR-SVC ghi chi phí theo từng
 * dòng, FA-ACQ ghi nguyên giá và tạo mỗi dòng một thẻ khấu hao được, tài khoản không hạch toán được thì nằm ở hàng đợi lỗi và không có thẻ;
 * yêu cầu báo giá ghi giá, so sánh, chọn nhà cung cấp thành đúng một đơn mua nháp.
 */
@MepWorkerIntegrationTest
class DirectInvoiceAndRfqIT {

    private static final Instant NOW = Instant.parse("2026-06-15T03:00:00Z");
    private static final String DAY = "2026-06-15";

    private static final String[] MASTER = {
        "masterdata.uom:create",
        "masterdata.item:create",
        "masterdata.warehouse:create",
        "masterdata.supplier:create",
        "accounting.period:create"
    };
    private static final String[] BUYER = {
        "purchasing.rfq:read",
        "purchasing.rfq:create",
        "purchasing.rfq:update",
        "purchasing.requisition:read",
        "purchasing.requisition:create",
        "purchasing.order:read",
        "purchasing.order:create",
        "purchasing.price:read"
    };
    private static final String[] MANAGER = {"purchasing.requisition:read", "purchasing.requisition:approve"};
    private static final String[] ACCOUNTANT = {
        "purchasing.supplier-invoice:read",
        "purchasing.supplier-invoice:create",
        "purchasing.price:read",
        "accounting.fixed-asset:read",
        "accounting.depreciation:read",
        "accounting.depreciation:create"
    };
    private static final String[] CHIEF = {
        "purchasing.supplier-invoice:read", "purchasing.supplier-invoice:approve", "purchasing.price:read"
    };

    @Autowired
    SupplierService suppliers;

    @Autowired
    UomService uoms;

    @Autowired
    ItemService items;

    @Autowired
    WarehouseService warehouses;

    @Autowired
    FiscalPeriodService periods;

    @Autowired
    List<TenantInitializer> initializers;

    @Autowired
    OutboxProcessor processor;

    @Autowired
    DocumentIntegrityJob integrityJob;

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

    private record Company(
            UUID tenant,
            UUID org,
            UUID workshop,
            UUID uom,
            UUID goods,
            UUID raw,
            UUID warehouse,
            UUID supplier,
            UUID otherSupplier,
            UUID buyer,
            UUID manager,
            UUID accountant,
            UUID chief) {}

    /** Một phản hồi HTTP: mã, thân JSON, ETag. */
    private record Reply(
            int status, JsonNode body, @Nullable String etag) {

        String code() {
            return body.path("code").asString("");
        }

        String text(String field) {
            return body.path(field).asString("");
        }
    }

    @BeforeEach
    void setUp() {
        clock.setInstant(NOW);
    }

    @Test
    void aServiceInvoicePostsEachExpenseLineToItsAccountAndUnit() {
        Company c = company("DV");
        Reply invoice = createInvoice(
                c,
                "DV-0001",
                "SERVICE",
                "\"serviceLines\":[" + serviceLine("Tiền điện phân xưởng", "6277", c.workshop(), "3000000", "STANDARD")
                        + "," + serviceLine("Tư vấn", "6427", c.org(), "1000000", "EXEMPT") + "]");
        assertThat(invoice.status()).as(invoice.body().toString()).isEqualTo(201);
        assertThat(invoice.text("totalAmount"))
                .as("4.000.000 cộng thuế 10% của dòng đầu")
                .isEqualTo("4300000");
        assertThat(invoice.text("kind")).isEqualTo("SERVICE");
        UUID id = approved(c, invoice);

        processor.processBatch();
        assertThat(postingStatus(c, id)).isEqualTo("POSTED");
        assertThat(entryLines(c, id))
                .extracting(row -> row.get("account_code") + " " + signed(row) + " " + row.get("org_unit_id"))
                .contains("6277 3000000 " + c.workshop(), "6427 1000000 " + c.org())
                .hasSize(4);
        assertThat(entryLines(c, id))
                .extracting(row -> row.get("account_code") + " " + signed(row))
                .contains("1331 300000", "331 -4300000");
        Map<String, Object> openItem =
                one(c, "select open_amount, due_date from acc.open_item where source_doc_id = :id", id);
        assertThat((BigDecimal) openItem.get("open_amount")).isEqualByComparingTo("4300000");
        assertThat(openItem.get("due_date"))
                .as("hạn 30 ngày của nhà cung cấp")
                .isEqualTo(java.sql.Date.valueOf(LocalDate.parse(DAY).plusDays(30)));
        assertThat(call(c, c.chief(), get("/api/supplier-invoices/" + id), CHIEF)
                        .text("status"))
                .isEqualTo("POSTED");

        assertThatThrownBy(() -> inTenant(
                        c,
                        () -> jdbc.sql("update pur.supplier_invoice_service_line set amount = 1"
                                        + " where supplier_invoice_id = :id")
                                .param("id", id)
                                .update()))
                .as("dòng của hóa đơn đã ghi sổ không sửa được, kể cả bằng SQL")
                .satisfies(e -> assertThat(SqlStates.of(e)).contains("MEP02"));
        assertThat(call(c, UUID.randomUUID(), get("/api/supplier-invoices/" + id), "purchasing.supplier-invoice:read")
                        .body()
                        .path("serviceLines")
                        .path(0)
                        .path("amount")
                        .isNull())
                .as("tiền ẩn với người thiếu purchasing.price:read")
                .isTrue();
        assertNoIntegrityIssue(c);
    }

    @Test
    void anAssetInvoiceCreatesOneDepreciableCardPerLine() {
        Company c = company("TS");
        Reply invoice = createInvoice(
                c,
                "TS-0001",
                "ASSET",
                "\"assetLines\":[" + assetLine("Máy cưa CNC", c.workshop(), "211", "2141", "6274", 60, "600000000")
                        + "," + assetLine("Máy khoan", c.workshop(), "211", "2141", "6274", 40, "40000000") + "]");
        assertThat(invoice.status()).as(invoice.body().toString()).isEqualTo(201);
        UUID id = approved(c, invoice);
        assertThat(count(c, "select count(*) from acc.fixed_asset"))
                .as("chưa ghi sổ thì chưa có thẻ")
                .isZero();

        processor.processBatch();
        assertThat(postingStatus(c, id)).isEqualTo("POSTED");
        assertThat(entryLines(c, id))
                .extracting(row -> row.get("account_code") + " " + signed(row))
                .containsExactlyInAnyOrder("211 600000000", "211 40000000", "1332 64000000", "331 -704000000");
        List<Map<String, Object>> cards = inTenant(
                c,
                () -> jdbc.sql("select code, original_cost as cost, useful_life_months, source_doc_type, acquisition_id"
                                + " from acc.fixed_asset where source_doc_id = :id order by code")
                        .param("id", id)
                        .query()
                        .listOfRows());
        assertThat(cards)
                .extracting(row -> row.get("code") + " " + row.get("cost") + " " + row.get("useful_life_months") + " "
                        + row.get("source_doc_type") + " " + row.get("acquisition_id"))
                .containsExactly(
                        "HDMV-2026-000001-1 600000000 60 SUPPLIER_INVOICE null",
                        "HDMV-2026-000001-2 40000000 40 SUPPLIER_INVOICE null");

        // Khấu hao từ tháng sau tháng đưa vào sử dụng: 600.000.000/60 + 40.000.000/40 = 11.000.000.
        clock.setInstant(Instant.parse("2026-07-31T03:00:00Z"));
        Reply run = call(
                c,
                c.accountant(),
                postJson("/api/depreciation-runs", "{\"orgUnitId\":\"" + c.org() + "\",\"year\":2026,\"month\":7}"),
                ACCOUNTANT);
        assertThat(run.status()).as(run.body().toString()).isEqualTo(201);
        BigDecimal total = BigDecimal.ZERO;
        for (JsonNode line : run.body().path("lines").values()) {
            total = total.add(new BigDecimal(line.path("amount").asString()));
        }
        assertThat(total).isEqualByComparingTo("11000000");
        assertNoIntegrityIssue(c);
    }

    @Test
    void anAssetWhoseDepreciationAccountsCannotBePostedStaysInTheErrorQueueWithoutACard() {
        Company c = company("TL");
        // 214 là tài khoản tổng hợp: qua được kiểm nhóm số hiệu của mua hàng, nhưng kế toán không hạch toán được.
        UUID id = approved(
                c,
                createInvoice(
                        c,
                        "TL-0001",
                        "ASSET",
                        "\"assetLines\":[" + assetLine("Máy tiện", c.workshop(), "211", "214", "6274", 60, "100000000")
                                + "]"));
        processor.processBatch();
        assertThat(postingStatus(c, id))
                .startsWith("ERROR")
                .contains("MEP-ACC-ACCOUNT-NOT-POSTABLE", "214")
                .doesNotContain("\"211\"");
        assertThat(count(c, "select count(*) from acc.fixed_asset")).isZero();
        assertThat(entryLines(c, id)).isEmpty();
        assertThat(call(c, c.chief(), get("/api/supplier-invoices/" + id), CHIEF)
                        .text("status"))
                .isEqualTo("APPROVED");
    }

    @Test
    void linesOfAnotherKindWrongAccountsAndAKindChangeAreRejected() {
        Company c = company("SL");
        String service = serviceLine("Tiền điện", "6277", c.workshop(), "3000000", "STANDARD");
        assertInvalid(createInvoice(c, "SL-1", "GOODS", "\"serviceLines\":[" + service + "]"), "serviceLines");
        assertInvalid(createInvoice(c, "SL-1", "SERVICE", "\"serviceLines\":[]"), "serviceLines");
        assertInvalid(
                createInvoice(
                        c,
                        "SL-1",
                        "SERVICE",
                        "\"serviceLines\":[" + serviceLine("Tiền điện", "331", c.org(), "1000.5", "STANDARD") + "]"),
                "serviceLines[0].expenseAccount",
                "serviceLines[0].amount");
        assertInvalid(
                createInvoice(
                        c,
                        "SL-1",
                        "ASSET",
                        "\"assetLines\":[" + assetLine("Máy", UUID.randomUUID(), "156", "2141", "6274", 0, "1000")
                                + "]"),
                "assetLines[0].assetOrgUnitId",
                "assetLines[0].assetAccount",
                "assetLines[0].usefulLifeMonths");

        Reply draft = createInvoice(c, "SL-1", "SERVICE", "\"serviceLines\":[" + service + "]");
        assertThat(draft.status()).isEqualTo(201);
        Reply changed = call(
                c,
                c.accountant(),
                put("/api/supplier-invoices/" + draft.text("id"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invoiceBody(
                                c,
                                "SL-1",
                                "ASSET",
                                "\"assetLines\":[" + assetLine("Máy", c.org(), "211", "2141", "6274", 12, "1000")
                                        + "]"))
                        .header("If-Match", Objects.requireNonNull(draft.etag())),
                ACCOUNTANT);
        assertInvalid(changed, "kind");
    }

    @Test
    void anRfqComparesQuotesAndBecomesExactlyOneDraftOrder() {
        Company c = company("BG");
        UUID requisition = approvedRequisition(c);
        Reply rfq = call(
                c,
                c.buyer(),
                postJson(
                        "/api/rfqs",
                        "{\"code\":\"BG-01\",\"orgUnitId\":\"" + c.org() + "\",\"description\":\"Hỏi giá gỗ\","
                                + "\"requisitionId\":\"" + requisition + "\",\"supplierIds\":[\"" + c.supplier()
                                + "\",\"" + c.otherSupplier() + "\"]}"),
                BUYER);
        assertThat(rfq.status()).as(rfq.body().toString()).isEqualTo(201);
        String id = rfq.text("id");
        assertThat(rfq.body().path("lines").size())
                .as("dòng chép từ đề nghị mua")
                .isEqualTo(2);
        String lineOne = rfq.body().path("lines").path(0).path("id").asString();
        String lineTwo = rfq.body().path("lines").path(1).path("id").asString();
        assertThat(call(
                                c,
                                c.buyer(),
                                postJson(
                                        "/api/rfqs",
                                        "{\"code\":\"bg-01\",\"orgUnitId\":\"" + c.org()
                                                + "\",\"description\":\"Trùng mã\",\"lines\":[{\"itemId\":\""
                                                + c.goods() + "\",\"uomId\":\"" + c.uom()
                                                + "\",\"quantity\":\"1\"}],\"supplierIds\":[\"" + c.supplier()
                                                + "\"]}"),
                                BUYER)
                        .code())
                .isEqualTo("MEP-PUR-RFQ-CODE-TAKEN");

        // Nhà cung cấp thứ nhất chỉ báo một dòng, thứ hai báo đủ: 8 × 1.000.000 + 100 × 20.000 = 10.000.000.
        Reply first = quote(c, id, c.supplier(), rfq.etag(), quoteLine(lineOne, "900000"));
        assertThat(first.status()).as(first.body().toString()).isEqualTo(200);
        assertThat(quote(c, id, c.otherSupplier(), rfq.etag(), quoteLine(lineOne, "1"))
                        .code())
                .as("ETag cũ sau khi có báo giá mới")
                .isEqualTo("MEP-API-CONFLICT");
        Reply second = quote(
                c,
                id,
                c.otherSupplier(),
                first.etag(),
                quoteLine(lineOne, "1000000") + "," + quoteLine(lineTwo, "20000"));
        JsonNode compared = second.body().path("suppliers");
        assertThat(compared.path(0).path("complete").asBoolean()).isFalse();
        assertThat(compared.path(1).path("complete").asBoolean()).isTrue();
        assertThat(new BigDecimal(compared.path(1).path("amount").asString())).isEqualByComparingTo("10000000");
        Reply hidden = call(c, UUID.randomUUID(), get("/api/rfqs/" + id), "purchasing.rfq:read");
        assertThat(hidden.body().path("suppliers").path(1).path("amount").isNull())
                .as("giá ẩn với người thiếu purchasing.price:read")
                .isTrue();
        assertThat(hidden.body()
                        .path("suppliers")
                        .path(1)
                        .path("quotes")
                        .path(0)
                        .path("unitPrice")
                        .isNull())
                .isTrue();

        Reply dropped = call(
                c,
                c.buyer(),
                put("/api/rfqs/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"description\":\"Hỏi giá gỗ\",\"supplierIds\":[\"" + c.supplier() + "\"]}")
                        .header("If-Match", Objects.requireNonNull(second.etag())),
                BUYER);
        assertThat(dropped.code()).as("không bỏ nơi đã báo giá").isEqualTo("MEP-PUR-RFQ-INVALID");

        assertThat(close(c, id, c.supplier(), second.etag()).code())
                .as("nhà cung cấp chưa báo đủ")
                .isEqualTo("MEP-PUR-RFQ-INVALID");
        Reply closed = close(c, id, c.otherSupplier(), second.etag());
        assertThat(closed.status()).as(closed.body().toString()).isEqualTo(200);
        assertThat(closed.text("status")).isEqualTo("CLOSED");
        String orderId = closed.text("purchaseOrderId");
        Reply order = call(c, c.buyer(), get("/api/purchase-orders/" + orderId), BUYER);
        assertThat(order.text("status")).isEqualTo("DRAFT");
        assertThat(order.text("supplierId")).isEqualTo(c.otherSupplier().toString());
        assertThat(order.text("requisitionId")).isEqualTo(requisition.toString());
        assertThat(order.text("rfqId")).isEqualTo(id);
        assertThat(new BigDecimal(order.text("amount"))).isEqualByComparingTo("10000000");
        assertThat(close(c, id, c.otherSupplier(), closed.etag()).code()).isEqualTo("MEP-PUR-RFQ-NOT-OPEN");

        // Xóa đơn nháp thì chọn lại được.
        assertThat(call(
                                c,
                                c.buyer(),
                                delete("/api/purchase-orders/" + orderId)
                                        .header("If-Match", Objects.requireNonNull(order.etag())),
                                BUYER)
                        .status())
                .isEqualTo(204);
        Reply again = close(c, id, c.otherSupplier(), closed.etag());
        assertThat(again.status()).as(again.body().toString()).isEqualTo(200);
        assertThat(again.text("purchaseOrderId")).isNotEqualTo(orderId);
        assertThat(count(c, "select count(*) from pur.purchase_order")).isEqualTo(1);
    }

    @Test
    void anRfqCanBeCancelledOnlyWithAReasonAndIsInvisibleToOtherTenants() {
        Company c = company("HB");
        Reply rfq = call(
                c,
                c.buyer(),
                postJson(
                        "/api/rfqs",
                        "{\"code\":\"HB-01\",\"orgUnitId\":\"" + c.org() + "\",\"description\":\"Hỏi giá\","
                                + "\"lines\":[{\"itemId\":\"" + c.goods() + "\",\"uomId\":\"" + c.uom()
                                + "\",\"quantity\":\"5\"}],\"supplierIds\":[\"" + c.supplier() + "\"]}"),
                BUYER);
        assertThat(rfq.status()).as(rfq.body().toString()).isEqualTo(201);
        String path = "/api/rfqs/" + rfq.text("id");
        String etag = Objects.requireNonNull(rfq.etag());
        assertThat(call(
                                c,
                                c.buyer(),
                                postJson(path + "/cancel", "{\"reason\":\"ngắn\"}")
                                        .header("If-Match", etag),
                                BUYER)
                        .code())
                .isEqualTo("MEP-API-VALIDATION");
        assertThat(call(
                                c,
                                UUID.randomUUID(),
                                postJson(path + "/cancel", "{\"reason\":\"Không còn nhu cầu mua\"}")
                                        .header("If-Match", etag),
                                "purchasing.rfq:read")
                        .status())
                .isEqualTo(403);
        assertThat(deactivateSupplier(c).body().toString())
                .as("nhà cung cấp còn trong yêu cầu báo giá đang mở")
                .contains("MEP-MD-IN-USE", "yêu cầu báo giá đang mở");
        Reply cancelled = call(
                c,
                c.buyer(),
                postJson(path + "/cancel", "{\"reason\":\"Không còn nhu cầu mua\"}")
                        .header("If-Match", etag),
                BUYER);
        assertThat(cancelled.text("status")).isEqualTo("CANCELLED");
        assertThat(close(c, rfq.text("id"), c.supplier(), cancelled.etag()).code())
                .isEqualTo("MEP-PUR-RFQ-NOT-OPEN");

        assertThat(deactivateSupplier(c).status())
                .as("hủy rồi thì ngừng dùng được")
                .isEqualTo(200);

        Company other = company("HC");
        assertThat(call(other, other.buyer(), get(path), BUYER).status()).isEqualTo(404);
        assertThat(count(other, "select count(*) from pur.rfq_line")).isZero();
        assertThat(count(c, "select count(*) from pur.rfq_line")).isEqualTo(1);
    }

    // ------------------------------------------------------------------ dựng dữ liệu

    private Company company(String code) {
        UUID tenant = TenantFixtures.newTenant();
        UUID org = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        UUID workshop = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        Company company = AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> {
                    periods.openYear(2026);
                    UUID uom = uoms.create(code + "-CAI", "Cái", 0).requireId();
                    UUID goods = item(code + "-HH01", ItemType.MERCHANDISE, uom);
                    UUID raw = item(code + "-NVL01", ItemType.RAW_MATERIAL, uom);
                    UUID warehouse = warehouses
                            .create(code + "-K1", "Kho chính", WarehouseType.STANDARD, org, null)
                            .requireId();
                    UUID supplier = suppliers
                            .create(code + "-NCC1", "Nhà cung cấp 1", null, null, 30, null)
                            .requireId();
                    UUID otherSupplier = suppliers
                            .create(code + "-NCC2", "Nhà cung cấp 2", null, null, 30, null)
                            .requireId();
                    tx.executeWithoutResult(s -> initializers.forEach(TenantInitializer::initializeCurrentTenant));
                    return new Company(
                            tenant,
                            org,
                            workshop,
                            uom,
                            goods,
                            raw,
                            warehouse,
                            supplier,
                            otherSupplier,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            UUID.randomUUID());
                },
                MASTER);
        for (UUID supplier : List.of(company.supplier(), company.otherSupplier())) {
            AsTenantUser.callAsUser(
                    tenant, UUID.randomUUID(), () -> suppliers.approve(supplier, 0), "masterdata.supplier:approve");
        }
        return company;
    }

    private UUID item(String code, ItemType type, UUID uom) {
        return items.create(code, "Mặt hàng " + code, type, null, uom, ItemTracking.NONE, false, null)
                .requireId();
    }

    private static String serviceLine(String description, String account, UUID org, String amount, String vat) {
        return "{\"description\":\"" + description + "\",\"expenseAccount\":\"" + account
                + "\",\"expenseOrgUnitId\":\"" + org + "\",\"amount\":\"" + amount + "\",\"vatCategory\":\"" + vat
                + "\"}";
    }

    private static String assetLine(
            String name, UUID org, String asset, String accumulated, String expense, int months, String amount) {
        return "{\"assetName\":\"" + name + "\",\"assetOrgUnitId\":\"" + org + "\",\"assetAccount\":\"" + asset
                + "\",\"accumulatedAccount\":\"" + accumulated + "\",\"expenseAccount\":\"" + expense
                + "\",\"usefulLifeMonths\":" + months + ",\"inServiceDate\":\"" + DAY + "\",\"amount\":\"" + amount
                + "\",\"vatCategory\":\"STANDARD\"}";
    }

    private static String invoiceBody(Company c, String number, String kind, String lines) {
        return "{\"kind\":\"" + kind + "\",\"orgUnitId\":\"" + c.org() + "\",\"docDate\":\"" + DAY
                + "\",\"supplierId\":\"" + c.supplier() + "\",\"invoiceSeries\":\"C26TBB\",\"invoiceNo\":\"" + number
                + "\",\"invoiceDate\":\"" + DAY + "\",\"description\":\"Hóa đơn mua\"," + lines + "}";
    }

    private Reply createInvoice(Company c, String number, String kind, String lines) {
        return call(
                c, c.accountant(), postJson("/api/supplier-invoices", invoiceBody(c, number, kind, lines)), ACCOUNTANT);
    }

    /** Kế toán trình, kế toán trưởng duyệt (không có luồng: một cấp). */
    private UUID approved(Company c, Reply draft) {
        String path = "/api/supplier-invoices/" + draft.text("id");
        assertThat(draft.status()).as(draft.body().toString()).isEqualTo(201);
        Reply submitted = call(c, c.accountant(), postJson(path + "/submit", "{}"), ACCOUNTANT);
        assertThat(submitted.status()).as(submitted.body().toString()).isEqualTo(200);
        String etag =
                Objects.requireNonNull(call(c, c.chief(), get(path), CHIEF).etag());
        Reply approved = call(c, c.chief(), postJson(path + "/approve", "{}").header("If-Match", etag), CHIEF);
        assertThat(approved.status()).as(approved.body().toString()).isEqualTo(200);
        assertThat(approved.text("status")).isEqualTo("APPROVED");
        return UUID.fromString(draft.text("id"));
    }

    private UUID approvedRequisition(Company c) {
        Reply draft = call(
                c,
                c.buyer(),
                postJson(
                        "/api/requisitions",
                        "{\"orgUnitId\":\"" + c.org() + "\",\"docDate\":\"" + DAY
                                + "\",\"description\":\"Cần vật tư\",\"lines\":[{\"itemId\":\"" + c.goods()
                                + "\",\"uomId\":\"" + c.uom() + "\",\"quantity\":\"8\"},{\"itemId\":\"" + c.raw()
                                + "\",\"uomId\":\"" + c.uom() + "\",\"quantity\":\"100\"}]}"),
                BUYER);
        assertThat(draft.status()).as(draft.body().toString()).isEqualTo(201);
        String path = "/api/requisitions/" + draft.text("id");
        call(c, c.buyer(), postJson(path + "/submit", "{}"), BUYER);
        String etag =
                Objects.requireNonNull(call(c, c.manager(), get(path), MANAGER).etag());
        assertThat(call(c, c.manager(), postJson(path + "/approve", "{}").header("If-Match", etag), MANAGER)
                        .text("status"))
                .isEqualTo("APPROVED");
        return UUID.fromString(draft.text("id"));
    }

    private Reply deactivateSupplier(Company c) {
        String path = "/api/suppliers/" + c.supplier();
        String etag = Objects.requireNonNull(call(c, UUID.randomUUID(), get(path), "masterdata.supplier:read")
                .etag());
        return call(
                c,
                UUID.randomUUID(),
                postJson(path + "/deactivate", "{}").header("If-Match", etag),
                "masterdata.supplier:update");
    }

    private static String quoteLine(String line, String price) {
        return "{\"rfqLineId\":\"" + line + "\",\"unitPrice\":\"" + price + "\"}";
    }

    private Reply quote(Company c, String rfq, UUID supplier, @Nullable String etag, String lines) {
        return call(
                c,
                c.buyer(),
                put("/api/rfqs/" + rfq + "/quotes/" + supplier)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"Giao trong 7 ngày\",\"lines\":[" + lines + "]}")
                        .header("If-Match", Objects.requireNonNull(etag)),
                BUYER);
    }

    private Reply close(Company c, String rfq, UUID supplier, @Nullable String etag) {
        return call(
                c,
                c.buyer(),
                postJson(
                                "/api/rfqs/" + rfq + "/close",
                                "{\"supplierId\":\"" + supplier + "\",\"docDate\":\"" + DAY + "\",\"warehouseId\":\""
                                        + c.warehouse() + "\"}")
                        .header("If-Match", Objects.requireNonNull(etag)),
                BUYER);
    }

    // ------------------------------------------------------------------ đọc và khẳng định

    private Reply call(Company c, UUID user, MockHttpServletRequestBuilder request, String... permissions) {
        try {
            MockHttpServletResponse response = mvc.perform(
                            request.with(authentication(TestPrincipals.user(c.tenant(), user, permissions))))
                    .andReturn()
                    .getResponse();
            String body = response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
            return new Reply(
                    response.getStatus(), json.readTree(body.isEmpty() ? "{}" : body), response.getHeader("ETag"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void assertInvalid(Reply reply, String... fields) {
        assertThat(reply.code()).as(reply.body().toString()).isEqualTo("MEP-PUR-INVOICE-INVALID");
        List<String> found = new java.util.ArrayList<>();
        reply.body()
                .path("errors")
                .values()
                .forEach(error -> found.add(error.path("field").asString()));
        assertThat(found).contains(fields);
    }

    private String postingStatus(Company c, UUID document) {
        return (String) one(
                        c,
                        "select status || coalesce(' ' || error_code || ': ' || error_detail, '') as s"
                                + " from acc.posting_event where document_id = :id",
                        document)
                .get("s");
    }

    private List<Map<String, Object>> entryLines(Company c, UUID document) {
        return inTenant(c, () -> jdbc.sql("""
                        select jl.account_code, jl.org_unit_id, jl.debit, jl.credit
                        from acc.journal_line jl join acc.journal_entry je on je.id = jl.journal_entry_id
                        where je.source_doc_type = 'SUPPLIER_INVOICE' and je.source_doc_id = :id
                        order by jl.line_no
                        """).param("id", document).query().listOfRows());
    }

    private static String signed(Map<String, Object> row) {
        return ((BigDecimal) row.get("debit"))
                .subtract((BigDecimal) row.get("credit"))
                .stripTrailingZeros()
                .toPlainString();
    }

    private Map<String, Object> one(Company c, String sql, UUID id) {
        return inTenant(c, () -> jdbc.sql(sql).param("id", id).query().singleRow());
    }

    private long count(Company c, String sql) {
        return inTenant(c, () -> jdbc.sql(sql).query(Long.class).single());
    }

    private void assertNoIntegrityIssue(Company c) {
        integrityJob.run();
        assertThat(count(c, "select count(*) from plt.document_integrity_issue"))
                .as("nội dung băm ổn định qua lần nạp lại")
                .isZero();
    }

    private <T> T inTenant(Company c, Supplier<T> action) {
        return Objects.requireNonNull(TenantFixtures.asTenant(c.tenant(), () -> tx.execute(status -> action.get())));
    }
}
