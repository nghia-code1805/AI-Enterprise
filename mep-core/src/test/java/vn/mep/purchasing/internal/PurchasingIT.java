package vn.mep.purchasing.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.accounting.internal.gl.FiscalPeriodService;
import vn.mep.inventory.SourceDraft;
import vn.mep.inventory.internal.InventoryErrorCode;
import vn.mep.inventory.internal.movement.StockMove;
import vn.mep.inventory.internal.movement.StockMoveService;
import vn.mep.inventory.internal.stock.CostingMethod;
import vn.mep.inventory.internal.stock.CostingPolicyService;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.partner.SupplierService;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.masterdata.internal.warehouse.WarehouseService;
import vn.mep.platform.internal.approval.ApprovalFlowService;
import vn.mep.platform.internal.document.DocumentIntegrityJob;
import vn.mep.platform.internal.iam.AccessService;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.TenantInitializer;
import vn.mep.purchasing.internal.order.PurchaseOrder;
import vn.mep.purchasing.internal.order.PurchaseOrderService;
import vn.mep.purchasing.internal.requisition.Requisition;
import vn.mep.purchasing.internal.requisition.RequisitionService;
import vn.mep.purchasing.internal.supplierinvoice.SupplierInvoice;
import vn.mep.purchasing.internal.supplierinvoice.SupplierInvoiceService;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;
import vn.mep.testsupport.sample.TestStockMoveSources;

/**
 * Mua hàng (GĐ 2 lát 2, thiết kế GĐ 2 mục 5, ADR 0048) trên PostgreSQL thật: đề nghị mua thành đơn mua, đơn mua duyệt theo
 * ngưỡng, nhận hàng từ đơn mua (vượt phần còn lại bị chặn, hai phiếu đồng thời không vượt, người lập đơn không duyệt phiếu nhập,
 * hàng không đạt không vào kho), PUR-GR ghi Có 3388, hóa đơn mua PUR-INV đưa 3388 về 0 và chia chênh lệch giá giữa tồn và 632
 * theo số tính tay ở cả bình quân di động lẫn FIFO, một khoản mở 331 mỗi hóa đơn mà phiếu chi đóng được, một dòng nhận hàng không
 * lập hóa đơn hai lần, đảo phiếu nhập đã có hóa đơn bị chặn.
 */
@MepWorkerIntegrationTest
class PurchasingIT {

    private static final Instant NOW = Instant.parse("2026-06-15T03:00:00Z");
    private static final LocalDate DAY = LocalDate.of(2026, 6, 15);

    private static final String[] BUYER = {
        "purchasing.requisition:read",
        "purchasing.requisition:create",
        "purchasing.order:read",
        "purchasing.order:create",
        "purchasing.order:cancel",
        "purchasing.price:read"
    };
    private static final String[] MANAGER = {
        "purchasing.requisition:read",
        "purchasing.requisition:approve",
        "purchasing.order:read",
        "purchasing.order:approve",
        "purchasing.price:read"
    };
    private static final String[] KEEPER = {
        "inventory.stock-move:read",
        "inventory.stock-move:create",
        "inventory.stock-move:update",
        "inventory.stock-move:approve",
        "inventory.stock-balance:read",
        "inventory.cost:read"
    };
    private static final String[] ACCOUNTANT = {
        "purchasing.supplier-invoice:read", "purchasing.supplier-invoice:create", "purchasing.price:read"
    };
    private static final String[] CHIEF = {
        "purchasing.supplier-invoice:read",
        "purchasing.supplier-invoice:approve",
        "purchasing.price:read",
        "purchasing.setting:read",
        "purchasing.setting:update"
    };
    private static final String[] MASTER = {
        "masterdata.uom:create",
        "masterdata.item:create",
        "masterdata.warehouse:create",
        "masterdata.supplier:create",
        "accounting.period:create",
        "inventory.costing-policy:read",
        "inventory.costing-policy:update"
    };
    private static final String[] ACCESS_ADMIN = {
        "platform.role:read",
        "platform.role:create",
        "platform.user:read",
        "platform.user:create",
        "platform.user-role:read",
        "platform.user-role:create",
        "platform.approval-flow:read",
        "platform.approval-flow:create"
    };

    @Autowired
    RequisitionService requisitions;

    @Autowired
    PurchaseOrderService orders;

    @Autowired
    SupplierInvoiceService invoices;

    @Autowired
    StockMoveService moves;

    @Autowired
    CostingPolicyService policies;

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
    AccessService access;

    @Autowired
    ApprovalFlowService flows;

    @Autowired
    List<TenantInitializer> initializers;

    @Autowired
    TestStockMoveSources.Issue issueSource;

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

    /** Một doanh nghiệp: một đơn vị, một kho thường, một nhà cung cấp đã duyệt, mặt hàng hàng hóa và nguyên vật liệu. */
    private record Company(
            UUID tenant,
            UUID org,
            UUID uom,
            UUID goods,
            UUID raw,
            UUID warehouse,
            UUID supplier,
            UUID buyer,
            UUID manager,
            UUID keeper,
            UUID accountant,
            UUID chief,
            UUID secondChief) {}

    @BeforeEach
    void setUp() {
        clock.setInstant(NOW);
    }

    @Test
    void aRequisitionBecomesOneOrderAndOrdersFollowTheApprovalFlowOfTheirAmount() {
        Company c = company("TH");
        UUID levelOne = role(c);
        UUID levelTwo = role(c);
        UUID first = userWithRole(c, levelOne);
        UUID second = userWithRole(c, levelTwo);
        as(
                c,
                UUID.randomUUID(),
                () -> flows.create(
                        PurchaseOrder.DOCUMENT_TYPE,
                        "Đơn nhỏ",
                        null,
                        new BigDecimal("10000000"),
                        1,
                        true,
                        List.of(levelOne)),
                ACCESS_ADMIN);
        as(
                c,
                UUID.randomUUID(),
                () -> flows.create(
                        PurchaseOrder.DOCUMENT_TYPE,
                        "Đơn lớn",
                        new BigDecimal("10000000"),
                        null,
                        1,
                        true,
                        List.of(levelOne, levelTwo)),
                ACCESS_ADMIN);

        Requisition requisition = as(
                c,
                c.buyer(),
                () -> requisitions.create(new RequisitionService.RequisitionContent(
                        c.org(),
                        DAY,
                        "Cần hàng bán",
                        List.of(new RequisitionService.LineInput(
                                c.goods(), c.uom(), new BigDecimal("8"), DAY.plusDays(9), null)))),
                BUYER);
        as(c, c.buyer(), () -> requisitions.submit(requisition.requireId(), null), BUYER);
        Requisition approvedRequisition = as(
                c,
                c.manager(),
                () -> requisitions.approve(
                        requisition.requireId(),
                        version(c, () -> requisitions.get(requisition.requireId())),
                        null,
                        null),
                MANAGER);
        assertThat(approvedRequisition.getDocNo()).isEqualTo("DNM-2026-000001");

        PurchaseOrderService.FromRequisitionInput fromRequisition = new PurchaseOrderService.FromRequisitionInput(
                requisition.requireId(), c.org(), DAY, c.supplier(), c.warehouse(), null);
        PurchaseOrder small = as(c, c.buyer(), () -> orders.createFromRequisition(fromRequisition), BUYER);
        assertThat(small.sortedLines()).singleElement().satisfies(line -> {
            assertThat(line.getQuantity()).isEqualByComparingTo("8");
            assertThat(line.getUnitPrice()).isEqualByComparingTo("0");
            assertThat(line.getExpectedDate())
                    .as("ngày cần thành ngày nhận dự kiến")
                    .isEqualTo(DAY.plusDays(9));
        });
        PurchaseOrderService.OrderContent early = new PurchaseOrderService.OrderContent(
                c.org(),
                DAY,
                c.supplier(),
                c.warehouse(),
                "Ngày nhận sai",
                List.of(new PurchaseOrderService.LineInput(
                        c.goods(), c.uom(), BigDecimal.ONE, BigDecimal.TEN, null, DAY.minusDays(1))));
        assertThatThrownBy(() -> as(c, c.buyer(), () -> orders.create(early), BUYER))
                .as("ngày nhận dự kiến không trước ngày đơn")
                .satisfies(e -> assertCode(e, PurchasingErrorCode.ORDER_INVALID));
        assertThatThrownBy(() -> as(c, c.buyer(), () -> orders.createFromRequisition(fromRequisition), BUYER))
                .as("một đề nghị mua một đơn mua")
                .satisfies(e -> assertCode(e, PurchasingErrorCode.REQUISITION_USED));

        // 8 × 1.000.000 = 8.000.000 < 10.000.000: một cấp.
        as(
                c,
                c.buyer(),
                () -> orders.update(
                        small.requireId(),
                        version(c, () -> orders.get(small.requireId())),
                        orderContent(c, orderLine(c.goods(), "8", "1000000"))),
                BUYER);
        as(c, c.buyer(), () -> orders.submit(small.requireId(), null), BUYER);
        assertThat(approveOrder(c, first, small.requireId()).getStatus()).isEqualTo(DocumentStatus.APPROVED);

        // 12 × 1.000.000 = 12.000.000: hai cấp, người cấp 1 không duyệt được cấp 2.
        PurchaseOrder big =
                as(c, c.buyer(), () -> orders.create(orderContent(c, orderLine(c.goods(), "12", "1000000"))), BUYER);
        assertThat(big.getTotalAmount()).as("12.000.000 cộng thuế 10%").isEqualByComparingTo("13200000");
        as(c, c.buyer(), () -> orders.submit(big.requireId(), null), BUYER);
        assertThat(approveOrder(c, first, big.requireId()).getStatus()).isEqualTo(DocumentStatus.PENDING_APPROVAL);
        assertThat(approveOrder(c, second, big.requireId()).getStatus()).isEqualTo(DocumentStatus.APPROVED);
        assertThat(as(c, c.buyer(), () -> orders.get(big.requireId()), BUYER).getDocNo())
                .isEqualTo("DMH-2026-000002");
    }

    @Test
    void receivingIsCappedByTheOrderAndTheOrderCreatorCannotConfirmTheReceipt() {
        Company c = company("NH");
        PurchaseOrder order = approvedOrder(c, orderLine(c.goods(), "10", "100"));
        UUID orderLine = order.sortedLines().get(0).requireId();

        StockMove draft = as(
                c,
                c.keeper(),
                () -> moves.createFromSource(receiptInput(order, receiptLine(orderLine, "10", null))),
                KEEPER);
        as(c, c.keeper(), () -> moves.submit(draft.requireId(), null), KEEPER);
        assertThatThrownBy(() -> as(c, c.buyer(), () -> moves.approve(draft.requireId(), 1, null, null), KEEPER))
                .as("mục 10.3 (M-5): người lập đơn mua không xác nhận nhận hàng của chính đơn đó")
                .satisfies(e -> assertCode(e, PurchasingErrorCode.SELF_RECEIPT));
        as(c, c.keeper(), () -> moves.returnToDraft(draft.requireId(), 1, "Nhận lại từng phần"), KEEPER);
        long draftVersion = version(c, () -> moves.get(draft.requireId()));
        AsTenantUser.callAsUser(
                c.tenant(),
                c.keeper(),
                () -> {
                    moves.delete(draft.requireId(), draftVersion);
                    return Boolean.TRUE;
                },
                KEEPER);

        // Hai phiếu 6 và 6 cùng trình được (mỗi phiếu không vượt 10), phiếu duyệt sau bị chặn.
        UUID a = submittedReceipt(c, order, receiptLine(orderLine, "6", null));
        UUID b = submittedReceipt(c, order, receiptLine(orderLine, "6", null));
        assertThat(as(c, c.manager(), () -> moves.approve(a, 1, null, null), KEEPER)
                        .getStatus())
                .isEqualTo(DocumentStatus.POSTED);
        assertThatThrownBy(() -> as(c, c.manager(), () -> moves.approve(b, 1, null, null), KEEPER))
                .satisfies(e -> assertCode(e, PurchasingErrorCode.RECEIPT_EXCEEDS_ORDER));
        assertThatThrownBy(() -> as(
                        c,
                        c.keeper(),
                        () -> moves.createFromSource(receiptInput(order, receiptLine(orderLine, "5", null))),
                        KEEPER))
                .as("lập phiếu vượt phần còn lại (4) bị từ chối ngay")
                .satisfies(e -> assertCode(e, InventoryErrorCode.STOCK_MOVE_INVALID));
        assertOrderLine(c, orderLine, "6", "0");
    }

    @Test
    void twoConcurrentReceiptsOnTheSameOrderLineNeverExceedIt() {
        Company c = company("DT");
        PurchaseOrder order = approvedOrder(c, orderLine(c.goods(), "10", "100"));
        UUID orderLine = order.sortedLines().get(0).requireId();
        List<UUID> ids = List.of(
                submittedReceipt(c, order, receiptLine(orderLine, "7", null)),
                submittedReceipt(c, order, receiptLine(orderLine, "7", null)));
        AtomicInteger next = new AtomicInteger();

        List<Concurrency.Outcome<DocumentStatus>> outcomes = Concurrency.runTogether(2, Duration.ofSeconds(30), () -> {
            UUID id = ids.get(next.getAndIncrement());
            return as(c, c.manager(), () -> moves.approve(id, 1, null, null).getStatus(), KEEPER);
        });

        assertThat(outcomes.stream().filter(Concurrency.Outcome::isSuccess)).hasSize(1);
        assertThat(outcomes.stream().filter(o -> !o.isSuccess()))
                .singleElement()
                .satisfies(
                        o -> assertCode(Objects.requireNonNull(o.error()), PurchasingErrorCode.RECEIPT_EXCEEDS_ORDER));
        assertOrderLine(c, orderLine, "7", "0");
        assertBalance(c, c.goods(), "7", "700");
    }

    /**
     * Bộ số liệu cổng GĐ 2 ({@code docs/phases/gd2/data}): nhận 60 hàng hóa × 1.000.000 và 1.000 nguyên vật liệu (950 đạt, 50 không
     * đạt); hóa đơn 40 hàng hóa × 1.050.000 → giá tạm 40.000.000, chênh lệch 2.000.000 vào 156 (chưa xuất), thuế 4.200.000, phải
     * trả 46.200.000; lệch giá quá dung sai 0% nên cần thêm một cấp duyệt.
     */
    @Test
    void theGateReceiptAndInvoicePostThroughClearingAccount3388() throws Exception {
        Company c = company("GT");
        PurchaseOrder order =
                approvedOrder(c, orderLine(c.goods(), "60", "1000000"), orderLine(c.raw(), "1000", "20000"));
        UUID goodsLine = order.sortedLines().get(0).requireId();
        UUID rawLine = order.sortedLines().get(1).requireId();
        StockMove receipt =
                postedReceipt(c, order, receiptLine(goodsLine, "60", null), receiptLine(rawLine, "950", "50"));
        assertThat(receipt.getDocNo()).isEqualTo("PNK-2026-000001");
        assertBalance(c, c.raw(), "950", "19000000");
        assertBalance(c, c.goods(), "60", "60000000");
        assertOrderLine(c, rawLine, "950", "50");

        processor.processBatch();
        assertThat(postingStatus(c, receipt.requireId())).isEqualTo("POSTED");
        // 60.000.000 vào 156, 950 × 20.000 = 19.000.000 vào 152; hàng không đạt không vào sổ.
        assertThat(balance(c, "156")).isEqualByComparingTo("60000000");
        assertThat(balance(c, "152")).isEqualByComparingTo("19000000");
        assertThat(balance(c, "3388")).isEqualByComparingTo("-79000000");

        UUID goodsReceiptLine = receiptLineOf(c, goodsLine);
        SupplierInvoice invoice = submittedInvoice(c, "HD-0001", line(goodsReceiptLine, "40", "1050000"));
        assertThat(invoice.getProvisionalAmount()).isEqualByComparingTo("40000000");
        assertThat(invoice.getTotalAmount()).isEqualByComparingTo("46200000");
        assertThat(invoice.isPriceVariance()).isTrue();
        assertThat(invoice.extraApprovalLevels()).isEqualTo(1);
        assertThat(invoice.getDueDate()).as("hạn 30 ngày của nhà cung cấp").isEqualTo(DAY.plusDays(30));

        SupplierInvoice firstLevel = approveInvoice(c, c.chief(), invoice.requireId());
        assertThat(firstLevel.getStatus()).as("cấp thêm vì lệch giá").isEqualTo(DocumentStatus.PENDING_APPROVAL);
        assertThatThrownBy(() -> approveInvoice(c, c.chief(), invoice.requireId()))
                .as("một người không duyệt hai cấp")
                .isInstanceOf(BusinessException.class);
        SupplierInvoice approved = approveInvoice(c, c.secondChief(), invoice.requireId());
        assertThat(approved.getStatus()).isEqualTo(DocumentStatus.APPROVED);
        assertThat(approved.getDocNo()).isEqualTo("HDMV-2026-000001");
        assertThat(approved.sortedLines().get(0).getStockAdjustment()).isEqualByComparingTo("2000000");
        assertThat(approved.sortedLines().get(0).getIssuedAdjustment()).isEqualByComparingTo("0");
        assertBalance(c, c.goods(), "60", "62000000");

        processor.processBatch();
        assertThat(postingStatus(c, invoice.requireId())).isEqualTo("POSTED");
        assertThat(as(c, c.chief(), () -> invoices.get(invoice.requireId()), CHIEF)
                        .getStatus())
                .isEqualTo(DocumentStatus.POSTED);
        List<Map<String, Object>> lines = entryLines(c, "SUPPLIER_INVOICE", invoice.requireId());
        assertThat(lines)
                .extracting(row -> row.get("account_code") + " " + signed(row))
                .containsExactlyInAnyOrder("3388 40000000", "1331 4200000", "156 2000000", "331 -46200000");
        assertThat(balance(c, "3388"))
                .as("còn 20 hàng hóa và 950 nguyên vật liệu chưa có hóa đơn")
                .isEqualByComparingTo("-39000000");
        assertThat(balance(c, "156")).isEqualByComparingTo("62000000");

        // Một khoản mở 331 mỗi hóa đơn, mang hạn thanh toán; phiếu chi chỉ đích danh hóa đơn đóng nó.
        Map<String, Object> openItem = openItemOf(c, invoice.requireId());
        assertThat((BigDecimal) openItem.get("open_amount")).isEqualByComparingTo("46200000");
        assertThat(openItem.get("due_date")).isEqualTo(java.sql.Date.valueOf(DAY.plusDays(30)));
        payInvoice(c, invoice.requireId(), "46200000");
        processor.processBatch();
        assertThat((BigDecimal) openItemOf(c, invoice.requireId()).get("open_amount"))
                .isEqualByComparingTo("0");

        long supplierVersion = as(c, UUID.randomUUID(), () -> suppliers.get(c.supplier()), "masterdata.supplier:read")
                .getVersion();
        assertThatThrownBy(() -> as(
                        c,
                        UUID.randomUUID(),
                        () -> suppliers.deactivate(c.supplier(), supplierVersion),
                        "masterdata.supplier:update"))
                .as("đơn đã nhận đủ nhưng còn hàng chưa có hóa đơn: ngừng dùng nhà cung cấp thì 3388 bị treo")
                .satisfies(e -> {
                    assertCode(e, MasterDataErrorCode.IN_USE);
                    assertThat(((BusinessException) e).violations())
                            .extracting(FieldViolation::message)
                            .containsExactly("Nhà cung cấp còn hàng đã nhận chưa có hóa đơn.");
                });

        // Giá ẩn với người thiếu purchasing.price:read.
        mvc.perform(get("/api/supplier-invoices/" + invoice.requireId())
                        .with(authentication(TestPrincipals.user(
                                c.tenant(), UUID.randomUUID(), "purchasing.supplier-invoice:read"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalAmount").doesNotExist())
                .andExpect(jsonPath("$.lines[0].unitPrice").doesNotExist())
                .andExpect(jsonPath("$.lines[0].quantity").value("40.0000"));
        mvc.perform(get("/api/receipt-lines")
                        .param("supplierId", c.supplier().toString())
                        .with(authentication(TestPrincipals.user(c.tenant(), UUID.randomUUID(), ACCOUNTANT))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2));

        integrityJob.run();
        assertThat(inTenant(
                        c,
                        () -> jdbc.sql("select count(*) from plt.document_integrity_issue where document_type in"
                                        + " ('PURCHASE_ORDER', 'SUPPLIER_INVOICE', 'STOCK_RECEIPT')")
                                .query(Long.class)
                                .single()))
                .as("nội dung băm của đơn mua, phiếu nhập và hóa đơn mua ổn định qua lần nạp lại")
                .isZero();
    }

    @Test
    void movingAverageSplitsThePriceDifferenceBetweenStockAndCostOfGoodsSold() {
        priceDifferenceSplitsBetweenStockAndCogs("BQ", CostingMethod.MOVING_AVERAGE);
    }

    @Test
    void fifoSplitsThePriceDifferenceBetweenStockAndCostOfGoodsSold() {
        priceDifferenceSplitsBetweenStockAndCogs("FF", CostingMethod.FIFO);
    }

    /**
     * Nhận 10 nguyên vật liệu × 100 = 1.000, xuất 4 (400), hóa đơn 10 × 110 = 1.100: chênh lệch 100 chia theo số còn tồn, 6/10
     * vào 152 (60) và 4/10 vào 632 (40); tồn còn 6 giá trị 660. Bút toán: Nợ 3388 1.000, Nợ 1331 110, Nợ 152 60, Nợ 632 40 / Có
     * 331 1.210; 3388 về 0.
     */
    private void priceDifferenceSplitsBetweenStockAndCogs(String code, CostingMethod method) {
        Company c = company(code);
        if (method == CostingMethod.FIFO) {
            long version = as(c, c.keeper(), () -> policies.current().version(), MASTER);
            as(c, c.keeper(), () -> policies.change(version, CostingMethod.FIFO), MASTER);
        }
        PurchaseOrder order = approvedOrder(c, orderLine(c.raw(), "10", "100"));
        UUID orderLine = order.sortedLines().get(0).requireId();
        postedReceipt(c, order, receiptLine(orderLine, "10", null));
        issue(c, c.raw(), "4");
        assertBalance(c, c.raw(), "6", "600");

        UUID receiptLine = receiptLineOf(c, orderLine);
        SupplierInvoice invoice = submittedInvoice(c, "HD-" + code, line(receiptLine, "10", "110"));
        approveInvoice(c, c.chief(), invoice.requireId());
        SupplierInvoice approved = approveInvoice(c, c.secondChief(), invoice.requireId());
        assertThat(approved.sortedLines().get(0).getStockAdjustment()).isEqualByComparingTo("60");
        assertThat(approved.sortedLines().get(0).getIssuedAdjustment()).isEqualByComparingTo("40");
        assertBalance(c, c.raw(), "6", "660");

        processor.processBatch();
        assertThat(entryLines(c, "SUPPLIER_INVOICE", invoice.requireId()))
                .extracting(row -> row.get("account_code") + " " + signed(row))
                .containsExactlyInAnyOrder("3388 1000", "1331 110", "152 60", "632 40", "331 -1210");
        assertThat(balance(c, "3388")).as("hóa đơn đủ số đã nhận thì 3388 về 0").isEqualByComparingTo("0");

        // Xuất tiếp phần còn lại lấy đúng giá đã điều chỉnh.
        issue(c, c.raw(), "6");
        assertBalance(c, c.raw(), "0", "0");
    }

    @Test
    void aReceiptLineIsNotInvoicedTwiceAndAnInvoicedReceiptCannotBeReversed() {
        Company c = company("HT");
        PurchaseOrder order = approvedOrder(c, orderLine(c.goods(), "10", "100"));
        UUID orderLine = order.sortedLines().get(0).requireId();
        StockMove receipt = postedReceipt(c, order, receiptLine(orderLine, "10", null));
        UUID receiptLine = receiptLineOf(c, orderLine);

        SupplierInvoice first = submittedInvoice(c, "HD-A", line(receiptLine, "10", "100"));
        SupplierInvoice second = submittedInvoice(c, "HD-B", line(receiptLine, "10", "100"));
        assertThat(first.extraApprovalLevels())
                .as("đúng giá thì không cần cấp thêm")
                .isZero();
        assertThat(approveInvoice(c, c.chief(), first.requireId()).getStatus()).isEqualTo(DocumentStatus.APPROVED);
        assertThatThrownBy(() -> approveInvoice(c, c.chief(), second.requireId()))
                .as("dòng nhận hàng đã lập hóa đơn hết")
                .satisfies(e -> assertCode(e, PurchasingErrorCode.INVOICE_QUANTITY_EXCEEDED));
        assertThatThrownBy(() -> submittedInvoice(c, "HD-C", line(receiptLine, "1", "100")))
                .satisfies(e -> assertCode(e, PurchasingErrorCode.INVOICE_QUANTITY_EXCEEDED));
        assertThatThrownBy(() -> submittedInvoice(c, "hd-a", line(receiptLine, "1", "100")))
                .as("số hóa đơn của nhà cung cấp không trùng, không phân biệt hoa thường")
                .satisfies(e -> assertCode(e, PurchasingErrorCode.INVOICE_INVALID));

        StockMove reversal = as(c, c.keeper(), () -> moves.reverse(receipt.requireId(), null, null), KEEPER);
        as(c, c.keeper(), () -> moves.submit(reversal.requireId(), null), KEEPER);
        assertThatThrownBy(() -> as(c, c.manager(), () -> moves.approve(reversal.requireId(), 1, null, null), KEEPER))
                .satisfies(e -> assertCode(e, PurchasingErrorCode.RECEIPT_INVOICED));
    }

    @Test
    void reversingAnUninvoicedReceiptRestoresTheOrderAndPostsPurGrRev() throws Exception {
        Company c = company("DN");
        PurchaseOrder order = approvedOrder(c, orderLine(c.goods(), "10", "100"));
        UUID orderLine = order.sortedLines().get(0).requireId();
        StockMove receipt = postedReceipt(c, order, receiptLine(orderLine, "10", null));
        StockMove reversal = as(c, c.keeper(), () -> moves.reverse(receipt.requireId(), null, null), KEEPER);
        as(c, c.keeper(), () -> moves.submit(reversal.requireId(), null), KEEPER);
        assertThat(as(c, c.manager(), () -> moves.approve(reversal.requireId(), 1, null, null), KEEPER)
                        .getStatus())
                .isEqualTo(DocumentStatus.POSTED);
        assertOrderLine(c, orderLine, "0", "0");
        assertBalance(c, c.goods(), "0", "0");

        processor.processBatch();
        assertThat(postingStatus(c, reversal.requireId())).isEqualTo("POSTED");
        assertThat(entryLines(c, "STOCK_RECEIPT", reversal.requireId()))
                .extracting(row -> row.get("account_code") + " " + signed(row))
                .containsExactlyInAnyOrder("3388 1000", "156 -1000");
        assertThat(balance(c, "3388")).isEqualByComparingTo("0");
        assertThat(receiptLinesOpenFor(c))
                .as("dòng nhận hàng đã đảo không còn để lập hóa đơn")
                .isZero();
        mvc.perform(get("/api/receipt-lines")
                        .param("purchaseOrderId", order.requireId().toString())
                        .with(authentication(TestPrincipals.user(c.tenant(), UUID.randomUUID(), ACCOUNTANT))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    // ---- hỗ trợ ----

    private static final String[] ALL = concat(BUYER, MANAGER, KEEPER, ACCOUNTANT, CHIEF);

    private static final String[] CASHIER = {
        "finance.cash-account:create",
        "finance.cash-account:read",
        "finance.payment:read",
        "finance.payment:create",
        "finance.payment:approve"
    };

    private Company company(String code) {
        UUID tenant = TenantFixtures.newTenant();
        UUID org = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        Company company = AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> {
                    periods.openYear(2026);
                    UUID uom = uoms.create(code + "-CAI", "Cái", 0).requireId();
                    UUID goods = items.create(
                                    code + "-HH01",
                                    "Hàng hóa",
                                    ItemType.MERCHANDISE,
                                    null,
                                    uom,
                                    ItemTracking.NONE,
                                    false,
                                    null)
                            .requireId();
                    UUID raw = items.create(
                                    code + "-NVL01",
                                    "Nguyên vật liệu",
                                    ItemType.RAW_MATERIAL,
                                    null,
                                    uom,
                                    ItemTracking.NONE,
                                    false,
                                    null)
                            .requireId();
                    UUID warehouse = warehouses
                            .create(code + "-K1", "Kho chính", WarehouseType.STANDARD, org, null)
                            .requireId();
                    UUID supplier = suppliers
                            .create(code + "-NCC", "Nhà cung cấp " + code, null, null, 30, null)
                            .requireId();
                    tx.executeWithoutResult(s -> initializers.forEach(TenantInitializer::initializeCurrentTenant));
                    return new Company(
                            tenant,
                            org,
                            uom,
                            goods,
                            raw,
                            warehouse,
                            supplier,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            UUID.randomUUID());
                },
                MASTER);
        as(company, UUID.randomUUID(), () -> suppliers.approve(company.supplier(), 0), "masterdata.supplier:approve");
        return company;
    }

    /** Một dòng đơn mua (đơn vị tính cơ sở của doanh nghiệp). */
    private record OrderLine(UUID item, String quantity, String unitPrice) {}

    private static OrderLine orderLine(UUID item, String quantity, String unitPrice) {
        return new OrderLine(item, quantity, unitPrice);
    }

    private static PurchaseOrderService.OrderContent orderContent(Company c, OrderLine... lines) {
        return new PurchaseOrderService.OrderContent(
                c.org(),
                DAY,
                c.supplier(),
                c.warehouse(),
                "Mua hàng",
                java.util.Arrays.stream(lines)
                        .map(line -> new PurchaseOrderService.LineInput(
                                line.item(),
                                c.uom(),
                                new BigDecimal(line.quantity()),
                                new BigDecimal(line.unitPrice()),
                                null,
                                null))
                        .toList());
    }

    /** Đơn mua do người mua lập, trình và người quản lý duyệt (không có luồng: một cấp). */
    private PurchaseOrder approvedOrder(Company c, OrderLine... lines) {
        PurchaseOrder draft = as(c, c.buyer(), () -> orders.create(orderContent(c, lines)), BUYER);
        as(c, c.buyer(), () -> orders.submit(draft.requireId(), null), BUYER);
        assertThat(approveOrder(c, c.manager(), draft.requireId()).getStatus()).isEqualTo(DocumentStatus.APPROVED);
        return as(c, c.buyer(), () -> orders.get(draft.requireId()), BUYER);
    }

    private PurchaseOrder approveOrder(Company c, UUID approver, UUID id) {
        long version = version(c, () -> orders.get(id));
        return as(c, approver, () -> orders.approve(id, version, null, null), MANAGER);
    }

    /** Dòng phiếu nhập trỏ dòng đơn mua; {@code rejected} là số không đạt kiểm tra đầu vào. */
    private static StockMoveService.LineInput receiptLine(UUID orderLine, String quantity, String rejected) {
        return new StockMoveService.LineInput(
                orderLine,
                null,
                null,
                new BigDecimal(quantity),
                null,
                null,
                null,
                null,
                null,
                null,
                rejected == null ? null : new BigDecimal(rejected),
                rejected == null ? null : "Hàng không đạt",
                null);
    }

    private static StockMoveService.SourceInput receiptInput(PurchaseOrder order, StockMoveService.LineInput... lines) {
        return new StockMoveService.SourceInput(
                PurchaseOrder.DOCUMENT_TYPE, order.requireId(), DAY, null, List.of(lines));
    }

    /** Thủ kho lập và trình phiếu nhập từ đơn mua; phiên bản sau khi trình là 1. */
    private UUID submittedReceipt(Company c, PurchaseOrder order, StockMoveService.LineInput... lines) {
        StockMove draft = as(c, c.keeper(), () -> moves.createFromSource(receiptInput(order, lines)), KEEPER);
        as(c, c.keeper(), () -> moves.submit(draft.requireId(), null), KEEPER);
        return draft.requireId();
    }

    /** Phiếu nhập do người quản lý (không phải người lập đơn mua) duyệt: ghi sổ tồn và phát PUR-GR. */
    private StockMove postedReceipt(Company c, PurchaseOrder order, StockMoveService.LineInput... lines) {
        UUID id = submittedReceipt(c, order, lines);
        StockMove posted = as(c, c.manager(), () -> moves.approve(id, 1, null, null), KEEPER);
        assertThat(posted.getStatus()).isEqualTo(DocumentStatus.POSTED);
        return posted;
    }

    /** Xuất bằng chứng từ xuất giả của test. */
    private void issue(Company c, UUID item, String quantity) {
        UUID doc = UUID.randomUUID();
        issueSource.register(
                doc,
                new SourceDraft(
                        c.warehouse(),
                        null,
                        null,
                        List.of(new SourceDraft.Line(
                                UUID.randomUUID(), item, c.uom(), new BigDecimal(quantity), null))));
        StockMove draft = as(
                c,
                c.keeper(),
                () -> moves.createFromSource(
                        new StockMoveService.SourceInput(TestStockMoveSources.ISSUE_TYPE, doc, DAY, null, null)),
                KEEPER);
        as(c, c.keeper(), () -> moves.submit(draft.requireId(), null), KEEPER);
        as(c, c.manager(), () -> moves.approve(draft.requireId(), 1, null, null), KEEPER);
    }

    private static SupplierInvoiceService.LineInput line(UUID receiptLine, String quantity, String unitPrice) {
        return new SupplierInvoiceService.LineInput(receiptLine, new BigDecimal(quantity), new BigDecimal(unitPrice));
    }

    /** Kế toán lập và trình hóa đơn mua ngày {@link #DAY}. */
    private SupplierInvoice submittedInvoice(Company c, String invoiceNo, SupplierInvoiceService.LineInput... lines) {
        SupplierInvoice draft = as(
                c,
                c.accountant(),
                () -> invoices.create(new SupplierInvoiceService.InvoiceContent(
                        c.org(), DAY, c.supplier(), "C26TAA", invoiceNo, DAY, "Hóa đơn mua hàng", List.of(lines))),
                ACCOUNTANT);
        return as(c, c.accountant(), () -> invoices.submit(draft.requireId(), null), ACCOUNTANT);
    }

    private SupplierInvoice approveInvoice(Company c, UUID approver, UUID id) {
        long version = version(c, () -> invoices.get(id));
        return as(c, approver, () -> invoices.approve(id, version, null, null), CHIEF);
    }

    /** Thủ quỹ lập phiếu chi tiền mặt đóng hóa đơn mua, người khác duyệt. */
    private void payInvoice(Company c, UUID invoice, String amount) throws Exception {
        UUID cashier = UUID.randomUUID();
        String cash = idOf(mvc.perform(postJson(
                                "/api/cash-accounts",
                                "{\"code\":\"TM-01\",\"name\":\"Quỹ tiền mặt\",\"kind\":\"CASH\",\"ledgerAccountCode\":\"111\","
                                        + "\"orgUnitId\":\"" + c.org() + "\"}")
                        .with(authentication(TestPrincipals.user(c.tenant(), cashier, CASHIER))))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString());
        String payment = idOf(mvc.perform(postJson(
                                "/api/payments",
                                "{\"orgUnitId\":\"" + c.org() + "\",\"docDate\":\"" + DAY + "\",\"cashAccountId\":\""
                                        + cash
                                        + "\",\"supplierId\":\"" + c.supplier() + "\",\"payeeName\":\"Nhà cung cấp\","
                                        + "\"amount\":\"" + amount
                                        + "\",\"description\":\"Trả tiền hóa đơn\",\"lines\":["
                                        + "{\"settleDocType\":\"SUPPLIER_INVOICE\",\"settleDocId\":\"" + invoice
                                        + "\",\"amount\":\"" + amount + "\"}]}")
                        .with(authentication(TestPrincipals.user(c.tenant(), cashier, CASHIER))))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString());
        mvc.perform(postJson("/api/payments/" + payment + "/submit", "{}")
                        .with(authentication(TestPrincipals.user(c.tenant(), cashier, CASHIER))))
                .andExpect(status().isOk());
        String etag = Objects.requireNonNull(mvc.perform(get("/api/payments/" + payment)
                        .with(authentication(TestPrincipals.user(c.tenant(), cashier, CASHIER))))
                .andReturn()
                .getResponse()
                .getHeader("ETag"));
        mvc.perform(postJson("/api/payments/" + payment + "/approve", "{}")
                        .header("If-Match", etag)
                        .with(authentication(TestPrincipals.user(c.tenant(), UUID.randomUUID(), CASHIER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
    }

    private String idOf(String body) {
        JsonNode node = json.readTree(body);
        return node.get("id").asString();
    }

    private UUID role(Company c) {
        return as(
                        c,
                        UUID.randomUUID(),
                        () -> access.createRole("VT-" + UUID.randomUUID(), null, Set.of()),
                        ACCESS_ADMIN)
                .role()
                .requireId();
    }

    private UUID userWithRole(Company c, UUID role) {
        UUID user = UUID.randomUUID();
        as(c, UUID.randomUUID(), () -> access.registerUser(user, "Người duyệt " + user), ACCESS_ADMIN);
        as(c, UUID.randomUUID(), () -> access.assignRole(user, role, null, null), ACCESS_ADMIN);
        return user;
    }

    private UUID receiptLineOf(Company c, UUID orderLine) {
        return inTenant(
                c,
                () -> jdbc.sql("select id from pur.receipt_line where purchase_order_line_id = :l and not reversed")
                        .param("l", orderLine)
                        .query(UUID.class)
                        .single());
    }

    private long receiptLinesOpenFor(Company c) {
        return as(
                c,
                c.accountant(),
                () -> invoices.receiptLines(
                                c.supplier(), null, null, org.springframework.data.domain.PageRequest.of(0, 20))
                        .getTotalElements(),
                ACCOUNTANT);
    }

    private void assertOrderLine(Company c, UUID orderLine, String received, String rejected) {
        Map<String, Object> row = inTenant(
                c,
                () -> jdbc.sql("select received_quantity, rejected_quantity from pur.purchase_order_line where id = :l")
                        .param("l", orderLine)
                        .query()
                        .singleRow());
        assertThat((BigDecimal) row.get("received_quantity")).isEqualByComparingTo(received);
        assertThat((BigDecimal) row.get("rejected_quantity")).isEqualByComparingTo(rejected);
    }

    private void assertBalance(Company c, UUID item, String quantity, String value) {
        Map<String, Object> row = inTenant(
                c,
                () -> jdbc.sql("select quantity, value from inv.stock_balance where item_id = :i and warehouse_id = :w")
                        .param("i", item)
                        .param("w", c.warehouse())
                        .query()
                        .singleRow());
        assertThat((BigDecimal) row.get("quantity")).isEqualByComparingTo(quantity);
        assertThat((BigDecimal) row.get("value")).isEqualByComparingTo(value);
    }

    private String postingStatus(Company c, UUID document) {
        return inTenant(
                c,
                () -> jdbc.sql("select status || coalesce(' ' || error_code || ': ' || error_detail, '')"
                                + " from acc.posting_event where document_id = :d")
                        .param("d", document)
                        .query(String.class)
                        .single());
    }

    /** Số dư (Nợ trừ Có) của các dòng sổ cái có số hiệu danh mục này. */
    private BigDecimal balance(Company c, String systemCode) {
        return inTenant(
                c,
                () -> jdbc.sql("select coalesce(sum(debit - credit), 0) from acc.journal_line"
                                + " where starts_with(account_code, :s)")
                        .param("s", systemCode)
                        .query(BigDecimal.class)
                        .single());
    }

    private List<Map<String, Object>> entryLines(Company c, String docType, UUID document) {
        return inTenant(
                c,
                () -> jdbc.sql("""
                        select jl.account_code, jl.partner_id, jl.debit, jl.credit
                        from acc.journal_line jl join acc.journal_entry je on je.id = jl.journal_entry_id
                        where je.source_doc_type = :t and je.source_doc_id = :d
                        order by jl.line_no
                        """)
                        .param("t", docType)
                        .param("d", document)
                        .query()
                        .listOfRows());
    }

    private Map<String, Object> openItemOf(Company c, UUID invoice) {
        return inTenant(c, () -> jdbc.sql("""
                        select open_amount, due_date from acc.open_item
                        where source_doc_type = 'SUPPLIER_INVOICE' and source_doc_id = :d
                        """).param("d", invoice).query().singleRow());
    }

    /** Nợ dương, Có âm. */
    private static String signed(Map<String, Object> row) {
        return ((BigDecimal) row.get("debit"))
                .subtract((BigDecimal) row.get("credit"))
                .stripTrailingZeros()
                .toPlainString();
    }

    private <T extends vn.mep.platform.kernel.BaseEntity> long version(Company c, Supplier<T> getter) {
        return Objects.requireNonNull(as(c, UUID.randomUUID(), getter, ALL).getVersion());
    }

    private static void assertCode(Throwable thrown, ErrorCode code) {
        assertThat(thrown)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    private static String[] concat(String[]... groups) {
        return java.util.Arrays.stream(groups)
                .flatMap(java.util.Arrays::stream)
                .distinct()
                .toArray(String[]::new);
    }

    private static <T> T as(Company c, UUID user, Supplier<T> action, String... permissions) {
        return AsTenantUser.callAsUser(c.tenant(), user, action, permissions);
    }

    private <T> T inTenant(Company c, Supplier<T> action) {
        return Objects.requireNonNull(TenantFixtures.asTenant(c.tenant(), () -> tx.execute(status -> action.get())));
    }
}
