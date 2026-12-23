package vn.mep;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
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
import org.junit.jupiter.api.Test;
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
import vn.mep.platform.internal.document.DocumentIntegrityJob;
import vn.mep.platform.internal.integration.IntegrationDispatchJob;
import vn.mep.platform.internal.integration.IntegrationResultJob;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.security.ServiceClient;
import vn.mep.platform.internal.tenant.TenantOperatorService;
import vn.mep.platform.internal.tenant.TenantProvisioningJob;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.StubIntegrationGateway;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Cổng GĐ 2 (MVP): vòng mua và vòng bán quý 1/2027 của {@code docs/phases/gd2/data/README.md}, 26 nghiệp vụ, chạy một lần theo bình quân
 * di động và một lần theo FIFO. Mọi chứng từ lập, trình, duyệt qua REST bởi người dùng mang đúng quyền của <b>vai trò mẫu</b> đọc từ bảng
 * {@code plt} (thêm một vai trò "Trưởng phòng mua" do quản trị doanh nghiệp tạo); hóa đơn điện tử qua gateway giả, bút toán do bộ hạch
 * toán ghi. Số mong đợi tính tay ở tài liệu, không lấy từ chương trình.
 */
@MepWorkerIntegrationTest
class Gd2GateIT {

    private static final String MOVES = "/api/stock-moves";
    private static final String PURCHASE_ORDERS = "/api/purchase-orders";
    private static final String SUPPLIER_INVOICES = "/api/supplier-invoices";
    private static final String SALES_ORDERS = "/api/sales-orders";
    private static final String SALES_INVOICES = "/api/sales-invoices";
    private static final String SALES_RETURNS = "/api/sales-returns";
    private static final String STOCK_COUNTS = "/api/stock-counts";
    private static final String PURCHASING_MANAGER_ROLE = "Trưởng phòng mua";

    /** Người của doanh nghiệp mẫu và vai trò của họ. */
    private enum Who {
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
        DIRECTOR("Giám đốc");

        private final String role;

        Who(String role) {
            this.role = role;
        }
    }

    /** Số khác nhau giữa hai phương pháp giá (mục 3, 4, 7 của bộ số liệu). */
    private record Expected(
            String method,
            String delivery2,
            String transfer,
            String delivery3,
            String returned,
            String cogs,
            String goods,
            String consigned,
            String total) {}

    private static final Expected MOVING_AVERAGE = new Expected(
            "MOVING_AVERAGE",
            "51428571",
            "10285715",
            "4114286",
            "5142857",
            "80400000",
            "15428571",
            "6171429",
            "38500000");
    private static final Expected FIFO = new Expected(
            "FIFO", "51000000", "10500000", "4200000", "5100000", "80100000", "15600000", "6300000", "38800000");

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
    IntegrationResultJob resultJob;

    @Autowired
    DocumentIntegrityJob integrityJob;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    private final Map<Who, UUID> users = new EnumMap<>(Who.class);
    private final Map<Who, Set<String>> permissions = new EnumMap<>(Who.class);
    private final Map<UUID, String> partnerCodes = new LinkedHashMap<>();

    private UUID tenant;
    private UUID org;
    private UUID piece;
    private UUID kilogram;
    private UUID pump;
    private UUID steel;
    private UUID mainWarehouse;
    private UUID agentWarehouse;
    private UUID supplier;
    private UUID supplierBankAccount;
    private UUID customer1;
    private UUID customer2;
    private UUID bank;

    @Test
    void theQuarterClosesWithMovingAverageCost() throws Exception {
        runQuarter(MOVING_AVERAGE);
    }

    @Test
    void theQuarterClosesWithFifoCost() throws Exception {
        runQuarter(FIFO);
    }

    private void runQuarter(Expected expected) throws Exception {
        // Trước khi đặt đồng hồ sang 2027: dòng plt.job_run của năm 2027 sẽ che "lần chạy gần nhất" của
        // TenantProvisioningJobIT.
        registerCompany();
        on("2027-01-02");
        setUpCompany(expected.method());

        // 1. Góp vốn.
        UUID capital = submitted(
                Who.ACCOUNTANT,
                "/api/journal-vouchers",
                body(
                        "orgUnitId",
                        org,
                        "docDate",
                        "2027-01-02",
                        "description",
                        "Góp vốn",
                        "lines",
                        List.of(
                                body("accountCode", "112", "debit", "500000000"),
                                body("accountCode", "41111", "credit", "500000000"))));
        approve(Who.CHIEF, "/api/journal-vouchers", capital, "POSTED");
        assertEntry("JOURNAL_VOUCHER", capital, "112 500000000", "41111 -500000000");

        // 2. Đề nghị mua.
        on("2027-01-03");
        UUID requisition = submitted(
                Who.BUYER,
                "/api/requisitions",
                body(
                        "orgUnitId",
                        org,
                        "docDate",
                        "2027-01-03",
                        "description",
                        "Hàng quý 1",
                        "lines",
                        List.of(
                                body("itemId", pump, "uomId", piece, "quantity", "100"),
                                body("itemId", steel, "uomId", kilogram, "quantity", "1000"))));
        approve(Who.PURCHASING_MANAGER, "/api/requisitions", requisition, "APPROVED");

        // 3. Đơn mua từ đề nghị, 132 triệu nên hai cấp duyệt.
        on("2027-01-04");
        UUID purchaseOrder = id(ok(
                Who.BUYER,
                postJson(
                        PURCHASE_ORDERS + "/from-requisition",
                        text(body(
                                "requisitionId",
                                requisition,
                                "orgUnitId",
                                org,
                                "docDate",
                                "2027-01-04",
                                "supplierId",
                                supplier,
                                "warehouseId",
                                mainWarehouse)))));
        JsonNode priced = update(
                Who.BUYER,
                PURCHASE_ORDERS,
                purchaseOrder,
                body(
                        "orgUnitId",
                        org,
                        "docDate",
                        "2027-01-04",
                        "supplierId",
                        supplier,
                        "warehouseId",
                        mainWarehouse,
                        "description",
                        "Mua hàng quý 1",
                        "lines",
                        List.of(
                                body("itemId", pump, "uomId", piece, "quantity", "100", "unitPrice", "1000000"),
                                body("itemId", steel, "uomId", kilogram, "quantity", "1000", "unitPrice", "20000"))));
        assertAmount(priced, "totalAmount", "132000000");
        submit(Who.BUYER, PURCHASE_ORDERS, purchaseOrder);
        approve(Who.PURCHASING_MANAGER, PURCHASE_ORDERS, purchaseOrder, "PENDING_APPROVAL");
        JsonNode order1 = approve(Who.DIRECTOR, PURCHASE_ORDERS, purchaseOrder, "APPROVED");
        assertThat(order1.get("docNo").asString()).isEqualTo("DMH-2027-000001");
        UUID pumpLine = lineOf(order1, pump);
        UUID steelLine = lineOf(order1, steel);

        // 4. Nhận hàng lần 1, thép có 50 kg không đạt.
        on("2027-01-06");
        UUID receipt1 = submitted(
                Who.BUYER_2,
                MOVES,
                MOVES + "/from-source",
                fromSource(
                        "PURCHASE_ORDER",
                        purchaseOrder,
                        "2027-01-06",
                        body("sourceLineId", pumpLine, "quantity", "60"),
                        body(
                                "sourceLineId",
                                steelLine,
                                "quantity",
                                "950",
                                "rejectedQuantity",
                                "50",
                                "lotNo",
                                "L1",
                                "inspectionNote",
                                "Rỉ bề mặt")));
        // Người lập đơn mua không duyệt phiếu nhập của chính đơn đó, kể cả khi có quyền duyệt phiếu kho.
        assertRefused(
                callAs(
                        Who.BUYER,
                        approval(Who.BUYER, MOVES, receipt1),
                        "inventory.stock-move:approve",
                        "inventory.stock-move:read"),
                "MEP-PUR-SELF-RECEIPT");
        approve(Who.KEEPER, MOVES, receipt1, "POSTED");
        drain();
        assertEntry("STOCK_RECEIPT", receipt1, "156 60000000", "152 19000000", "3388:NCC1 -79000000");

        // 5. Nhận nốt 40 máy bơm; phiếu thứ ba vượt đơn bị chặn.
        on("2027-01-10");
        UUID receipt2 = submitted(
                Who.KEEPER,
                MOVES,
                MOVES + "/from-source",
                fromSource(
                        "PURCHASE_ORDER",
                        purchaseOrder,
                        "2027-01-10",
                        body("sourceLineId", pumpLine, "quantity", "40")));
        // Phiếu thứ ba lập khi hai phiếu còn cùng chờ duyệt: chặn dưới khóa đơn mua lúc duyệt; lập sau khi đã nhận đủ:
        // chặn ngay ở nháp.
        Map<String, Object> onePumpMore = fromSource(
                "PURCHASE_ORDER", purchaseOrder, "2027-01-10", body("sourceLineId", pumpLine, "quantity", "1"));
        UUID excess = submitted(Who.KEEPER, MOVES, MOVES + "/from-source", onePumpMore);
        approve(Who.KEEPER_2, MOVES, receipt2, "POSTED");
        drain();
        assertEntry("STOCK_RECEIPT", receipt2, "156 40000000", "3388:NCC1 -40000000");
        refusedApproval(Who.KEEPER, Who.KEEPER_2, MOVES, excess, "MEP-PUR-RECEIPT-EXCEEDS-ORDER");
        assertRefused(
                call(Who.KEEPER, postJson(MOVES + "/from-source", text(onePumpMore))), "MEP-INV-STOCK-MOVE-INVALID");

        // 6. Hóa đơn mua của phiếu nhập 1.
        on("2027-01-12");
        UUID pumpReceived1 = receivedLine(receipt1, pump);
        UUID steelReceived = receivedLine(receipt1, steel);
        UUID pumpReceived2 = receivedLine(receipt2, pump);
        Map<String, Object> firstInvoice = supplierInvoice(
                "2027-01-12",
                "0000123",
                body("receiptLineId", pumpReceived1, "quantity", "60", "unitPrice", "1000000"),
                body("receiptLineId", steelReceived, "quantity", "950", "unitPrice", "20000"));
        UUID purchaseInvoice1 = submitted(Who.ACCOUNTANT, SUPPLIER_INVOICES, firstInvoice);
        JsonNode approvedInvoice1 = approve(Who.CHIEF, SUPPLIER_INVOICES, purchaseInvoice1, "APPROVED");
        assertAmount(approvedInvoice1, "totalAmount", "86900000");
        assertThat(approvedInvoice1.get("dueDate").asString()).isEqualTo("2027-02-11");
        drain();
        assertStatus(Who.ACCOUNTANT, SUPPLIER_INVOICES, purchaseInvoice1, "POSTED");
        assertEntry("SUPPLIER_INVOICE", purchaseInvoice1, "3388:NCC1 79000000", "1331 7900000", "331:NCC1 -86900000");
        refused(
                Who.ACCOUNTANT,
                Who.CHIEF,
                SUPPLIER_INVOICES,
                SUPPLIER_INVOICES,
                supplierInvoice(
                        "2027-01-12",
                        "0000124",
                        body("receiptLineId", pumpReceived1, "quantity", "60", "unitPrice", "1000000")),
                "MEP-PUR-INVOICE-QUANTITY-EXCEEDED");

        // 7. Báo giá.
        on("2027-01-15");
        UUID quotation = submitted(
                Who.SELLER,
                "/api/quotations",
                body(
                        "orgUnitId",
                        org,
                        "docDate",
                        "2027-01-15",
                        "customerId",
                        customer1,
                        "description",
                        "Báo giá máy bơm",
                        "lines",
                        List.of(body("itemId", pump, "uomId", piece, "quantity", "30", "unitPrice", "1500000"))));
        approve(Who.SALES_MANAGER, "/api/quotations", quotation, "APPROVED");

        // 8. Đơn bán từ báo giá: trong hạn mức, giữ 30.
        on("2027-01-16");
        UUID salesOrder1 = submitted(
                Who.SELLER,
                SALES_ORDERS,
                SALES_ORDERS + "/from-quotation",
                body("quotationId", quotation, "docDate", "2027-01-16", "warehouseId", mainWarehouse));
        JsonNode checked1 = read(Who.SELLER, SALES_ORDERS, salesOrder1);
        assertAmount(checked1, "creditExposure", "49500000");
        assertThat(isNull(checked1, "exceptionReason")).isTrue();
        JsonNode approvedOrder1 = approve(Who.SALES_MANAGER, SALES_ORDERS, salesOrder1, "APPROVED");
        assertStock(pump, mainWarehouse, "100", "30", "70", "100000000");

        // 9. Giao hàng.
        on("2027-01-18");
        UUID delivery1 = deliver(salesOrder1, lineOf(approvedOrder1, pump), "30", "2027-01-18");
        assertEntry("STOCK_ISSUE", delivery1, "632 30000000", "156 -30000000");
        assertStock(pump, mainWarehouse, "70", "0", "70", "70000000");

        // 10. Hóa đơn bán phát hành ngay.
        on("2027-01-20");
        UUID invoice1 = salesInvoice(customer1, delivery1, "30", "2027-01-20");
        issue("SALES_INVOICE", invoice1, "00000001", "2027-01-20");
        assertEntry("SALES_INVOICE", invoice1, "131:KH1 49500000", "511 -45000000", "33311 -4500000");
        assertThat(read(Who.ACCOUNTANT, SALES_INVOICES, invoice1).get("docNo").asString())
                .isEqualTo("HDB-2027-000001");

        // 11. Hóa đơn mua lệch giá: thêm một cấp duyệt, chênh lệch vào giá trị tồn.
        on("2027-01-25");
        UUID purchaseInvoice2 = submitted(
                Who.ACCOUNTANT,
                SUPPLIER_INVOICES,
                supplierInvoice(
                        "2027-01-25",
                        "0000140",
                        body("receiptLineId", pumpReceived2, "quantity", "40", "unitPrice", "1050000")));
        JsonNode variance = read(Who.ACCOUNTANT, SUPPLIER_INVOICES, purchaseInvoice2);
        assertThat(variance.get("priceVariance").asBoolean()).isTrue();
        assertThat(variance.get("extraApprovalLevels").asInt()).isEqualTo(1);
        approve(Who.CHIEF, SUPPLIER_INVOICES, purchaseInvoice2, "PENDING_APPROVAL");
        JsonNode approvedInvoice2 = approve(Who.CHIEF_2, SUPPLIER_INVOICES, purchaseInvoice2, "APPROVED");
        assertThat(approvedInvoice2.get("dueDate").asString()).isEqualTo("2027-02-24");
        drain();
        assertEntry(
                "SUPPLIER_INVOICE",
                purchaseInvoice2,
                "3388:NCC1 40000000",
                "156 2000000",
                "1331 4200000",
                "331:NCC1 -46200000");
        assertStock(pump, mainWarehouse, "70", "0", "70", "72000000");

        // 12. Thu tiền một phần.
        on("2027-01-26");
        UUID receiptVoucher = submitted(
                Who.CASHIER,
                "/api/receipts",
                body(
                        "orgUnitId",
                        org,
                        "docDate",
                        "2027-01-26",
                        "cashAccountId",
                        bank,
                        "customerId",
                        customer1,
                        "payerName",
                        "Khách hàng 1",
                        "amount",
                        "40000000",
                        "description",
                        "Thu tiền hóa đơn 1",
                        "lines",
                        List.of(settle("SALES_INVOICE", invoice1, "40000000"))));
        approve(Who.CHIEF, "/api/receipts", receiptVoucher, "APPROVED");
        drain();
        assertEntry("RECEIPT", receiptVoucher, "112 40000000", "131:KH1 -40000000");

        // 13. Trả nhà cung cấp.
        on("2027-01-28");
        UUID payment1 = pay("2027-01-28", purchaseInvoice1, "86900000");
        assertEntry("PAYMENT", payment1, "331:NCC1 86900000", "112 -86900000");
        assertReconciled("2027-01-31", "19000000", "72000000", "0", "91000000");

        // 14. Đơn bán vượt hạn mức: luồng ngoại lệ hai cấp. Người duyệt biết qua GET /api/updates.
        on("2027-02-01");
        String beforeSubmit = updatesVersion(Who.SALES_MANAGER);
        UUID salesOrder2 =
                submitted(Who.SELLER, SALES_ORDERS, salesOrder(customer1, mainWarehouse, "60", "2027-02-01"));
        assertThat(changedIds(Who.SALES_MANAGER, beforeSubmit, "sal.sales_order"))
                .as("đơn chờ duyệt xuất hiện ở lần hỏi kế tiếp")
                .contains(salesOrder2);
        JsonNode checked2 = read(Who.SELLER, SALES_ORDERS, salesOrder2);
        assertAmount(checked2, "creditExposure", "108500000");
        assertThat(checked2.get("exceptionReason").asString()).isEqualTo("CREDIT_LIMIT");
        approve(Who.SALES_MANAGER, SALES_ORDERS, salesOrder2, "PENDING_APPROVAL");
        JsonNode approvedOrder2 = approve(Who.DIRECTOR, SALES_ORDERS, salesOrder2, "APPROVED");
        assertStock(pump, mainWarehouse, "70", "60", "10", "72000000");

        // 15. Giao một phần.
        on("2027-02-03");
        UUID delivery2 = deliver(salesOrder2, lineOf(approvedOrder2, pump), "50", "2027-02-03");
        assertEntry("STOCK_ISSUE", delivery2, "632 " + expected.delivery2(), "156 -" + expected.delivery2());

        // 16. Hóa đơn của lần giao đó.
        on("2027-02-05");
        UUID invoice2 = salesInvoice(customer1, delivery2, "50", "2027-02-05");
        issue("SALES_INVOICE", invoice2, "00000002", "2027-02-05");
        assertEntry("SALES_INVOICE", invoice2, "131:KH1 82500000", "511 -75000000", "33311 -7500000");

        // 17. Gửi 10 cái sang kho đại lý: vừa đủ phần chưa giữ, thêm một cái là bị chặn.
        on("2027-02-06");
        UUID transfer = submitted(Who.KEEPER, MOVES, transfer("10"));
        approve(Who.KEEPER_2, MOVES, transfer, "POSTED");
        drain();
        assertEntry("STOCK_TRANSFER", transfer, "157 " + expected.transfer(), "156 -" + expected.transfer());
        refused(Who.KEEPER, Who.KEEPER_2, MOVES, MOVES, transfer("1"), "MEP-INV-INSUFFICIENT-STOCK");

        // 18, 19. Bán từ kho đại lý: giá vốn ghi Có 157.
        on("2027-02-10");
        UUID salesOrder3 =
                submitted(Who.SELLER, SALES_ORDERS, salesOrder(customer2, agentWarehouse, "4", "2027-02-10"));
        JsonNode approvedOrder3 = approve(Who.SALES_MANAGER, SALES_ORDERS, salesOrder3, "APPROVED");
        UUID delivery3 = deliver(salesOrder3, lineOf(approvedOrder3, pump), "4", "2027-02-10");
        assertEntry("STOCK_ISSUE", delivery3, "632 " + expected.delivery3(), "157 -" + expected.delivery3());

        // 20. Gateway lỗi lần đầu: hóa đơn chờ phát hành, chưa có bút toán; gửi lại thì phát hành.
        on("2027-02-12");
        StubIntegrationGateway.respond(tenant, 503);
        UUID invoice3 = salesInvoice(customer2, delivery3, "4", "2027-02-12");
        dispatchJob.run();
        drain();
        assertThat(read(Who.ACCOUNTANT, SALES_INVOICES, invoice3)
                        .get("einvoiceStatus")
                        .asString())
                .isEqualTo("PENDING_ISSUE");
        assertEntry("SALES_INVOICE", invoice3);
        StubIntegrationGateway.respond(tenant, 202);
        clock.advance(Duration.ofMinutes(2));
        String beforeIssue = updatesVersion(Who.ACCOUNTANT);
        issue("SALES_INVOICE", invoice3, "00000003", "2027-02-12");
        assertThat(changedIds(Who.ACCOUNTANT, beforeIssue, "sal.invoice"))
                .as("trạng thái hóa đơn điện tử đổi thì giao diện biết")
                .contains(invoice3);
        assertEntry("SALES_INVOICE", invoice3, "131:KH2 6600000", "511 -6000000", "33311 -600000");

        // 21. Khách trả lại 5 cái của hóa đơn 2.
        on("2027-02-15");
        UUID invoiceLine = lineOf(read(Who.SELLER, SALES_INVOICES, invoice2), pump);
        UUID salesReturn = submitted(
                Who.SELLER,
                SALES_RETURNS,
                body(
                        "kind",
                        "RETURN",
                        "invoiceId",
                        invoice2,
                        "docDate",
                        "2027-02-15",
                        "warehouseId",
                        mainWarehouse,
                        "reason",
                        "Hàng lỗi",
                        "lines",
                        List.of(body("invoiceLineId", invoiceLine, "quantity", "5"))));
        approve(Who.SALES_MANAGER, SALES_RETURNS, salesReturn, "APPROVED");
        issue("SALES_RETURN", salesReturn, "00000004", "2027-02-15");
        assertEntry("SALES_RETURN", salesReturn, "521 7500000", "33311 750000", "131:KH1 -8250000");

        // 22. Hàng trả lại về kho theo giá vốn lần giao gốc.
        on("2027-02-16");
        UUID returnReceipt = submitted(
                Who.KEEPER,
                MOVES,
                MOVES + "/from-source",
                body("sourceDocType", "SALES_RETURN", "sourceDocId", salesReturn, "docDate", "2027-02-16"));
        approve(Who.KEEPER_2, MOVES, returnReceipt, "POSTED");
        drain();
        assertEntry("STOCK_RECEIPT", returnReceipt, "156 " + expected.returned(), "632 -" + expected.returned());

        // 23. Xuất dùng chung; biên bản kiểm kê lập trước lúc phiếu này ghi sổ nên số hệ thống thành cũ.
        on("2027-02-20");
        UUID overhead = submitted(
                Who.KEEPER,
                MOVES,
                body(
                        "moveType",
                        "OVERHEAD",
                        "docDate",
                        "2027-02-20",
                        "warehouseId",
                        mainWarehouse,
                        "lines",
                        List.of(body(
                                "itemId",
                                steel,
                                "uomId",
                                kilogram,
                                "quantity",
                                "100",
                                "lotNo",
                                "L1",
                                "expenseAccountCode",
                                "6272",
                                "expenseOrgUnitId",
                                org))));
        on("2027-02-28");
        UUID count = id(ok(
                Who.KEEPER, postJson(STOCK_COUNTS, text(body("warehouseId", mainWarehouse, "docDate", "2027-02-28")))));
        enterCount(count);
        approve(Who.KEEPER_2, MOVES, overhead, "POSTED");
        drain();
        assertEntry("STOCK_ISSUE", overhead, "6272 2000000", "152 -2000000");

        // 24. Kiểm kê thiếu 5 kg thép: hai cấp duyệt.
        assertRefused(
                call(Who.KEEPER, postJson(STOCK_COUNTS + "/" + count + "/submit", "{}")), "MEP-INV-STOCK-COUNT-STALE");
        JsonNode recounted = ok(
                Who.KEEPER,
                postJson(STOCK_COUNTS + "/" + count + "/recalculate", "{}")
                        .header("If-Match", etag(Who.KEEPER, STOCK_COUNTS, count)));
        for (JsonNode line : recounted.get("lines")) {
            boolean isSteel = line.get("itemId").asString().equals(steel.toString());
            assertAmount(line, "systemQuantity", isSteel ? "850" : "15");
            assertAmount(line, "countedQuantity", isSteel ? "845" : "15");
        }
        submit(Who.KEEPER, STOCK_COUNTS, count);
        approve(Who.CHIEF, STOCK_COUNTS, count, "PENDING_APPROVAL");
        approve(Who.DIRECTOR, STOCK_COUNTS, count, "POSTED");
        drain();
        assertEntry("STOCK_COUNT", count, "1381 100000", "152 -100000");

        // 25. Đóng phần chưa giao của đơn 2.
        on("2027-03-01");
        assertStock(pump, mainWarehouse, "15", "10", "5", expected.goods());
        ok(
                Who.SALES_MANAGER,
                postJson(
                                SALES_ORDERS + "/" + salesOrder2 + "/close",
                                text(body("reason", "Khách không lấy phần còn lại")))
                        .header("If-Match", etag(Who.SALES_MANAGER, SALES_ORDERS, salesOrder2)));

        // 26. Trả hết nhà cung cấp.
        on("2027-03-10");
        UUID payment2 = pay("2027-03-10", purchaseInvoice2, "46200000");
        assertEntry("PAYMENT", payment2, "331:NCC1 46200000", "112 -46200000");

        // ---- Mong đợi tại 31/03/2027 ----
        on("2027-03-31");
        assertThat(ledgerBalances())
                .isEqualTo(new TreeMap<>(Map.ofEntries(
                        Map.entry("112", "406900000"),
                        Map.entry("131:KH1", "83750000"),
                        Map.entry("131:KH2", "6600000"),
                        Map.entry("1331", "12100000"),
                        Map.entry("1381", "100000"),
                        Map.entry("152", "16900000"),
                        Map.entry("156", expected.goods()),
                        Map.entry("157", expected.consigned()),
                        Map.entry("331:NCC1", "0"),
                        Map.entry("3388:NCC1", "0"),
                        Map.entry("33311", "-11850000"),
                        Map.entry("41111", "-500000000"),
                        Map.entry("511", "-126000000"),
                        Map.entry("521", "7500000"),
                        Map.entry("6272", "2000000"),
                        Map.entry("632", expected.cogs()))));
        assertThat(entryCount()).as("19 bút toán, không thừa").isEqualTo(19);

        assertStock(pump, mainWarehouse, "15", "0", "15", expected.goods());
        assertStock(pump, agentWarehouse, "6", "0", "6", expected.consigned());
        assertStock(steel, mainWarehouse, "845", "0", "845", "16900000");
        JsonNode lots = items(Who.KEEPER, "/api/stock-location-balances?itemId=" + steel);
        assertThat(lots.size()).isEqualTo(1);
        JsonNode lot = items(Who.KEEPER, "/api/lots?itemId=" + steel).get(0);
        assertThat(lot.get("lotNo").asString()).isEqualTo("L1");
        assertThat(lots.get(0).get("lotId").asString()).isEqualTo(lot.get("id").asString());
        assertAmount(lots.get(0), "quantity", "845");

        assertReconciled("2027-03-31", "16900000", expected.goods(), expected.consigned(), expected.total());
        assertReconciled("2027-01-31", "19000000", "72000000", "0", "91000000");

        assertThat(openItem(customer1, invoice1)).isEqualTo("49500000 9500000 2027-02-19");
        assertThat(openItem(customer1, invoice2)).isEqualTo("82500000 74250000 2027-03-07");
        assertThat(openItem(customer2, invoice3)).isEqualTo("6600000 6600000 2027-02-27");
        assertThat(openItem(supplier, purchaseInvoice1)).isEqualTo("86900000 0 2027-02-11");
        assertThat(openItem(supplier, purchaseInvoice2)).isEqualTo("46200000 0 2027-02-24");

        assertOrderLine(Who.BUYER, PURCHASE_ORDERS, purchaseOrder, pump, "receivedQuantity", "100");
        assertOrderLine(Who.BUYER, PURCHASE_ORDERS, purchaseOrder, steel, "receivedQuantity", "950");
        assertOrderLine(Who.BUYER, PURCHASE_ORDERS, purchaseOrder, steel, "rejectedQuantity", "50");
        assertThat(items(Who.ACCOUNTANT, "/api/receipt-lines?supplierId=" + supplier)
                        .size())
                .as("mọi dòng nhận hàng đã lên hóa đơn")
                .isZero();
        for (Map.Entry<UUID, String> order :
                Map.of(salesOrder1, "30", salesOrder2, "50", salesOrder3, "4").entrySet()) {
            assertOrderLine(Who.SELLER, SALES_ORDERS, order.getKey(), pump, "deliveredQuantity", order.getValue());
            assertOrderLine(Who.SELLER, SALES_ORDERS, order.getKey(), pump, "invoicedQuantity", order.getValue());
            assertOrderLine(Who.SELLER, SALES_ORDERS, order.getKey(), pump, "reservedQuantity", "0");
        }
        assertThat(isNull(read(Who.SELLER, SALES_ORDERS, salesOrder2), "closedAt"))
                .isFalse();

        assertThat(count("select count(*) from acc.posting_event where status <> 'POSTED'"))
                .as("không sự kiện nào nằm ở hàng đợi lỗi")
                .isZero();
        integrityJob.run();
        assertThat(count("select count(*) from plt.document_integrity_issue"))
                .as("mã băm của mọi chứng từ đã ghi sổ còn khớp")
                .isZero();
    }

    // ---- dựng doanh nghiệp ----

    /** Đăng ký doanh nghiệp mới và khởi tạo bằng job thật. */
    private void registerCompany() {
        UUID admin = UUID.randomUUID();
        users.put(Who.ADMIN, admin);
        String code = "gd2-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        tenant = asOperator(() -> operator.register(code, "Công ty mẫu GĐ 2", null, admin, "Quản trị"));
        provisioning.run();
    }

    /** Vai trò, người dùng, dữ liệu chủ, luồng duyệt và phương pháp giá theo mục 1 của bộ số liệu. */
    private void setUpCompany(String costingMethod) throws Exception {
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

        org = create(
                Who.ADMIN,
                "/api/org-units",
                body("code", "DV1", "name", "Công ty", "unitType", "LEGAL_ENTITY", "taxCode", "0101234567"));
        piece = create(Who.ADMIN, "/api/uoms", body("code", "CAI", "name", "Cái", "decimals", 0));
        kilogram = create(Who.ADMIN, "/api/uoms", body("code", "KG", "name", "Kilôgam", "decimals", 3));
        pump = create(
                Who.ADMIN,
                "/api/items",
                body("code", "HH01", "name", "Máy bơm", "itemType", "MERCHANDISE", "baseUomId", piece));
        steel = create(
                Who.ADMIN,
                "/api/items",
                body(
                        "code",
                        "NVL01",
                        "name",
                        "Thép tấm",
                        "itemType",
                        "RAW_MATERIAL",
                        "baseUomId",
                        kilogram,
                        "tracking",
                        "LOT"));
        mainWarehouse = create(
                Who.ADMIN,
                "/api/warehouses",
                body("code", "K-HN", "name", "Kho Hà Nội", "warehouseType", "STANDARD", "orgUnitId", org));
        agentWarehouse = create(
                Who.ADMIN,
                "/api/warehouses",
                body("code", "K-DL", "name", "Hàng gửi đại lý", "warehouseType", "CONSIGNMENT", "orgUnitId", org));
        supplier = create(
                Who.BUYER, "/api/suppliers", body("code", "NCC1", "name", "Nhà cung cấp 1", "paymentTermDays", 30));
        approvePartner(Who.CHIEF, "/api/suppliers", supplier);
        customer1 = customer("KH1", 30, "100000000");
        customer2 = customer("KH2", 15, "50000000");
        partnerCodes.putAll(Map.of(supplier, "NCC1", customer1, "KH1", customer2, "KH2"));

        ok(Who.CHIEF, postJson("/api/fiscal-years", "{\"year\":2027}"));
        bank = create(
                Who.ACCOUNTANT,
                "/api/cash-accounts",
                body(
                        "code",
                        "NH01",
                        "name",
                        "Tài khoản ngân hàng",
                        "kind",
                        "BANK",
                        "ledgerAccountCode",
                        "112",
                        "orgUnitId",
                        org,
                        "bankName",
                        "Ngân hàng A",
                        "bankAccountNo",
                        "001100"));
        supplierBankAccount = create(
                Who.ACCOUNTANT,
                "/api/suppliers/" + supplier + "/bank-accounts",
                body("bankName", "Ngân hàng B", "accountNo", "990011", "accountHolder", "NHA CUNG CAP 1"));

        flow(roles, "PURCHASE_ORDER", "Dưới 100 triệu", null, "100000000", Who.PURCHASING_MANAGER);
        flow(roles, "PURCHASE_ORDER", "Từ 100 triệu", "100000000", null, Who.PURCHASING_MANAGER, Who.DIRECTOR);
        flow(roles, "SUPPLIER_INVOICE", "Hóa đơn mua", null, null, Who.CHIEF);
        flow(roles, "STOCK_RECEIPT", "Phiếu nhập", null, null, Who.KEEPER);
        flow(roles, "STOCK_ISSUE", "Phiếu xuất", null, null, Who.KEEPER);
        flow(roles, "STOCK_TRANSFER", "Phiếu chuyển", null, null, Who.KEEPER);
        flow(roles, "SALES_INVOICE", "Hóa đơn bán", null, null, Who.CHIEF);
        flow(roles, "SALES_RETURN", "Hàng trả lại", null, null, Who.SALES_MANAGER);

        MvcResult policy = call(Who.CHIEF, get("/api/costing-policy"));
        assertThat(tree(policy).get("method").asString()).as("mặc định").isEqualTo("MOVING_AVERAGE");
        ok(
                Who.CHIEF,
                put("/api/costing-policy")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(text(body("method", costingMethod)))
                        .header("If-Match", etag(policy)));
    }

    private UUID customer(String code, int termDays, String creditLimit) throws Exception {
        UUID id = create(
                Who.SELLER,
                "/api/customers",
                body("code", code, "name", "Khách hàng " + code, "paymentTermDays", termDays));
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

    private void approvePartner(Who approver, String base, UUID id) throws Exception {
        ok(approver, approval(approver, base, id));
    }

    private void flow(Map<String, UUID> roles, String docType, String name, String min, String max, Who... levels)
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

    // ---- nghiệp vụ ----

    private static Map<String, Object> fromSource(String type, UUID source, String day, Object... lines) {
        return body("sourceDocType", type, "sourceDocId", source, "docDate", day, "lines", List.of(lines));
    }

    private Map<String, Object> supplierInvoice(String day, String number, Object... lines) {
        return body(
                "kind",
                "GOODS",
                "orgUnitId",
                org,
                "docDate",
                day,
                "supplierId",
                supplier,
                "invoiceNo",
                number,
                "invoiceDate",
                day,
                "description",
                "Hóa đơn mua " + number,
                "lines",
                List.of(lines));
    }

    private Map<String, Object> salesOrder(UUID customer, UUID warehouse, String quantity, String day) {
        return body(
                "orgUnitId",
                org,
                "docDate",
                day,
                "customerId",
                customer,
                "warehouseId",
                warehouse,
                "description",
                "Bán máy bơm",
                "lines",
                List.of(body("itemId", pump, "uomId", piece, "quantity", quantity, "unitPrice", "1500000")));
    }

    private Map<String, Object> transfer(String quantity) {
        return body(
                "moveType",
                "TRANSFER",
                "docDate",
                "2027-02-06",
                "warehouseId",
                mainWarehouse,
                "toWarehouseId",
                agentWarehouse,
                "lines",
                List.of(body("itemId", pump, "uomId", piece, "quantity", quantity)));
    }

    private static Map<String, Object> settle(String docType, UUID document, String amount) {
        return body("settleDocType", docType, "settleDocId", document, "amount", amount);
    }

    /** Nhân viên bán hàng lập phiếu xuất từ đơn, thủ kho duyệt, bộ hạch toán ghi giá vốn. */
    private UUID deliver(UUID order, UUID orderLine, String quantity, String day) throws Exception {
        UUID move = submitted(
                Who.SELLER,
                MOVES,
                MOVES + "/from-source",
                fromSource("SALES_ORDER", order, day, body("sourceLineId", orderLine, "quantity", quantity)));
        approve(Who.KEEPER, MOVES, move, "POSTED");
        drain();
        return move;
    }

    private UUID salesInvoice(UUID customer, UUID delivery, String quantity, String day) throws Exception {
        UUID deliveryLine =
                movedLine(items(Who.ACCOUNTANT, "/api/delivery-lines?customerId=" + customer), delivery, pump);
        UUID invoice = submitted(
                Who.ACCOUNTANT,
                SALES_INVOICES,
                body(
                        "orgUnitId",
                        org,
                        "docDate",
                        day,
                        "customerId",
                        customer,
                        "description",
                        "Bán máy bơm",
                        "lines",
                        List.of(body("deliveryLineId", deliveryLine, "quantity", quantity))));
        JsonNode approved = approve(Who.CHIEF, SALES_INVOICES, invoice, "APPROVED");
        assertThat(approved.get("einvoiceStatus").asString()).isEqualTo("PENDING_ISSUE");
        return invoice;
    }

    /** Worker gửi việc, gateway trả số hóa đơn, worker áp kết quả rồi hạch toán. */
    private void issue(String docType, UUID document, String number, String day) throws Exception {
        dispatchJob.run();
        Map<String, Object> job = inTenant(() -> jdbc.sql(
                        "select id, status from plt.integration_job where source_doc_type = :t and source_doc_id = :d")
                .param("t", docType)
                .param("d", document)
                .query()
                .singleRow());
        assertThat(job.get("status")).isEqualTo("SENT");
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
        MvcResult accepted = mvc.perform(postJson("/api/integration/jobs/" + job.get("id") + "/result", text(result))
                        .with(authentication(new MepAuthenticationToken(
                                new ServiceClient("mep-integration", Set.of("integration.callback:write"))))))
                .andReturn();
        assertThat(accepted.getResponse().getStatus()).isEqualTo(204);
        resultJob.run();
        drain();
        String base = "SALES_INVOICE".equals(docType) ? SALES_INVOICES : SALES_RETURNS;
        JsonNode issued = assertStatus(Who.ACCOUNTANT, base, document, "POSTED");
        assertThat(issued.get("einvoiceStatus").asString()).isEqualTo("ISSUED");
        assertThat(issued.get("einvoiceNo").asString()).isEqualTo(number);
    }

    private UUID pay(String day, UUID invoice, String amount) throws Exception {
        UUID payment = submitted(
                Who.ACCOUNTANT,
                "/api/payments",
                body(
                        "orgUnitId",
                        org,
                        "docDate",
                        day,
                        "cashAccountId",
                        bank,
                        "supplierId",
                        supplier,
                        "payeeName",
                        "Nhà cung cấp 1",
                        "supplierBankAccountId",
                        supplierBankAccount,
                        "amount",
                        amount,
                        "description",
                        "Trả tiền hàng",
                        "lines",
                        List.of(settle("SUPPLIER_INVOICE", invoice, amount))));
        approve(Who.CHIEF, "/api/payments", payment, "APPROVED");
        drain();
        return payment;
    }

    private void enterCount(UUID count) throws Exception {
        update(
                Who.KEEPER,
                STOCK_COUNTS,
                count,
                body(
                        "docDate",
                        "2027-02-28",
                        "lines",
                        List.of(
                                body("itemId", steel, "lotNo", "L1", "countedQuantity", "845"),
                                body("itemId", pump, "countedQuantity", "15"))));
    }

    // ---- khẳng định ----

    /** Bút toán của chứng từ, cộng theo tài khoản (và đối tượng), Nợ dương Có âm. */
    private void assertEntry(String docType, UUID document, String... lines) {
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

    private Map<String, String> ledgerBalances() {
        Map<String, String> balances = new TreeMap<>();
        inTenant(() -> jdbc.sql(
                                "select account_code, partner_id, sum(debit - credit) from acc.journal_line group by 1, 2")
                        .query((rs, i) -> Map.entry(
                                account(rs.getString(1), rs.getObject(2, UUID.class)), plain(rs.getBigDecimal(3))))
                        .list())
                .forEach(row -> balances.put(row.getKey(), row.getValue()));
        return balances;
    }

    private String account(String code, UUID partner) {
        return partner == null ? code : code + ":" + partnerCodes.get(partner);
    }

    private long entryCount() {
        return count("select count(*) from acc.journal_entry");
    }

    private long count(String sql) {
        return inTenant(() -> jdbc.sql(sql).query(Long.class).single());
    }

    private void assertStock(
            UUID item, UUID warehouse, String quantity, String reserved, String available, String value)
            throws Exception {
        JsonNode rows = items(Who.ACCOUNTANT, "/api/stock-balances?itemId=" + item + "&warehouseId=" + warehouse);
        assertThat(rows.size()).isEqualTo(1);
        assertAmount(rows.get(0), "quantity", quantity);
        assertAmount(rows.get(0), "reservedQuantity", reserved);
        assertAmount(rows.get(0), "availableQuantity", available);
        assertAmount(rows.get(0), "value", value);
    }

    /** Màn đối chiếu: 152, 156, 157 và tổng bằng số tính tay ở cả hai bên, tài khoản khác bằng 0, không sự kiện nào chờ. */
    private void assertReconciled(String date, String steelValue, String goods, String consigned, String total)
            throws Exception {
        JsonNode result = tree(call(Who.ACCOUNTANT, get("/api/inventory-reconciliation?date=" + date)));
        assertThat(result.get("matched").asBoolean()).isTrue();
        assertThat(result.get("waitingEvents").asLong()).isZero();
        assertThat(result.get("errorEvents").asLong()).isZero();
        Map<String, String> want = Map.of("152", steelValue, "156", goods, "157", consigned);
        Set<String> seen = new HashSet<>();
        BigDecimal stockTotal = BigDecimal.ZERO;
        BigDecimal ledgerTotal = BigDecimal.ZERO;
        for (JsonNode account : result.get("accounts")) {
            String code = account.get("accountCode").asString();
            seen.add(code);
            assertAmount(account, "stockValue", want.getOrDefault(code, "0"));
            assertAmount(account, "ledgerBalance", want.getOrDefault(code, "0"));
            assertAmount(account, "difference", "0");
            stockTotal = stockTotal.add(new BigDecimal(account.get("stockValue").asString()));
            ledgerTotal =
                    ledgerTotal.add(new BigDecimal(account.get("ledgerBalance").asString()));
        }
        assertThat(seen).contains("152", "153", "155", "156", "157");
        assertThat(stockTotal).isEqualByComparingTo(total);
        assertThat(ledgerTotal).isEqualByComparingTo(total);
    }

    /** Phát sinh, còn mở và hạn của khoản công nợ do chứng từ sinh ra. */
    private String openItem(UUID partner, UUID document) throws Exception {
        for (JsonNode item : items(Who.ACCOUNTANT, "/api/open-items?size=100&partnerId=" + partner)) {
            if (item.get("sourceDocId").asString().equals(document.toString())) {
                return plain(new BigDecimal(item.get("amount").asString())) + " "
                        + plain(new BigDecimal(item.get("openAmount").asString())) + " "
                        + item.get("dueDate").asString();
            }
        }
        throw new AssertionError("Không có khoản mở của chứng từ " + document);
    }

    private void assertOrderLine(Who who, String base, UUID order, UUID item, String field, String expected)
            throws Exception {
        for (JsonNode line : read(who, base, order).get("lines")) {
            if (line.get("itemId").asString().equals(item.toString())) {
                assertAmount(line, field, expected);
                return;
            }
        }
        throw new AssertionError("Đơn không có dòng của mặt hàng " + item);
    }

    private static void assertAmount(JsonNode node, String field, String expected) {
        assertThat(new BigDecimal(node.get(field).asString())).as(field).isEqualByComparingTo(expected);
    }

    private static boolean isNull(JsonNode node, String field) {
        return node.get(field) == null || node.get(field).isNull();
    }

    private JsonNode assertStatus(Who who, String base, UUID id, String status) throws Exception {
        JsonNode view = read(who, base, id);
        assertThat(view.get("status").asString()).as(base).isEqualTo(status);
        return view;
    }

    private void assertRefused(MvcResult result, String code) throws Exception {
        assertThat(tree(result).get("code").asString()).as(content(result)).isEqualTo(code);
    }

    /** Lập, trình hoặc duyệt phải bị từ chối bằng {@code code}; bản nháp bị xóa để không ảnh hưởng nghiệp vụ sau. */
    private void refused(Who maker, Who approver, String base, String path, Map<String, Object> request, String code)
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
    private void refusedApproval(Who maker, Who approver, String base, UUID id, String code) throws Exception {
        assertRefused(call(approver, approval(approver, base, id)), code);
        ok(
                approver,
                postJson(base + "/" + id + "/return", text(body("comment", "Không đủ số lượng")))
                        .header("If-Match", etag(approver, base, id)));
        discard(maker, base, id);
    }

    private void discard(Who maker, String base, UUID id) throws Exception {
        MvcResult deleted = call(maker, delete(base + "/" + id).header("If-Match", etag(maker, base, id)));
        assertThat(deleted.getResponse().getStatus()).as(content(deleted)).isEqualTo(204);
    }

    // ---- change feed ----

    private String updatesVersion(Who who) throws Exception {
        return tree(call(who, get("/api/updates"))).get("version").asString();
    }

    /** Các id đã đổi của một chủ đề, {@code null} là mọi chủ đề. */
    private List<UUID> changedIds(Who who, String since, String topic) throws Exception {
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

    // ---- REST ----

    private UUID create(Who who, String path, Map<String, Object> request) throws Exception {
        return id(ok(who, postJson(path, text(request))));
    }

    private UUID submitted(Who maker, String base, Map<String, Object> request) throws Exception {
        return submitted(maker, base, base, request);
    }

    private UUID submitted(Who maker, String base, String path, Map<String, Object> request) throws Exception {
        UUID id = create(maker, path, request);
        submit(maker, base, id);
        return id;
    }

    /** Trình chứng từ; mọi loại chứng từ chờ duyệt phải hiện ở lần hỏi {@code GET /api/updates} kế tiếp (ADR 0007). */
    private void submit(Who maker, String base, UUID id) throws Exception {
        String since = updatesVersion(maker);
        ok(maker, postJson(base + "/" + id + "/submit", "{}"));
        assertThat(changedIds(maker, since, null))
                .as("%s chờ duyệt có trong /api/updates", base)
                .contains(id);
    }

    private JsonNode approve(Who approver, String base, UUID id, String status) throws Exception {
        JsonNode view = ok(approver, approval(approver, base, id));
        assertThat(view.get("status").asString())
                .as("%s sau khi %s duyệt", base, approver)
                .isEqualTo(status);
        return view;
    }

    private MockHttpServletRequestBuilder approval(Who reader, String base, UUID id) throws Exception {
        return postJson(base + "/" + id + "/approve", "{}").header("If-Match", etag(reader, base, id));
    }

    private JsonNode update(Who who, String base, UUID id, Map<String, Object> request) throws Exception {
        return ok(
                who,
                put(base + "/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(text(request))
                        .header("If-Match", etag(who, base, id)));
    }

    private JsonNode read(Who who, String base, UUID id) throws Exception {
        return ok(who, get(base + "/" + id));
    }

    private JsonNode items(Who who, String uri) throws Exception {
        return ok(who, get(uri)).get("items");
    }

    private String etag(Who who, String base, UUID id) throws Exception {
        return etag(call(who, get(base + "/" + id)));
    }

    private static String etag(MvcResult result) throws Exception {
        return Objects.requireNonNull(result.getResponse().getHeader("ETag"), () -> "Thiếu ETag");
    }

    private JsonNode ok(Who who, MockHttpServletRequestBuilder request) throws Exception {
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

    private MvcResult call(Who who, MockHttpServletRequestBuilder request) throws Exception {
        return callAs(who, request);
    }

    private MvcResult callAs(Who who, MockHttpServletRequestBuilder request, String... extraPermissions)
            throws Exception {
        Set<String> granted = new HashSet<>(permissionsOf(who));
        granted.addAll(List.of(extraPermissions));
        return mvc.perform(request.with(
                        authentication(TestPrincipals.user(tenant, Objects.requireNonNull(users.get(who)), granted))))
                .andReturn();
    }

    /** Quyền đọc từ bảng {@code plt} theo vai trò đã giao, không cấp tay. */
    private Set<String> permissionsOf(Who who) {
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

    private static boolean failed(MvcResult result) {
        return result.getResponse().getStatus() >= 300;
    }

    private static String content(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private JsonNode tree(MvcResult result) throws Exception {
        return json.readTree(content(result));
    }

    private String text(Map<String, Object> request) {
        return json.writeValueAsString(request);
    }

    private static Map<String, Object> body(Object... pairs) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            values.put((String) pairs[i], pairs[i + 1]);
        }
        return values;
    }

    private static UUID id(JsonNode view) {
        return UUID.fromString(view.get("id").asString());
    }

    private static UUID lineOf(JsonNode document, UUID item) {
        for (JsonNode line : document.get("lines")) {
            if (line.get("itemId").asString().equals(item.toString())) {
                return id(line);
            }
        }
        throw new AssertionError("Chứng từ không có dòng của mặt hàng " + item);
    }

    private UUID receivedLine(UUID move, UUID item) throws Exception {
        return movedLine(items(Who.ACCOUNTANT, "/api/receipt-lines?supplierId=" + supplier), move, item);
    }

    private static UUID movedLine(JsonNode lines, UUID move, UUID item) {
        for (JsonNode line : lines) {
            if (line.get("stockMoveId").asString().equals(move.toString())
                    && line.get("itemId").asString().equals(item.toString())) {
                return id(line);
            }
        }
        throw new AssertionError("Không có dòng của phiếu kho " + move);
    }

    // ---- hạ tầng ----

    /** Đặt đồng hồ về 10 giờ sáng (giờ Việt Nam) của ngày nghiệp vụ. */
    private void on(String day) {
        clock.setInstant(LocalDate.parse(day).atTime(3, 0).toInstant(ZoneOffset.UTC));
    }

    private void drain() {
        while (processor.processBatch() > 0) {
            // xử lý hết sự kiện đang chờ
        }
    }

    private static String plain(BigDecimal value) {
        return value.signum() == 0 ? "0" : value.stripTrailingZeros().toPlainString();
    }

    private <T> T inTenant(Supplier<T> action) {
        return Objects.requireNonNull(TenantFixtures.asTenant(tenant, () -> tx.execute(status -> action.get())));
    }

    private static <T> T asOperator(Supplier<T> action) {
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
