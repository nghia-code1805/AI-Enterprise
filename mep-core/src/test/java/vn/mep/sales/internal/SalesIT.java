package vn.mep.sales.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.accounting.internal.gl.FiscalPeriodService;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.accounting.internal.voucher.JournalVoucher;
import vn.mep.accounting.internal.voucher.JournalVoucherService;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.internal.movement.StockMove;
import vn.mep.inventory.internal.movement.StockMoveService;
import vn.mep.inventory.internal.placement.PickSuggestionService;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.item.UomConversionService;
import vn.mep.masterdata.internal.partner.CustomerService;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.masterdata.internal.warehouse.WarehouseService;
import vn.mep.platform.internal.approval.ApprovalFlowService;
import vn.mep.platform.internal.document.DocumentIntegrityJob;
import vn.mep.platform.internal.iam.AccessService;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.platform.kernel.TenantInitializer;
import vn.mep.sales.internal.order.ExceptionReason;
import vn.mep.sales.internal.order.SalesOrder;
import vn.mep.sales.internal.order.SalesOrderService;
import vn.mep.sales.internal.pricelist.PriceListService;
import vn.mep.sales.internal.pricelist.SalesLinePricing;
import vn.mep.sales.internal.quotation.Quotation;
import vn.mep.sales.internal.quotation.QuotationService;
import vn.mep.sales.internal.setting.SalesSettingService;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Bán hàng (GĐ 2 lát 3, thiết kế GĐ 2 mục 6, ADR 0047, ADR 0048) trên PostgreSQL thật: bảng giá gợi ý đơn giá, báo giá thành
 * một đơn bán, hạn mức công nợ kiểm dưới khóa theo khách hàng (hai đơn duyệt đồng thời không cùng lọt; công nợ 131 còn mở tính
 * vào), đơn vượt hạn mức đi luồng ngoại lệ hai cấp Trưởng phòng kinh doanh rồi Giám đốc, đơn luồng thường mà lúc duyệt đã vượt
 * thì 409, giữ phần có khi thiếu hàng, giao hàng nhả giữ hàng, đóng đơn nhả phần còn lại, SAL-DLV ghi Nợ 632 / Có 156 và Có 157
 * khi xuất từ kho hàng gửi bán, đảo phiếu xuất ghi SAL-DLV-REV.
 */
@MepWorkerIntegrationTest
class SalesIT {

    private static final Instant NOW = Instant.parse("2026-06-15T03:00:00Z");
    private static final LocalDate DAY = LocalDate.of(2026, 6, 15);

    private static final String[] SELLER = {
        "sales.order:read", "sales.order:create", "sales.quote:read", "sales.quote:create", "sales.price-list:read"
    };
    private static final String[] MANAGER = {
        "sales.order:read",
        "sales.order:approve",
        "sales.order:cancel",
        "sales.quote:read",
        "sales.quote:approve",
        "sales.price-list:read",
        "sales.price-list:create",
        "sales.price-list:update",
        "sales.setting:read",
        "sales.setting:update"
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
        "accounting.journal:read", "accounting.journal:create", "accounting.journal:approve"
    };
    private static final String[] MASTER = {
        "masterdata.uom:create",
        "masterdata.item:create",
        "masterdata.item:update",
        "masterdata.uom-conversion:create",
        "masterdata.warehouse:create",
        "masterdata.customer:create",
        "accounting.period:create"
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
    private static final String[] ALL = concat(SELLER, MANAGER, KEEPER, ACCOUNTANT);

    @Autowired
    PriceListService priceLists;

    @Autowired
    QuotationService quotations;

    @Autowired
    SalesOrderService orders;

    @Autowired
    SalesSettingService settings;

    @Autowired
    StockMoveService moves;

    @Autowired
    JournalVoucherService vouchers;

    @Autowired
    CustomerService customers;

    @Autowired
    UomService uoms;

    @Autowired
    ItemService items;

    @Autowired
    UomConversionService conversions;

    @Autowired
    PickSuggestionService picks;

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
    OutboxProcessor processor;

    @Autowired
    DocumentIntegrityJob integrityJob;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    /** Một doanh nghiệp: một đơn vị, kho thường, kho hàng gửi bán, khách hàng đã duyệt (hạn mức 0), một mặt hàng hóa. */
    private record Company(
            UUID tenant,
            UUID org,
            UUID uom,
            UUID goods,
            UUID warehouse,
            UUID consignment,
            UUID customer,
            UUID seller,
            UUID manager,
            UUID keeper) {}

    @BeforeEach
    void setUp() {
        clock.setInstant(NOW);
    }

    @Test
    void thePriceListSuggestsThePriceAndAnApprovedQuotationBecomesOneOrder() {
        Company c = company("BG");
        as(
                c,
                c.manager(),
                () -> priceLists.create(
                        "BG-CHUNG",
                        new PriceListService.Content(
                                "Bảng giá chung",
                                null,
                                DAY.minusDays(30),
                                null,
                                List.of(new PriceListService.LineInput(c.goods(), c.uom(), new BigDecimal("120000"))))),
                MANAGER);
        as(
                c,
                c.manager(),
                () -> priceLists.create(
                        "BG-KH",
                        new PriceListService.Content(
                                "Bảng giá riêng của khách",
                                c.customer(),
                                DAY.minusDays(1),
                                DAY.plusDays(30),
                                List.of(new PriceListService.LineInput(c.goods(), c.uom(), new BigDecimal("110000"))))),
                MANAGER);
        assertThatThrownBy(() -> as(
                        c,
                        c.manager(),
                        () -> priceLists.create(
                                "bg-chung",
                                new PriceListService.Content(
                                        "Trùng mã",
                                        null,
                                        DAY,
                                        null,
                                        List.of(new PriceListService.LineInput(
                                                c.goods(), c.uom(), new BigDecimal("1"))))),
                        MANAGER))
                .as("mã bảng giá không trùng, không phân biệt hoa thường")
                .satisfies(e -> assertCode(e, SalesErrorCode.PRICE_LIST_CODE_TAKEN));

        // Bảng giá riêng của khách đứng trước bảng giá chung; 10 × 110.000 = 1.100.000, chiết khấu 5% = 55.000.
        Quotation quotation = as(
                c,
                c.seller(),
                () -> quotations.create(new QuotationService.QuotationContent(
                        c.org(),
                        DAY,
                        c.customer(),
                        DAY.plusDays(10),
                        "Báo giá ghế",
                        List.of(new SalesLinePricing.LineInput(
                                c.goods(), c.uom(), new BigDecimal("10"), null, new BigDecimal("5"))))),
                SELLER);
        assertThat(quotation.sortedLines()).singleElement().satisfies(line -> {
            assertThat(line.getUnitPrice()).isEqualByComparingTo("110000");
            assertThat(line.getAmount()).isEqualByComparingTo("1045000");
            assertThat(line.getVatAmount()).isEqualByComparingTo("104500");
        });
        assertThat(quotation.getTotalAmount()).isEqualByComparingTo("1149500");
        as(c, c.seller(), () -> quotations.submit(quotation.requireId(), null), SELLER);
        assertThatThrownBy(() -> approveQuotation(c, c.seller(), quotation.requireId()))
                .as("người lập không tự duyệt")
                .isInstanceOf(BusinessException.class);
        Quotation approved = approveQuotation(c, c.manager(), quotation.requireId());
        assertThat(approved.getStatus()).isEqualTo(DocumentStatus.APPROVED);
        assertThat(approved.getDocNo()).isEqualTo("BG-2026-000001");

        assertThatThrownBy(() -> as(
                        c,
                        c.seller(),
                        () -> orders.createFromQuotation(new SalesOrderService.FromQuotationInput(
                                quotation.requireId(), DAY.plusDays(11), c.warehouse(), null, null)),
                        SELLER))
                .as("báo giá hết hiệu lực sau ngày 25/06")
                .satisfies(e -> assertCode(e, SalesErrorCode.ORDER_INVALID));
        SalesOrderService.FromQuotationInput input =
                new SalesOrderService.FromQuotationInput(quotation.requireId(), DAY, c.warehouse(), null, null);
        SalesOrder order = as(c, c.seller(), () -> orders.createFromQuotation(input), SELLER);
        assertThat(order.getQuotationId()).isEqualTo(quotation.requireId());
        assertThat(order.getCustomerId()).isEqualTo(c.customer());
        assertThat(order.sortedLines()).singleElement().satisfies(line -> {
            assertThat(line.getUnitPrice()).isEqualByComparingTo("110000");
            assertThat(line.getDiscountPercent()).isEqualByComparingTo("5");
        });
        assertThat(order.getTotalAmount()).isEqualByComparingTo("1149500");
        assertThatThrownBy(() -> as(c, c.seller(), () -> orders.createFromQuotation(input), SELLER))
                .as("một báo giá một đơn bán")
                .satisfies(e -> assertCode(e, SalesErrorCode.QUOTATION_USED));

        // Chiết khấu 5% vượt mức tối đa mặc định 0%: ngoại lệ, chưa có luồng ngoại lệ thì không trình được.
        assertThatThrownBy(() -> as(c, c.seller(), () -> orders.submit(order.requireId(), null), SELLER))
                .satisfies(e -> assertCode(e, DocumentErrorCode.APPROVAL_FLOW_MISSING));
        long settingVersion = as(c, c.manager(), () -> settings.current().version(), MANAGER);
        as(c, c.manager(), () -> settings.change(settingVersion, new BigDecimal("10")), MANAGER);
        withCreditLimit(c, "5000000");
        SalesOrderService.Submitted submitted = as(c, c.seller(), () -> orders.submit(order.requireId(), null), SELLER);
        assertThat(submitted.order().getExceptionReason()).isNull();
        assertThat(submitted.shortages())
                .as("chưa có tồn: cảnh báo thiếu hàng, không chặn")
                .singleElement()
                .satisfies(shortage -> {
                    assertThat(shortage.required()).isEqualByComparingTo("10");
                    assertThat(shortage.available()).isEqualByComparingTo("0");
                });
        assertThat(approveOrder(c, c.manager(), order.requireId()).getDocNo()).isEqualTo("DBH-2026-000001");
    }

    @Test
    void twoOrdersOfTheSameCustomerApprovedTogetherDoNotBothPassTheCreditLimit() {
        Company c = withCreditLimit(company("DT"), "1500000");
        // Mỗi đơn 1 × 1.000.000 + 10% = 1.100.000: một đơn trong hạn mức, hai đơn thì vượt.
        List<UUID> ids = List.of(submittedOrder(c, "1", "1000000"), submittedOrder(c, "1", "1000000"));
        AtomicInteger next = new AtomicInteger();

        List<Concurrency.Outcome<DocumentStatus>> outcomes = Concurrency.runTogether(2, Duration.ofSeconds(30), () -> {
            UUID id = ids.get(next.getAndIncrement());
            long version = version(c, () -> orders.get(id));
            return as(
                    c,
                    c.manager(),
                    () -> orders.approve(id, version, null, null).getStatus(),
                    MANAGER);
        });

        assertThat(outcomes.stream().filter(Concurrency.Outcome::isSuccess)).hasSize(1);
        assertThat(outcomes.stream().filter(o -> !o.isSuccess()))
                .singleElement()
                .satisfies(o -> assertCode(Objects.requireNonNull(o.error()), SalesErrorCode.CREDIT_LIMIT_EXCEEDED));
        assertThat(ids.stream()
                        .map(id ->
                                as(c, c.seller(), () -> orders.get(id), SELLER).getStatus()))
                .containsExactlyInAnyOrder(DocumentStatus.APPROVED, DocumentStatus.PENDING_APPROVAL);
    }

    @Test
    void anOrderThatExceedsTheLimitAtApprovalOnTheNormalFlowGets409AndAResubmissionTakesTheExceptionFlow() {
        Company c = withCreditLimit(company("HM"), "2000000");
        UUID first = submittedOrder(c, "1", "1000000");
        UUID second = submittedOrder(c, "1", "1000000");
        assertThat(as(c, c.seller(), () -> orders.get(second), SELLER).getExceptionReason())
                .as("lúc trình chưa đơn nào được duyệt: 1.100.000 trong hạn mức")
                .isNull();
        assertThat(approveOrder(c, c.manager(), first).getStatus()).isEqualTo(DocumentStatus.APPROVED);

        // Công nợ 131 còn mở 500.000 của khách hàng (phiếu kế toán): 500.000 + 1.100.000 + 1.100.000 > 2.000.000.
        receivable(c, "500000");
        assertThatThrownBy(() -> approveOrder(c, c.manager(), second))
                .as("đơn luồng thường mà lúc duyệt đã vượt hạn mức")
                .satisfies(e -> assertCode(e, SalesErrorCode.CREDIT_LIMIT_EXCEEDED));
        assertThat(as(c, c.seller(), () -> orders.get(second), SELLER).getStatus())
                .isEqualTo(DocumentStatus.PENDING_APPROVAL);
        assertThat(reservedOf(c, c.goods(), c.warehouse())).isEqualByComparingTo("0");

        long version = version(c, () -> orders.get(second));
        as(c, c.manager(), () -> orders.returnToDraft(second, version, "Vượt hạn mức, trình lại"), MANAGER);
        UUID salesManager = role(c);
        UUID director = role(c);
        UUID tpkd = userWithRole(c, salesManager);
        UUID gd = userWithRole(c, director);
        as(
                c,
                UUID.randomUUID(),
                () -> flows.create(
                        SalesOrder.EXCEPTION_FLOW_TYPE,
                        "Đơn bán ngoại lệ",
                        null,
                        null,
                        1,
                        true,
                        List.of(salesManager, director)),
                ACCESS_ADMIN);
        SalesOrder resubmitted =
                as(c, c.seller(), () -> orders.submit(second, null), SELLER).order();
        assertThat(resubmitted.getExceptionReason()).isEqualTo(ExceptionReason.CREDIT_LIMIT);
        assertThat(resubmitted.getCreditLimit()).isEqualByComparingTo("2000000");
        assertThat(resubmitted.getCreditExposure())
                .as("131 còn mở 500.000 + đơn đã duyệt 1.100.000 + đơn này 1.100.000")
                .isEqualByComparingTo("2700000");
        assertThatThrownBy(() -> approveOrder(c, gd, second))
                .as("cấp 1 là Trưởng phòng kinh doanh")
                .isInstanceOf(BusinessException.class);
        assertThat(approveOrder(c, tpkd, second).getStatus()).isEqualTo(DocumentStatus.PENDING_APPROVAL);
        assertThatThrownBy(() -> approveOrder(c, tpkd, second))
                .as("một người không duyệt hai cấp")
                .isInstanceOf(BusinessException.class);
        SalesOrder approved = approveOrder(c, gd, second);
        assertThat(approved.getStatus())
                .as("Giám đốc duyệt vượt hạn mức: không bị chặn lại ở cấp cuối")
                .isEqualTo(DocumentStatus.APPROVED);
        assertThat(approved.getDocNo()).isEqualTo("DBH-2026-000002");
    }

    @Test
    void approvalReservesWhatIsAvailableAndDeliveryReleasesTheReservationAndPostsSalDlv() {
        Company c = withCreditLimit(company("GH"), "100000000");
        opening(c, c.warehouse(), "6", "100");
        UUID orderId = submittedOrder(c, "10", "150");
        SalesOrder approved = approveOrder(c, c.manager(), orderId);
        UUID line = approved.sortedLines().get(0).requireId();
        assertThat(approved.sortedLines().get(0).getReservedQuantity())
                .as("thiếu hàng: giữ phần có")
                .isEqualByComparingTo("0");
        assertOrderLine(c, line, "6", "0");
        assertThat(reservedOf(c, c.goods(), c.warehouse())).isEqualByComparingTo("6");
        // Hàng về sau lúc duyệt: không giữ bù (giới hạn đã biết), phần giữ vẫn là 6.
        opening(c, c.warehouse(), "10", "100");
        assertThat(reservedOf(c, c.goods(), c.warehouse())).isEqualByComparingTo("6");

        // Giao 4: giữ hàng của dòng nhả đúng 4.
        StockMove delivery = postedDelivery(c, orderId, line, "4");
        assertThat(delivery.getDocNo()).startsWith("PXK-2026-");
        assertOrderLine(c, line, "2", "4");
        assertThat(reservedOf(c, c.goods(), c.warehouse())).isEqualByComparingTo("2");
        processor.processBatch();
        assertThat(postingStatus(c, delivery.requireId())).isEqualTo("POSTED");
        assertThat(entryLines(c, "STOCK_ISSUE", delivery.requireId()))
                .extracting(row -> row.get("account_code") + " " + signed(row))
                .containsExactlyInAnyOrder("632 400", "156 -400");
        assertThat(inTenant(
                        c,
                        () -> jdbc.sql("select count(*) from sal.delivery_line where sales_order_id = :o")
                                .param("o", orderId)
                                .query(Long.class)
                                .single()))
                .isEqualTo(1L);

        // Giao quá phần chưa giao (6): lập được hai phiếu 4 và 4, phiếu duyệt sau bị chặn.
        UUID a = submittedDelivery(c, orderId, line, "4");
        UUID b = submittedDelivery(c, orderId, line, "4");
        as(c, c.manager(), () -> moves.approve(a, 1, null, null), KEEPER);
        assertThatThrownBy(() -> as(c, c.manager(), () -> moves.approve(b, 1, null, null), KEEPER))
                .satisfies(e -> assertCode(e, SalesErrorCode.DELIVERY_EXCEEDS_ORDER));
        assertOrderLine(c, line, "0", "8");

        // Đóng đơn: không giao thêm.
        long version = version(c, () -> orders.get(orderId));
        assertThatThrownBy(() -> as(c, c.manager(), () -> orders.close(orderId, version, "ngắn"), MANAGER))
                .isInstanceOf(BusinessException.class);
        SalesOrder closed = as(c, c.manager(), () -> orders.close(orderId, version, "Khách hủy phần còn lại"), MANAGER);
        assertThat(closed.isClosed()).isTrue();
        assertThatThrownBy(
                        () -> as(c, c.manager(), () -> orders.close(orderId, version + 1, "Đóng lần hai rồi"), MANAGER))
                .satisfies(e -> assertCode(e, SalesErrorCode.ORDER_NOT_OPEN));
        assertThatThrownBy(() ->
                        as(c, c.keeper(), () -> moves.createFromSource(deliveryInput(orderId, line, "1")), KEEPER))
                .satisfies(e -> assertCode(e, SalesErrorCode.ORDER_NOT_OPEN));

        // Đảo phiếu xuất đầu: SAL-DLV-REV, số đã giao trừ lại.
        StockMove reversal = as(c, c.keeper(), () -> moves.reverse(delivery.requireId(), null, null), KEEPER);
        as(c, c.keeper(), () -> moves.submit(reversal.requireId(), null), KEEPER);
        assertThat(as(c, c.manager(), () -> moves.approve(reversal.requireId(), 1, null, null), KEEPER)
                        .getStatus())
                .isEqualTo(DocumentStatus.POSTED);
        assertOrderLine(c, line, "0", "4");
        processor.processBatch();
        assertThat(entryLines(c, "STOCK_ISSUE", reversal.requireId()))
                .extracting(row -> row.get("account_code") + " " + signed(row))
                .containsExactlyInAnyOrder("156 400", "632 -400");

        integrityJob.run();
        assertThat(inTenant(
                        c,
                        () -> jdbc.sql("select count(*) from plt.document_integrity_issue where document_type in"
                                        + " ('SALES_ORDER', 'QUOTATION', 'STOCK_ISSUE')")
                                .query(Long.class)
                                .single()))
                .as("nội dung băm của đơn bán và phiếu xuất ổn định qua lần nạp lại")
                .isZero();
    }

    @Test
    void anOrderInCartonsIsDeliveredInFullByTheSuggestionInBaseUnitsAcrossOddLots() {
        Company c = withCreditLimit(company("TH"), "100000000");
        UUID carton =
                as(c, c.keeper(), () -> uoms.create("TH-THUNG", "Thùng", 2).requireId(), MASTER);
        UUID milk = as(
                c,
                c.keeper(),
                () -> {
                    UUID id = items.create(
                                    "TH-SUA", "Sữa", ItemType.MERCHANDISE, null, c.uom(), ItemTracking.LOT, false, null)
                            .requireId();
                    conversions.create(id, carton, new BigDecimal("24"));
                    return id;
                },
                MASTER);
        // Hai lô lẻ thùng: 50 / 24 không ghi được bằng bốn chữ số lẻ.
        for (String[] lot : new String[][] {{"L1", "50"}, {"L2", "46"}}) {
            StockMove receipt = as(
                    c,
                    c.keeper(),
                    () -> moves.create(new StockMoveService.ManualInput(
                            MoveType.OPENING,
                            DAY,
                            c.warehouse(),
                            null,
                            null,
                            List.of(new StockMoveService.LineInput(
                                    null,
                                    milk,
                                    c.uom(),
                                    new BigDecimal(lot[1]),
                                    new BigDecimal("100"),
                                    null,
                                    null,
                                    lot[0],
                                    null,
                                    null)))),
                    KEEPER);
            as(c, c.keeper(), () -> moves.submit(receipt.requireId(), null), KEEPER);
            as(c, c.manager(), () -> moves.approve(receipt.requireId(), 1, null, null), KEEPER);
        }
        SalesOrder draft = as(
                c,
                c.seller(),
                () -> orders.create(new SalesOrderService.OrderContent(
                        c.org(),
                        DAY,
                        c.customer(),
                        c.warehouse(),
                        null,
                        "Bán sữa theo thùng",
                        List.of(new SalesLinePricing.LineInput(
                                milk, carton, new BigDecimal("4"), new BigDecimal("5000"), null)))),
                SELLER);
        as(c, c.seller(), () -> orders.submit(draft.requireId(), null), SELLER);
        UUID line = approveOrder(c, c.manager(), draft.requireId())
                .sortedLines()
                .get(0)
                .requireId();
        assertOrderLine(c, line, "96", "0");

        PickSuggestionService.Suggestion suggestion = as(
                c, c.keeper(), () -> picks.forSource(SalesOrder.DOCUMENT_TYPE, draft.requireId(), null, null), KEEPER);
        assertThat(suggestion.lines())
                .extracting(PickSuggestionService.Pick::quantity)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("50"), new BigDecimal("46"));
        StockMove delivery = as(
                c,
                c.keeper(),
                () -> moves.createFromSource(new StockMoveService.SourceInput(
                        SalesOrder.DOCUMENT_TYPE,
                        draft.requireId(),
                        DAY,
                        null,
                        suggestion.lines().stream()
                                .map(pick -> new StockMoveService.LineInput(
                                        pick.sourceLineId(),
                                        null,
                                        pick.uomId(),
                                        pick.quantity(),
                                        null,
                                        pick.locationId(),
                                        null,
                                        pick.lotNo(),
                                        null,
                                        null))
                                .toList())),
                KEEPER);
        as(c, c.keeper(), () -> moves.submit(delivery.requireId(), null), KEEPER);
        as(c, c.manager(), () -> moves.approve(delivery.requireId(), 1, null, null), KEEPER);

        assertOrderLine(c, line, "0", "96");
        assertThat(reservedOf(c, milk, c.warehouse())).isEqualByComparingTo("0");
        assertThat(as(
                                c,
                                c.keeper(),
                                () -> picks.forSource(SalesOrder.DOCUMENT_TYPE, draft.requireId(), null, null),
                                KEEPER)
                        .demands())
                .as("đơn đã giao đủ")
                .isEmpty();
    }

    @Test
    void aDeliveryFromAConsignmentWarehouseCreditsAccount157() {
        Company c = withCreditLimit(company("GB"), "100000000");
        opening(c, c.warehouse(), "10", "100");
        StockMove transfer = as(
                c,
                c.keeper(),
                () -> moves.create(new StockMoveService.ManualInput(
                        MoveType.TRANSFER,
                        DAY,
                        c.warehouse(),
                        c.consignment(),
                        null,
                        List.of(manualLine(c, "5", null)))),
                KEEPER);
        as(c, c.keeper(), () -> moves.submit(transfer.requireId(), null), KEEPER);
        as(c, c.manager(), () -> moves.approve(transfer.requireId(), 1, null, null), KEEPER);

        SalesOrder draft = as(c, c.seller(), () -> orders.create(content(c, c.consignment(), "3", "150")), SELLER);
        as(c, c.seller(), () -> orders.submit(draft.requireId(), null), SELLER);
        SalesOrder approved = approveOrder(c, c.manager(), draft.requireId());
        UUID line = approved.sortedLines().get(0).requireId();
        assertThat(reservedOf(c, c.goods(), c.consignment())).isEqualByComparingTo("3");
        StockMove delivery = postedDelivery(c, draft.requireId(), line, "3");
        assertThat(reservedOf(c, c.goods(), c.consignment())).isEqualByComparingTo("0");

        processor.processBatch();
        assertThat(postingStatus(c, delivery.requireId())).isEqualTo("POSTED");
        assertThat(entryLines(c, "STOCK_ISSUE", delivery.requireId()))
                .extracting(row -> row.get("account_code") + " " + signed(row))
                .containsExactlyInAnyOrder("632 300", "157 -300");
        assertThat(balance(c, "157")).as("chuyển 500 vào 157, giao 300").isEqualByComparingTo("200");
    }

    @Test
    void anInvoicedDeliveryCannotBeReversed() {
        Company c = withCreditLimit(company("HD"), "100000000");
        opening(c, c.warehouse(), "5", "100");
        UUID orderId = submittedOrder(c, "5", "150");
        UUID line = approveOrder(c, c.manager(), orderId).sortedLines().get(0).requireId();
        StockMove delivery = postedDelivery(c, orderId, line, "5");
        // Hóa đơn bán làm ở lát sau: giả lập dòng giao hàng đã lên hóa đơn.
        inTenant(
                c,
                () -> jdbc.sql("update sal.delivery_line set invoiced_quantity = 1 where stock_move_id = :m")
                        .param("m", delivery.requireId())
                        .update());

        StockMove reversal = as(c, c.keeper(), () -> moves.reverse(delivery.requireId(), null, null), KEEPER);
        as(c, c.keeper(), () -> moves.submit(reversal.requireId(), null), KEEPER);
        assertThatThrownBy(() -> as(c, c.manager(), () -> moves.approve(reversal.requireId(), 1, null, null), KEEPER))
                .satisfies(e -> assertCode(e, SalesErrorCode.DELIVERY_INVOICED));
    }

    @Test
    void permissionsTenantIsolationAndMasterDataUsageAreEnforced() throws Exception {
        Company c = withCreditLimit(company("PQ"), "100000000");
        UUID orderId = submittedOrder(c, "1", "100");
        long version = version(c, () -> orders.get(orderId));
        assertThatThrownBy(() -> as(c, c.seller(), () -> orders.approve(orderId, version, null, null), SELLER))
                .as("nhân viên bán hàng không duyệt đơn")
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> as(
                        c,
                        c.manager(),
                        () -> orders.close(orderId, version, "Đóng thử đơn chưa duyệt"),
                        "sales.order:read"))
                .isInstanceOf(AccessDeniedException.class);

        Company other = company("PB");
        assertThatThrownBy(() -> as(other, other.manager(), () -> orders.get(orderId), ALL))
                .as("tenant khác không thấy đơn")
                .isInstanceOf(BusinessException.class);
        Long visible = inTenant(
                other,
                () -> jdbc.sql("select count(*) from sal.sales_order")
                        .query(Long.class)
                        .single());
        assertThat(visible).as("RLS: tenant khác thấy 0 đơn").isZero();

        long customerVersion = as(c, UUID.randomUUID(), () -> customers.get(c.customer()), "masterdata.customer:read")
                .getVersion();
        assertThatThrownBy(() -> as(
                        c,
                        UUID.randomUUID(),
                        () -> customers.deactivate(c.customer(), customerVersion),
                        "masterdata.customer:update"))
                .as("khách hàng còn đơn bán chưa đóng")
                .satisfies(e -> assertCode(e, MasterDataErrorCode.IN_USE));

        // REST: đơn mới qua API, phản hồi trình kèm mặt hàng thiếu.
        String body = "{\"orgUnitId\":\"" + c.org() + "\",\"docDate\":\"" + DAY + "\",\"customerId\":\"" + c.customer()
                + "\",\"warehouseId\":\"" + c.warehouse()
                + "\",\"description\":\"Đơn qua API\",\"lines\":[{\"itemId\":\""
                + c.goods() + "\",\"uomId\":\"" + c.uom() + "\",\"quantity\":\"2\",\"unitPrice\":\"100\"}]}";
        String created = mvc.perform(postJson("/api/sales-orders", body)
                        .with(authentication(TestPrincipals.user(c.tenant(), c.seller(), SELLER))))
                .andExpect(status().isCreated())
                .andExpect(header().exists("ETag"))
                .andExpect(jsonPath("$.totalAmount").value("220"))
                .andExpect(jsonPath("$.lines[0].quantity").value("2.0000"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String id = created.replaceAll("(?s).*?\"id\":\"([0-9a-f-]+)\".*", "$1");
        mvc.perform(postJson("/api/sales-orders/" + id + "/submit", "{}")
                        .with(authentication(TestPrincipals.user(c.tenant(), c.seller(), SELLER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.order.status").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.shortages[0].required").value("2.0000"))
                .andExpect(jsonPath("$.shortages[0].available").value("0.0000"));
        mvc.perform(get("/api/sales-orders")
                        .param("from", DAY.toString())
                        .param("to", DAY.toString())
                        .with(authentication(TestPrincipals.user(c.tenant(), c.seller(), SELLER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(2));
        assertThat(ordersFound(c, "q", "don QUA api")).isEqualTo(1);
        assertThat(ordersFound(c, "q", "don khong co")).isZero();
        assertThat(ordersFound(c, "customerId", c.customer().toString())).isEqualTo(2);
        assertThat(ordersFound(c, "customerId", UUID.randomUUID().toString())).isZero();
        assertThat(ordersFound(c, "orgUnitId", c.org().toString())).isEqualTo(2);
        assertThat(ordersFound(c, "orgUnitId", UUID.randomUUID().toString())).isZero();
        assertThat(ordersFound(c, "q", "dbh-2026"))
                .as("đơn chưa duyệt chưa có số")
                .isZero();
        approveOrder(c, c.manager(), orderId);
        assertThat(ordersFound(c, "q", "dbh-2026-000001")).as("tìm theo số đơn").isEqualTo(1);
        mvc.perform(get("/api/sales-orders/" + id + "/history")
                        .with(authentication(TestPrincipals.user(c.tenant(), c.seller(), SELLER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].action", Matchers.hasItem("SUBMIT")))
                .andExpect(jsonPath("$[*].action", Matchers.not(Matchers.hasItem("APPROVE"))));
    }

    // ---- hỗ trợ ----

    /** Số đơn của ngày {@link #DAY} thỏa bộ lọc. */
    private int ordersFound(Company c, String parameter, String value) throws Exception {
        String body = mvc.perform(get("/api/sales-orders")
                        .param("from", DAY.toString())
                        .param("to", DAY.toString())
                        .param(parameter, value)
                        .with(authentication(TestPrincipals.user(c.tenant(), c.seller(), SELLER))))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return Integer.parseInt(body.replaceAll("(?s).*\"totalItems\":(\\d+).*", "$1"));
    }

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
                                    "Ghế G01",
                                    ItemType.MERCHANDISE,
                                    null,
                                    uom,
                                    ItemTracking.NONE,
                                    false,
                                    null)
                            .requireId();
                    UUID warehouse = warehouses
                            .create(code + "-K1", "Kho chính", WarehouseType.STANDARD, org, null)
                            .requireId();
                    UUID consignment = warehouses
                            .create(code + "-KGB", "Kho hàng gửi đại lý", WarehouseType.CONSIGNMENT, org, null)
                            .requireId();
                    UUID customer = customers
                            .create(code + "-KH", "Khách hàng " + code, null, null, 30)
                            .requireId();
                    tx.executeWithoutResult(s -> initializers.forEach(TenantInitializer::initializeCurrentTenant));
                    return new Company(
                            tenant,
                            org,
                            uom,
                            goods,
                            warehouse,
                            consignment,
                            customer,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            UUID.randomUUID());
                },
                MASTER);
        as(company, UUID.randomUUID(), () -> customers.approve(company.customer(), 0), "masterdata.customer:approve");
        return company;
    }

    /** Đặt hạn mức công nợ của khách hàng bằng SQL (đường đề nghị và duyệt tăng hạn mức có test riêng, ADR 0050). */
    private Company withCreditLimit(Company c, String limit) {
        inTenant(
                c,
                () -> jdbc.sql("update md.customer set credit_limit = :l where id = :id")
                        .param("l", new BigDecimal(limit))
                        .param("id", c.customer())
                        .update());
        return c;
    }

    private static SalesOrderService.OrderContent content(Company c, UUID warehouse, String quantity, String price) {
        return new SalesOrderService.OrderContent(
                c.org(),
                DAY,
                c.customer(),
                warehouse,
                null,
                "Bán ghế",
                List.of(new SalesLinePricing.LineInput(
                        c.goods(), c.uom(), new BigDecimal(quantity), new BigDecimal(price), null)));
    }

    /** Nhân viên bán hàng lập và trình đơn ở kho thường. */
    private UUID submittedOrder(Company c, String quantity, String price) {
        SalesOrder draft = as(c, c.seller(), () -> orders.create(content(c, c.warehouse(), quantity, price)), SELLER);
        as(c, c.seller(), () -> orders.submit(draft.requireId(), null), SELLER);
        return draft.requireId();
    }

    private SalesOrder approveOrder(Company c, UUID approver, UUID id) {
        long version = version(c, () -> orders.get(id));
        return as(c, approver, () -> orders.approve(id, version, null, null), MANAGER);
    }

    private Quotation approveQuotation(Company c, UUID approver, UUID id) {
        long version = version(c, () -> quotations.get(id));
        return as(c, approver, () -> quotations.approve(id, version, null, null), MANAGER);
    }

    private StockMoveService.LineInput manualLine(Company c, String quantity, String unitCost) {
        return new StockMoveService.LineInput(
                null,
                c.goods(),
                c.uom(),
                new BigDecimal(quantity),
                unitCost == null ? null : new BigDecimal(unitCost),
                null,
                null,
                null,
                null,
                null);
    }

    /** Tồn đầu kỳ do thủ kho lập, người quản lý duyệt. */
    private void opening(Company c, UUID warehouse, String quantity, String unitCost) {
        StockMove draft = as(
                c,
                c.keeper(),
                () -> moves.create(new StockMoveService.ManualInput(
                        MoveType.OPENING, DAY, warehouse, null, null, List.of(manualLine(c, quantity, unitCost)))),
                KEEPER);
        as(c, c.keeper(), () -> moves.submit(draft.requireId(), null), KEEPER);
        as(c, c.manager(), () -> moves.approve(draft.requireId(), 1, null, null), KEEPER);
    }

    private static StockMoveService.SourceInput deliveryInput(UUID orderId, UUID line, String quantity) {
        return new StockMoveService.SourceInput(
                SalesOrder.DOCUMENT_TYPE,
                orderId,
                DAY,
                null,
                List.of(new StockMoveService.LineInput(
                        line, null, null, new BigDecimal(quantity), null, null, null, null, null, null)));
    }

    private UUID submittedDelivery(Company c, UUID orderId, UUID line, String quantity) {
        StockMove draft =
                as(c, c.keeper(), () -> moves.createFromSource(deliveryInput(orderId, line, quantity)), KEEPER);
        as(c, c.keeper(), () -> moves.submit(draft.requireId(), null), KEEPER);
        return draft.requireId();
    }

    /** Thủ kho lập phiếu xuất từ đơn bán, người quản lý kho duyệt: ghi sổ tồn và phát SAL-DLV. */
    private StockMove postedDelivery(Company c, UUID orderId, UUID line, String quantity) {
        UUID id = submittedDelivery(c, orderId, line, quantity);
        StockMove posted = as(c, c.manager(), () -> moves.approve(id, 1, null, null), KEEPER);
        assertThat(posted.getStatus()).isEqualTo(DocumentStatus.POSTED);
        return posted;
    }

    /** Công nợ phải thu còn mở của khách hàng: phiếu kế toán Nợ 131 / Có 511. */
    private void receivable(Company c, String amount) {
        BigDecimal value = new BigDecimal(amount);
        JournalVoucher draft = as(
                c,
                UUID.randomUUID(),
                () -> vouchers.create(new JournalVoucherService.VoucherContent(
                        c.org(),
                        DAY,
                        "Công nợ cũ của khách hàng",
                        List.of(
                                new LedgerLine(
                                        "131", value, BigDecimal.ZERO, null, PartnerType.CUSTOMER, c.customer(), null),
                                new LedgerLine("511", BigDecimal.ZERO, value, null, null, null, null)))),
                ACCOUNTANT);
        UUID creator = Objects.requireNonNull(draft.getCreatedBy());
        as(c, creator, () -> vouchers.submit(draft.requireId(), null), ACCOUNTANT);
        long version = version(c, () -> vouchers.get(draft.requireId()));
        assertThat(as(c, UUID.randomUUID(), () -> vouchers.approve(draft.requireId(), version, null, null), ACCOUNTANT)
                        .getStatus())
                .isEqualTo(DocumentStatus.POSTED);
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

    /** Số đang giữ và đã giao của dòng đơn, đọc bằng SQL. */
    private void assertOrderLine(Company c, UUID line, String reserved, String delivered) {
        Map<String, Object> row = inTenant(
                c,
                () -> jdbc.sql("select reserved_quantity, delivered_quantity from sal.sales_order_line where id = :l")
                        .param("l", line)
                        .query()
                        .singleRow());
        assertThat((BigDecimal) row.get("reserved_quantity")).as("đang giữ").isEqualByComparingTo(reserved);
        assertThat((BigDecimal) row.get("delivered_quantity")).as("đã giao").isEqualByComparingTo(delivered);
    }

    private BigDecimal reservedOf(Company c, UUID item, UUID warehouse) {
        return inTenant(
                c,
                () -> jdbc.sql("select coalesce(sum(reserved_quantity), 0) from inv.stock_balance"
                                + " where item_id = :i and warehouse_id = :w")
                        .param("i", item)
                        .param("w", warehouse)
                        .query(BigDecimal.class)
                        .single());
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

    /** Số dư (Nợ trừ Có) của các dòng sổ cái có số hiệu bắt đầu bằng {@code systemCode}. */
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
