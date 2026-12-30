package vn.mep;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.accounting.internal.gl.FiscalPeriodService;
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
import vn.mep.platform.kernel.BaseEntity;
import vn.mep.platform.kernel.TenantInitializer;
import vn.mep.purchasing.internal.order.PurchaseOrder;
import vn.mep.purchasing.internal.order.PurchaseOrderService;
import vn.mep.sales.internal.order.SalesOrder;
import vn.mep.sales.internal.order.SalesOrderService;
import vn.mep.sales.internal.pricelist.SalesLinePricing;
import vn.mep.sales.internal.quotation.Quotation;
import vn.mep.sales.internal.quotation.QuotationService;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/** Bản in của báo giá, đơn mua và phiếu kho qua API thật (ADR 0075): nội dung, dòng báo bản nháp, giá theo quyền, phạm vi đơn vị. */
@MepWorkerIntegrationTest
class PrintedDocumentsIT {

    private static final LocalDate DAY = LocalDate.of(2026, 6, 15);
    private static final String DRAFT = "BẢN NHÁP, CHƯA CÓ HIỆU LỰC";
    private static final String[] WORK = {
        "sales.quote:read",
        "sales.quote:create",
        "sales.quote:approve",
        "sales.order:read",
        "sales.order:create",
        "sales.order:approve",
        "purchasing.order:read",
        "purchasing.order:create",
        "purchasing.order:approve",
        "inventory.stock-move:read",
        "inventory.stock-move:create",
        "inventory.stock-move:update",
        "inventory.stock-move:approve"
    };

    @Autowired
    QuotationService quotations;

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
    FiscalPeriodService periods;

    @Autowired
    List<TenantInitializer> initializers;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    private final UUID author = UUID.randomUUID();
    private final UUID approver = UUID.randomUUID();
    private UUID tenant = UUID.randomUUID();
    private UUID company = UUID.randomUUID();
    private UUID branch = UUID.randomUUID();
    private UUID other = UUID.randomUUID();
    private UUID uom = UUID.randomUUID();
    private UUID chair = UUID.randomUUID();
    private UUID oak = UUID.randomUUID();
    private UUID main = UUID.randomUUID();
    private UUID shop = UUID.randomUUID();
    private UUID customer = UUID.randomUUID();
    private UUID supplier = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        clock.setInstant(Instant.parse("2026-06-15T03:00:00Z"));
        tenant = TenantFixtures.newTenant();
        company = UUID.randomUUID();
        branch = TenantFixtures.newBranch(tenant, company);
        other = TenantFixtures.newBranch(tenant, company);
        AsTenantUser.run(
                tenant,
                () -> {
                    periods.openYear(2026);
                    uom = uoms.create("CAI", "Cái", 0).requireId();
                    chair = item("TP-01", "Ghế gỗ sồi", ItemTracking.NONE);
                    oak = item("NVL-01", "Gỗ sồi xẻ sấy", ItemTracking.LOT);
                    main = warehouses
                            .create("K1", "Kho chính", WarehouseType.STANDARD, branch, null)
                            .requireId();
                    shop = warehouses
                            .create("K2", "Kho cửa hàng", WarehouseType.STANDARD, branch, null)
                            .requireId();
                    customer = customers
                            .create("KH", "Cửa hàng Hoa Sen", "0101234560", "25 Trần Phú, Đà Nẵng", 30)
                            .requireId();
                    supplier = suppliers
                            .create("NCC", "Công ty Gỗ An Phát", null, "Khu công nghiệp Sóng Thần", 30, null)
                            .requireId();
                    tx.executeWithoutResult(s -> initializers.forEach(TenantInitializer::initializeCurrentTenant));
                },
                "masterdata.uom:create",
                "masterdata.item:create",
                "masterdata.warehouse:create",
                "masterdata.customer:create",
                "masterdata.supplier:create",
                "accounting.period:create");
        AsTenantUser.run(
                tenant,
                () -> {
                    customers.approve(customer, 0);
                    suppliers.approve(supplier, 0);
                },
                "masterdata.customer:approve",
                "masterdata.supplier:approve");
        TenantFixtures.runAsTenant(
                tenant,
                () -> tx.executeWithoutResult(s -> {
                    jdbc.sql("update md.customer set credit_limit = 900000000 where id = :id")
                            .param("id", customer)
                            .update();
                    jdbc.sql("""
                            update md.org_unit set name = 'Công ty Nội thất Phương Đông', tax_code = '0301234561',
                                address = '12 Lê Lợi, Huế', phone = '0234 3822 123' where id = :id
                            """).param("id", company).update();
                    jdbc.sql("update md.org_unit set name = 'Chi nhánh Miền Nam' where id = :id")
                            .param("id", branch)
                            .update();
                    profile(author, "Trần Thị Mai");
                    profile(approver, "Nguyễn Văn Hùng");
                }));
    }

    @Test
    void aQuotationIsMarkedAsADraftUntilItIsApproved() throws Exception {
        UUID id = as(
                        author,
                        () -> quotations.create(new QuotationService.QuotationContent(
                                branch,
                                DAY,
                                customer,
                                DAY.plusDays(15),
                                "Báo giá ghế hội trường",
                                List.of(price(chair, "12", "1250000", "5"), price(chair, "1", "100000", null)))))
                .requireId();

        String draft = printed(id, "quotations", null, "bao-gia-nhap.pdf", "sales.quote:read");
        assertThat(draft)
                .contains(
                        DRAFT,
                        "Công ty Nội thất Phương Đông",
                        "Địa chỉ: 12 Lê Lợi, Huế",
                        "Mã số thuế: 0301234561",
                        "Bộ phận: Chi nhánh Miền Nam",
                        "BÁO GIÁ",
                        "Ngày 15 tháng 6 năm 2026",
                        "Số: (cấp khi duyệt)",
                        "Kính gửi: Cửa hàng Hoa Sen",
                        "25 Trần Phú, Đà Nẵng",
                        "Báo giá có hiệu lực đến hết ngày: 30/06/2026",
                        "Ghế gỗ sồi",
                        "1.250.000",
                        "14.250.000",
                        "14.350.000",
                        "đồng",
                        "Đại diện bên bán")
                .doesNotContain("trên hệ thống");
        assertThat(file(id, "quotations", null, "sales.quote:read").getHeader("Content-Disposition"))
                .contains("BG-nhap.pdf");

        Quotation pending = as(author, () -> quotations.submit(id, null));
        assertThat(printed(id, "quotations", null, "bao-gia-cho.pdf", "sales.quote:read"))
                .contains(DRAFT);
        Quotation approved = as(approver, () -> quotations.approve(id, version(pending), null, null));
        assertThat(printed(id, "quotations", null, "bao-gia.pdf", "sales.quote:read"))
                .contains(
                        "Số: " + approved.getDocNo(),
                        "Lập trên hệ thống: Trần Thị Mai, 10:00 ngày 15/06/2026",
                        "Duyệt trên hệ thống: Nguyễn Văn Hùng, 10:00 ngày 15/06/2026")
                .doesNotContain("BẢN NHÁP");
        assertThat(file(id, "quotations", null, "sales.quote:read").getHeader("Content-Disposition"))
                .contains(approved.getDocNo() + ".pdf");

        request(id, "quotations", null, reader(null, "sales.order:read")).andExpect(status().isForbidden());
        request(id, "quotations", null, reader(other, "sales.quote:read")).andExpect(status().isNotFound());
        request(id, "quotations", null, reader(branch, "sales.quote:read")).andExpect(status().isOk());
    }

    @Test
    void aPurchaseOrderHidesEveryPriceFromReadersWithoutThePricePermission() throws Exception {
        UUID id = purchaseOrder().requireId();

        assertThat(printed(
                        id, "purchase-orders", null, "don-mua.pdf", "purchasing.order:read", "purchasing.price:read"))
                .contains(
                        "ĐƠN MUA HÀNG",
                        "Nhà cung cấp: Công ty Gỗ An Phát",
                        "Giao hàng tới: Kho chính, 12 Lê Lợi, Huế",
                        "Gỗ sồi xẻ sấy",
                        "20/06/2026",
                        "21.500",
                        "215.000",
                        "Số tiền bằng chữ",
                        "Nhà cung cấp xác nhận");
        assertThat(printed(id, "purchase-orders", null, "don-mua-khong-gia.pdf", "purchasing.order:read"))
                .contains("ĐƠN MUA HÀNG", "Gỗ sồi xẻ sấy", "20/06/2026")
                .doesNotContain("21.500", "215.000", "Đơn giá", "Thuế", "Tiền hàng", "bằng chữ", "đồng");
        request(id, "purchase-orders", null, reader(other, "purchasing.order:read"))
                .andExpect(status().isNotFound());
    }

    @Test
    void aReceiptIsPrintedToCheckTheGoodsThenAsTheOfficialVoucher() throws Exception {
        PurchaseOrder order = purchaseOrder();
        UUID line = order.sortedLines().get(0).requireId();
        UUID id = as(
                        author,
                        () -> moves.createFromSource(new StockMoveService.SourceInput(
                                PurchaseOrder.DOCUMENT_TYPE,
                                order.requireId(),
                                DAY,
                                null,
                                List.of(new StockMoveService.LineInput(
                                        line,
                                        null,
                                        null,
                                        new BigDecimal("8"),
                                        null,
                                        null,
                                        null,
                                        "GS-01",
                                        LocalDate.of(2027, 12, 31),
                                        null,
                                        new BigDecimal("2"),
                                        null,
                                        null)))))
                .requireId();
        String[] keeper = {"inventory.stock-move:read"};
        String[] accountant = {"inventory.stock-move:read", "inventory.cost:read"};

        assertThat(printed(id, "stock-moves", null, "phieu-nhap-nhap.pdf", keeper))
                .contains(
                        DRAFT,
                        "Mẫu số: 01 - VT",
                        "PHIẾU NHẬP KHO",
                        "Theo: đơn mua số " + order.getDocNo() + ", của Công ty Gỗ An Phát",
                        "Nhập tại kho: Kho chính. Địa điểm: 12 Lê Lợi, Huế",
                        "lô GS-01",
                        "không đạt 2",
                        "NVL-01 Cái 10")
                .doesNotContain("NVL-01 Cái 10 8", "Đơn giá", "Thành tiền", "bằng chữ");

        post(id);
        assertThat(printed(id, "stock-moves", null, "phieu-nhap.pdf", accountant))
                .contains("NVL-01 Cái 10 8 21.500 172.000", "Một trăm bảy mươi hai nghìn đồng", "Kế toán trưởng")
                .doesNotContain("BẢN NHÁP");
        assertThat(printed(id, "stock-moves", null, "phieu-nhap-thu-kho.pdf", keeper))
                .contains("NVL-01 Cái 10 8")
                .doesNotContain("21.500", "172.000", "bằng chữ");

        StockMove reversal = as(author, () -> moves.reverse(id, null, "Nhập nhầm kho"));
        String original = as(author, () -> moves.get(id)).getDocNo();
        assertThat(printed(reversal.requireId(), "stock-moves", null, "phieu-dao.pdf", accountant))
                .contains(DRAFT, "Phiếu đảo của " + original);
        request(id, "stock-moves", "DELIVERY_NOTE", reader(null, keeper))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("MEP-INV-STOCK-MOVE-INVALID"));
        request(id, "stock-moves", "XYZ", reader(null, keeper)).andExpect(status().isBadRequest());
        request(id, "stock-moves", null, reader(other, keeper)).andExpect(status().isNotFound());
    }

    @Test
    void aDeliveryIsPrintedAsAnIssueVoucherAndAsANoteWithoutAnyPrice() throws Exception {
        opening();
        UUID orderId = as(
                        author,
                        () -> salesOrders.create(new SalesOrderService.OrderContent(
                                branch,
                                DAY,
                                customer,
                                main,
                                null,
                                "Bán ghế",
                                List.of(price(chair, "4", "500000", null)))))
                .requireId();
        SalesOrder pending = as(author, () -> salesOrders.submit(orderId, null)).order();
        SalesOrder order = as(approver, () -> salesOrders.approve(orderId, version(pending), null, null));
        UUID id = as(
                        author,
                        () -> moves.createFromSource(
                                new StockMoveService.SourceInput(SalesOrder.DOCUMENT_TYPE, orderId, DAY, null, null)))
                .requireId();
        post(id);

        String[] full = {"inventory.stock-move:read", "inventory.cost:read"};
        assertThat(printed(id, "stock-moves", null, "phieu-xuat.pdf", full))
                .contains(
                        "Mẫu số: 02 - VT",
                        "PHIẾU XUẤT KHO",
                        "Địa chỉ (bộ phận): Cửa hàng Hoa Sen, 25 Trần Phú, Đà Nẵng",
                        "Lý do xuất kho: Xuất bán theo " + order.getDocNo(),
                        "Thực xuất",
                        "TP-01 Cái 4 4 10.000 40.000",
                        "Bốn mươi nghìn đồng",
                        "Giám đốc")
                .doesNotContain("(theo đơn bán");
        assertThat(file(id, "stock-moves", "DELIVERY_NOTE", full).getHeader("Content-Disposition"))
                .contains("giao-hang_PXK-");
        assertThat(printed(id, "stock-moves", "DELIVERY_NOTE", "bien-ban-giao-hang.pdf", full))
                .contains(
                        "BIÊN BẢN GIAO HÀNG",
                        "Bên nhận: Cửa hàng Hoa Sen",
                        "Giao theo: đơn bán số " + order.getDocNo(),
                        "Ghế gỗ sồi",
                        "Người nhận hàng")
                .doesNotContain("10.000", "40.000", "Đơn giá", "Mẫu số");
    }

    @Test
    void aTransferNamesBothWarehousesAndHasNoFormNumber() throws Exception {
        opening();
        UUID id = as(
                        author,
                        () -> moves.create(new StockMoveService.ManualInput(
                                MoveType.TRANSFER, DAY, main, shop, "Bày ở cửa hàng", List.of(line(chair, "3", null)))))
                .requireId();
        post(id);
        assertThat(printed(id, "stock-moves", null, "phieu-chuyen.pdf", "inventory.stock-move:read"))
                .contains(
                        "PHIẾU CHUYỂN KHO",
                        "Lý do: Bày ở cửa hàng",
                        "Xuất tại kho: Kho chính",
                        "Nhập tại kho: Kho cửa hàng",
                        "TP-01 Cái 3 3",
                        "Người vận chuyển")
                .doesNotContain("Mẫu số", "Nợ:", "Thông tư");
    }

    private void profile(UUID user, String name) {
        jdbc.sql("""
                        insert into plt.app_user (id, tenant_id, display_name, status, version, created_at, created_by, updated_at,
                                                  updated_by)
                        values (:id, :tenant, :name, 'ACTIVE', 0, now(), :id, now(), :id)
                        """)
                .param("id", user)
                .param("tenant", tenant)
                .param("name", name)
                .update();
    }

    private UUID item(String code, String name, ItemTracking tracking) {
        return items.create(code, name, ItemType.MERCHANDISE, null, uom, tracking, tracking == ItemTracking.LOT, null)
                .requireId();
    }

    private SalesLinePricing.LineInput price(UUID item, String quantity, String price, @Nullable String discount) {
        return new SalesLinePricing.LineInput(
                item,
                uom,
                new BigDecimal(quantity),
                new BigDecimal(price),
                discount == null ? null : new BigDecimal(discount));
    }

    private StockMoveService.LineInput line(UUID item, String quantity, @Nullable String unitCost) {
        return new StockMoveService.LineInput(
                null,
                item,
                uom,
                new BigDecimal(quantity),
                unitCost == null ? null : new BigDecimal(unitCost),
                null,
                null,
                null,
                null,
                null);
    }

    private void opening() {
        post(as(
                        author,
                        () -> moves.create(new StockMoveService.ManualInput(
                                MoveType.OPENING, DAY, main, null, null, List.of(line(chair, "10", "10000")))))
                .requireId());
    }

    private void post(UUID id) {
        StockMove pending = as(author, () -> moves.submit(id, null));
        as(approver, () -> moves.approve(id, version(pending), null, null));
    }

    private PurchaseOrder purchaseOrder() {
        UUID id = as(
                        author,
                        () -> purchaseOrders.create(new PurchaseOrderService.OrderContent(
                                branch,
                                DAY,
                                supplier,
                                main,
                                "Mua gỗ tháng sáu",
                                List.of(new PurchaseOrderService.LineInput(
                                        oak,
                                        uom,
                                        BigDecimal.TEN,
                                        new BigDecimal("21500"),
                                        null,
                                        LocalDate.of(2026, 6, 20))))))
                .requireId();
        PurchaseOrder pending = as(author, () -> purchaseOrders.submit(id, null));
        return as(approver, () -> purchaseOrders.approve(id, version(pending), null, null));
    }

    private <T> T as(UUID user, Supplier<T> action) {
        return AsTenantUser.callAsUser(tenant, user, action, WORK);
    }

    private static long version(BaseEntity entity) {
        return Objects.requireNonNull(entity.getVersion());
    }

    /** Người chỉ đọc; {@code unit} trống là quyền ở toàn doanh nghiệp. */
    private Authentication reader(@Nullable UUID unit, String... permissions) {
        return unit == null
                ? TestPrincipals.newUser(tenant, permissions)
                : TestPrincipals.scopedUser(tenant, UUID.randomUUID(), unit, permissions);
    }

    private ResultActions request(UUID id, String path, @Nullable String form, Authentication who) throws Exception {
        return mvc.perform(get("/api/" + path + "/" + id + "/pdf" + (form == null ? "" : "?form=" + form))
                .with(authentication(who)));
    }

    private MockHttpServletResponse file(UUID id, String path, @Nullable String form, String... permissions)
            throws Exception {
        MockHttpServletResponse response =
                request(id, path, form, reader(null, permissions)).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
        assertThat(response.getContentType()).isEqualTo("application/pdf");
        return response;
    }

    /** Chữ trên bản in; tệp để lại ở {@code target/printed} cho người sửa bố cục mở xem. */
    private String printed(UUID id, String path, @Nullable String form, String keepAs, String... permissions)
            throws Exception {
        byte[] pdf = file(id, path, form, permissions).getContentAsByteArray();
        Files.write(Files.createDirectories(Path.of("target", "printed")).resolve(keepAs), pdf);
        return text(pdf);
    }

    private static String text(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            return stripper.getText(document);
        }
    }
}
