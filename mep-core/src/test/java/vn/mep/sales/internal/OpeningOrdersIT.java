package vn.mep.sales.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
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
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.internal.movement.StockMove;
import vn.mep.inventory.internal.movement.StockMoveService;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.partner.CustomerService;
import vn.mep.masterdata.internal.partner.SupplierService;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.masterdata.internal.warehouse.WarehouseService;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.purchasing.internal.order.PurchaseOrder;
import vn.mep.purchasing.internal.order.PurchaseOrderService;
import vn.mep.sales.internal.order.SalesOrder;
import vn.mep.sales.internal.order.SalesOrderService;
import vn.mep.sales.internal.pricelist.SalesLinePricing;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * GĐ 2 lát 6b (mục 11.1, thiết kế GĐ 2 mục 9, 20): đơn bán và đơn mua đang dở đầu kỳ nhập từ tệp, chỉ phần còn lại. Đơn bán không kiểm
 * hạn mức công nợ nhưng vẫn chiếm hạn mức của đơn sau, giữ hàng khi duyệt; cả hai không sinh sự kiện hạch toán.
 */
@MepWorkerIntegrationTest
class OpeningOrdersIT {

    private static final LocalDate DAY = LocalDate.of(2026, 6, 1);
    private static final String SALES_HEADER = "order_no,conversion_date,customer_code,warehouse_code,org_unit_code,"
            + "delivery_date,item_code,uom_code,quantity,unit_price,discount_percent\n";
    private static final String PURCHASE_HEADER = "order_no,conversion_date,supplier_code,warehouse_code,org_unit_code,"
            + "item_code,uom_code,quantity,unit_price,discount_amount\n";
    private static final String[] UPLOADER = {
        "platform.import-batch:read",
        "platform.import-batch:create",
        "platform.import-batch:post",
        "sales.order:read",
        "sales.order:create",
        "purchasing.order:read",
        "purchasing.order:create",
        "purchasing.price:read"
    };
    private static final String[] APPROVER = {
        "sales.order:read", "sales.order:approve", "purchasing.order:read", "purchasing.order:approve"
    };
    private static final String[] KEEPER = {
        "inventory.stock-move:read",
        "inventory.stock-move:create",
        "inventory.stock-move:update",
        "inventory.stock-move:approve"
    };

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    SalesOrderService salesOrders;

    @Autowired
    PurchaseOrderService purchaseOrders;

    @Autowired
    StockMoveService moves;

    @Autowired
    CustomerService customers;

    @Autowired
    SupplierService suppliers;

    @Autowired
    UomService uoms;

    @Autowired
    ItemService items;

    @Autowired
    WarehouseService warehouses;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    private record Company(
            UUID tenant, UUID org, UUID uom, UUID goods, UUID warehouse, UUID customer, UUID uploader, UUID approver) {}

    @BeforeEach
    void setUp() {
        clock.setInstant(Instant.parse("2026-06-15T03:00:00Z"));
    }

    @Test
    void openSalesOrdersSkipTheCreditLimitReserveStockAndStillCountForLaterOrders() throws Exception {
        Company c = company();
        stock(c, "8");
        load(c, "OPENING_SALES_ORDER", SALES_HEADER + """
                DH-01,2026-06-01,KH,K1,,2026-06-20,HH,CAI,5,1000000,
                DH-02,2026-06-01,KH,K1,,,HH,CAI,1,1000000,5
                dh-01,2026-06-01,kh,k1,,2026-06-20,HH2,cai,2,50000,
                """);
        UUID first = orderId(c, "sal.sales_order", "DH-01");
        UUID discounted = orderId(c, "sal.sales_order", "DH-02");
        SalesOrder draft = as(c, c.uploader(), () -> salesOrders.get(first), UPLOADER);
        assertThat(draft.getDocDate()).isEqualTo(DAY);
        assertThat(draft.getOrgUnitId()).as("trống thì lấy đơn vị của kho").isEqualTo(c.org());
        assertThat(draft.sortedLines()).as("các dòng cùng số đơn cũ là một đơn").hasSize(2);
        assertThat(draft.getTotalAmount()).as("(5.000.000 + 100.000) + 10%").isEqualByComparingTo("5610000");

        assertThatThrownBy(() -> as(
                        c,
                        c.uploader(),
                        () -> salesOrders.update(first, version(draft), content(c, "100", "1000000")),
                        UPLOADER))
                .as("sửa được thì bán vượt hạn mức qua đơn đầu kỳ")
                .satisfies(e -> assertCode(e, SalesErrorCode.ORDER_INVALID));

        // Hạn mức 0 mà vẫn trình và duyệt theo luồng thường; đơn không ghi mức dùng hạn mức.
        SalesOrder submitted = as(c, c.uploader(), () -> salesOrders.submit(first, null), UPLOADER)
                .order();
        assertThat(submitted.getExceptionReason()).isNull();
        assertThat(submitted.getCreditExposure()).isNull();
        assertThatThrownBy(() -> as(
                        c,
                        c.uploader(),
                        () -> salesOrders.approve(first, version(submitted), null, null),
                        "sales.order:approve"))
                .as("người tải tệp không tự duyệt")
                .satisfies(e -> assertCode(e, DocumentErrorCode.SELF_APPROVAL));
        SalesOrder approved =
                as(c, c.approver(), () -> salesOrders.approve(first, version(submitted), null, null), APPROVER);
        assertThat(approved.getStatus()).isEqualTo(DocumentStatus.APPROVED);
        assertThat(number(c, "select reserved_quantity from inv.stock_balance where item_id = :id", c.goods()))
                .as("giữ hàng khi duyệt như đơn thường")
                .isEqualByComparingTo("5");
        assertThat(number(c, "select count(*) from plt.outbox_event where aggregate_id = :id", approved.requireId()))
                .as("đơn dở không sinh bút toán")
                .isEqualByComparingTo("0");

        // Chiết khấu vẫn theo mức tối đa của doanh nghiệp (0%): chưa có luồng ngoại lệ thì không trình được.
        assertThatThrownBy(() -> as(c, c.uploader(), () -> salesOrders.submit(discounted, null), UPLOADER))
                .satisfies(e -> assertCode(e, DocumentErrorCode.APPROVAL_FLOW_MISSING));

        // Đơn đầu kỳ đã duyệt chiếm hạn mức: đơn mới 1.100.000 cộng 5.610.000 vượt 6.000.000 nên đi luồng ngoại lệ.
        inTenant(
                c,
                () -> jdbc.sql("update md.customer set credit_limit = 6000000 where id = :id")
                        .param("id", c.customer())
                        .update());
        UUID normal = as(c, c.uploader(), () -> salesOrders.create(content(c, "1", "1000000")), UPLOADER)
                .requireId();
        assertThatThrownBy(() -> as(c, c.uploader(), () -> salesOrders.submit(normal, null), UPLOADER))
                .satisfies(e -> assertCode(e, DocumentErrorCode.APPROVAL_FLOW_MISSING));

        mvc.perform(get("/api/sales-orders/" + first)
                        .with(authentication(TestPrincipals.user(c.tenant(), c.uploader(), UPLOADER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openingRef").value("DH-01"));
    }

    @Test
    void openPurchaseOrdersAreReceivedLikeAnyOtherOrder() throws Exception {
        Company c = company();
        load(c, "OPENING_PURCHASE_ORDER", PURCHASE_HEADER + """
                PO-9,2026-06-01,NCC,K1,,HH,CAI,4,200000,50000
                PO-9,2026-06-01,NCC,K1,,HH2,CAI,3,1000.5,
                """);
        UUID id = orderId(c, "pur.purchase_order", "PO-9");
        PurchaseOrder draft = as(c, c.uploader(), () -> purchaseOrders.get(id), UPLOADER);
        assertThat(draft.getAmount()).as("750.000 + 3.002 (3.001,5 làm tròn)").isEqualByComparingTo("753002");
        PurchaseOrder submitted = as(c, c.uploader(), () -> purchaseOrders.submit(id, null), UPLOADER);
        assertThatThrownBy(() -> as(
                        c,
                        c.uploader(),
                        () -> purchaseOrders.approve(id, version(submitted), null, null),
                        "purchasing.order:approve"))
                .satisfies(e -> assertCode(e, DocumentErrorCode.SELF_APPROVAL));
        PurchaseOrder approved =
                as(c, c.approver(), () -> purchaseOrders.approve(id, version(submitted), null, null), APPROVER);
        assertThat(number(c, "select count(*) from plt.outbox_event where aggregate_id = :id", id))
                .isEqualByComparingTo("0");

        UUID line = approved.sortedLines().get(0).requireId();
        StockMove receipt = as(
                c,
                UUID.randomUUID(),
                () -> moves.createFromSource(new StockMoveService.SourceInput(
                        PurchaseOrder.DOCUMENT_TYPE,
                        id,
                        LocalDate.of(2026, 6, 15),
                        null,
                        List.of(new StockMoveService.LineInput(
                                line, null, null, new BigDecimal("4"), null, null, null, null, null, null)))),
                KEEPER);
        postMove(c, receipt);
        assertThat(number(c, "select value from inv.stock_balance where item_id = :id", c.goods()))
                .isEqualByComparingTo("750000");
        mvc.perform(get("/api/purchase-orders/" + id)
                        .with(authentication(TestPrincipals.user(c.tenant(), c.uploader(), UPLOADER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openingRef").value("PO-9"))
                .andExpect(jsonPath("$.lines[0].receivedQuantity").value("4.0000"));
    }

    @Test
    void wrongRowsAreReportedAndAnOldOrderIsLoadedOnlyOnce() throws Exception {
        Company c = company();
        JsonNode sales = upload(c, "OPENING_SALES_ORDER", SALES_HEADER + """
                A,2026-06-01,KH,K1,,,HH,CAI,1,100,
                B,2026-06-15,KH,K1,,,HH,CAI,1,100,
                C,2026-06-01,KHONG,K1,,,HH,CAI,1,100,
                C1,2026-06-01,NHAP,K1,,,HH,CAI,1,100,
                D,2026-06-01,KH,KHONG,,,HH,CAI,1,100,
                E,2026-06-01,KH,K1,KHONG,,HH,CAI,1,100,
                F,2026-06-01,KH,K1,,2026-05-20,HH,CAI,1,100,
                G,2026-06-01,KH,K1,,,DV,CAI,1,100,
                H,2026-06-01,KH,K1,,,HH,THUNG,1,100,
                I,2026-06-01,KH,K1,,,HH,CAI,0,100,
                J,2026-06-01,KH,K1,,,HH,CAI,1,,
                K,2026-06-01,KH,K1,,,HH,CAI,1,100,101
                A,2026-06-01,KH,KGB,,,HH2,CAI,1,100,
                A,2026-06-01,KH,K1,,,HH,CAI,2,100.0,
                """).body();
        assertThat(sales.get("errorRows").asInt()).as("chỉ dòng đầu đúng").isEqualTo(13);
        JsonNode purchases =
                upload(c, "OPENING_PURCHASE_ORDER", PURCHASE_HEADER + """
                A,2026-06-01,NCC,K1,,HH,CAI,1,100,
                B,2026-06-01,KHONG,K1,,HH,CAI,1,100,
                C,2026-06-01,NCC,KGB,,HH,CAI,1,100,
                D,2026-06-01,NCC,K1,,HH,CAI,1,100,101
                """).body();
        assertThat(purchases.get("errorRows").asInt()).isEqualTo(3);

        load(c, "OPENING_SALES_ORDER", SALES_HEADER + "DH-7,2026-06-01,KH,K1,,,HH,CAI,1,100,\n");
        String again = SALES_HEADER + "dh-7,2026-06-01,KH,K1,,,HH,CAI,2,100,\n";
        assertThat(upload(c, "OPENING_SALES_ORDER", again)
                        .body()
                        .get("errorRows")
                        .asInt())
                .as("số đơn cũ đã nạp, không phân biệt hoa thường")
                .isEqualTo(1);
        UUID id = orderId(c, "sal.sales_order", "DH-7");
        as(
                c,
                c.uploader(),
                () -> {
                    salesOrders.delete(id, 0);
                    return true;
                },
                UPLOADER);
        load(c, "OPENING_SALES_ORDER", SALES_HEADER + "DH-7,2026-06-01,KH,K1,,,HH,CAI,3,100,\n");

        Company other = company();
        load(other, "OPENING_SALES_ORDER", SALES_HEADER + "DH-7,2026-06-01,KH,K1,,,HH,CAI,1,100,\n");
        assertThat(inTenant(
                        other,
                        () -> jdbc.sql("select count(*) from sal.sales_order")
                                .query(Long.class)
                                .single()))
                .as("tenant khác dùng lại số đơn được và chỉ thấy đơn của mình")
                .isEqualTo(1);
        mvc.perform(post("/api/import-batches")
                        .param("kind", "OPENING_PURCHASE_ORDER")
                        .param("fileName", "don.csv")
                        .contentType(MediaType.parseMediaType("text/csv"))
                        .content(PURCHASE_HEADER.getBytes(StandardCharsets.UTF_8))
                        .with(authentication(TestPrincipals.user(
                                c.tenant(), c.uploader(), "platform.import-batch:create", "sales.order:create"))))
                .andExpect(status().isForbidden());
    }

    // ---- hỗ trợ ----

    private Company company() {
        UUID tenant = TenantFixtures.newTenant();
        UUID org = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        List<UUID> ids = AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> {
                    UUID uom = uoms.create("CAI", "Cái", 0).requireId();
                    uoms.create("THUNG", "Thùng", 0);
                    UUID goods = item("HH", ItemType.MERCHANDISE, uom);
                    item("HH2", ItemType.MERCHANDISE, uom);
                    item("DV", ItemType.SERVICE, uom);
                    UUID warehouse = warehouses
                            .create("K1", "Kho chính", WarehouseType.STANDARD, org, null)
                            .requireId();
                    warehouses.create("KGB", "Kho gửi bán", WarehouseType.CONSIGNMENT, org, null);
                    UUID customer =
                            customers.create("KH", "Khách hàng", null, null, 30).requireId();
                    customers.create("NHAP", "Khách hàng chưa duyệt", null, null, 30);
                    UUID supplier = suppliers
                            .create("NCC", "Nhà cung cấp", null, null, 30, null)
                            .requireId();
                    return List.of(uom, goods, warehouse, customer, supplier);
                },
                "masterdata.uom:create",
                "masterdata.item:create",
                "masterdata.warehouse:create",
                "masterdata.customer:create",
                "masterdata.supplier:create");
        return approved(tenant, org, ids);
    }

    private Company approved(UUID tenant, UUID org, List<UUID> ids) {
        AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> {
                    customers.approve(ids.get(3), 0);
                    return suppliers.approve(ids.get(4), 0);
                },
                "masterdata.customer:approve",
                "masterdata.supplier:approve");
        return new Company(
                tenant, org, ids.get(0), ids.get(1), ids.get(2), ids.get(3), UUID.randomUUID(), UUID.randomUUID());
    }

    private UUID item(String code, ItemType type, UUID uom) {
        return items.create(code, "Mặt hàng " + code, type, null, uom, ItemTracking.NONE, false, null)
                .requireId();
    }

    private void stock(Company c, String quantity) {
        StockMove draft = as(
                c,
                UUID.randomUUID(),
                () -> moves.create(new StockMoveService.ManualInput(
                        MoveType.OPENING,
                        DAY,
                        c.warehouse(),
                        null,
                        null,
                        List.of(new StockMoveService.LineInput(
                                null,
                                c.goods(),
                                c.uom(),
                                new BigDecimal(quantity),
                                new BigDecimal("100"),
                                null,
                                null,
                                null,
                                null,
                                null)))),
                KEEPER);
        postMove(c, draft);
    }

    private void postMove(Company c, StockMove draft) {
        as(c, Objects.requireNonNull(draft.getCreatedBy()), () -> moves.submit(draft.requireId(), null), KEEPER);
        assertThat(as(c, c.approver(), () -> moves.approve(draft.requireId(), 1, null, null), KEEPER)
                        .getStatus())
                .isEqualTo(DocumentStatus.POSTED);
    }

    private static SalesOrderService.OrderContent content(Company c, String quantity, String price) {
        return new SalesOrderService.OrderContent(
                c.org(),
                LocalDate.of(2026, 6, 15),
                c.customer(),
                c.warehouse(),
                null,
                "Bán hàng",
                List.of(new SalesLinePricing.LineInput(
                        c.goods(), c.uom(), new BigDecimal(quantity), new BigDecimal(price), null)));
    }

    private record Staged(JsonNode body, String etag) {}

    private Staged upload(Company c, String kind, String csv) throws Exception {
        MvcResult result = mvc.perform(post("/api/import-batches")
                        .param("kind", kind)
                        .param("fileName", "don.csv")
                        .contentType(MediaType.parseMediaType("text/csv"))
                        .content(csv.getBytes(StandardCharsets.UTF_8))
                        .with(authentication(TestPrincipals.user(c.tenant(), c.uploader(), UPLOADER))))
                .andExpect(status().isCreated())
                .andReturn();
        return new Staged(
                json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)),
                Objects.requireNonNull(result.getResponse().getHeader("ETag")));
    }

    private void load(Company c, String kind, String csv) throws Exception {
        Staged staged = upload(c, kind, csv);
        assertThat(staged.body().get("errorRows").asInt())
                .as(staged.body().toString())
                .isZero();
        mvc.perform(postJson("/api/import-batches/" + staged.body().get("id").asString() + "/commit", "{}")
                        .header("If-Match", staged.etag())
                        .with(authentication(TestPrincipals.user(c.tenant(), c.uploader(), UPLOADER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMMITTED"));
    }

    private UUID orderId(Company c, String table, String ref) {
        return inTenant(
                c,
                () -> jdbc.sql("select id from " + table + " where opening_ref = :ref")
                        .param("ref", ref)
                        .query(UUID.class)
                        .single());
    }

    private BigDecimal number(Company c, String sql, UUID id) {
        return inTenant(
                c, () -> jdbc.sql(sql).param("id", id).query(BigDecimal.class).single());
    }

    private static long version(vn.mep.platform.kernel.BaseEntity entity) {
        return Objects.requireNonNull(entity.getVersion());
    }

    private static void assertCode(Throwable thrown, ErrorCode code) {
        assertThat(thrown)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    private static <T> T as(Company c, UUID user, Supplier<T> action, String... permissions) {
        return AsTenantUser.callAsUser(c.tenant(), user, action, permissions);
    }

    private <T> T inTenant(Company c, Supplier<T> action) {
        return Objects.requireNonNull(TenantFixtures.asTenant(c.tenant(), () -> tx.execute(status -> action.get())));
    }
}
