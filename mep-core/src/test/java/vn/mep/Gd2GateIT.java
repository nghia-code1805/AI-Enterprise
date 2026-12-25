package vn.mep;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.StubIntegrationGateway;

/**
 * Cổng GĐ 2 (MVP): vòng mua và vòng bán quý 1/2027 của {@code docs/phases/gd2/data/README.md}, 26 nghiệp vụ, chạy một lần theo bình quân
 * di động và một lần theo FIFO. Mọi chứng từ lập, trình, duyệt qua REST bởi người dùng mang đúng quyền của <b>vai trò mẫu</b> đọc từ bảng
 * {@code plt} (thêm một vai trò "Trưởng phòng mua" do quản trị doanh nghiệp tạo); hóa đơn điện tử qua gateway giả, bút toán do bộ hạch
 * toán ghi. Số mong đợi tính tay ở tài liệu, không lấy từ chương trình.
 */
@MepWorkerIntegrationTest
class Gd2GateIT extends GateScenario {

    private static final String STOCK_COUNTS = "/api/stock-counts";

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
        registerCompany("gd2", "Công ty mẫu GĐ 2");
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

        if (expected == MOVING_AVERAGE) {
            // Mục 1 của docs/phases/gd5/data/README.md.
            String total = "118500000 80400000 38100000 32.15";
            assertSales(
                    "2027-01-01",
                    "2027-03-31",
                    "MONTH",
                    total,
                    "2027-01 45000000 30000000 15000000 33.33",
                    "2027-02 73500000 50400000 23100000 31.43");
            assertSales(
                    "2027-01-01",
                    "2027-03-31",
                    "CUSTOMER",
                    total,
                    "KH1 112500000 76285714 36214286 32.19",
                    "KH2 6000000 4114286 1885714 31.43");
            assertSales("2027-01-01", "2027-03-31", "ITEM", total, "HH01 " + total + " 79");
        } else {
            assertSales(
                    "2027-01-01",
                    "2027-03-31",
                    "ITEM",
                    "118500000 80100000 38400000 32.41",
                    "HH01 118500000 80100000 38400000 32.41 79");
        }
        assertSalesReconciled(
                "2027-01-01", "2027-03-31", "118500000", expected.cogs() + " 0 0 " + expected.cogs(), "0 0");
        assertOperationsReports(expected);

        assertThat(count("select count(*) from acc.posting_event where status <> 'POSTED'"))
                .as("không sự kiện nào nằm ở hàng đợi lỗi")
                .isZero();
        integrityJob.run();
        assertThat(count("select count(*) from plt.document_integrity_issue"))
                .as("mã băm của mọi chứng từ đã ghi sổ còn khớp")
                .isZero();
    }

    /** Mục 3 và 5 của docs/phases/gd5/data/README.md. */
    private void assertOperationsReports(Expected expected) throws Exception {
        for (String month : List.of("2027-01", "2027-02", "2027-03")) {
            assertTurnoverMatchesValuation("2027-01", month);
        }
        JsonNode turnover = report("inventory-turnover?fromMonth=2027-01-01&toMonth=2027-03-01&groupBy=ITEM");
        if (expected == MOVING_AVERAGE) {
            assertThat(reportRows(
                            turnover,
                            "openingValue",
                            "closingValue",
                            "averageValue",
                            "issuedValue",
                            "turnover",
                            "daysOnHand"))
                    .containsExactly(
                            "HH01 0 21600000 28800000 80400000 2.79 32.2",
                            "NVL01 0 16900000 13200000 2000000 0.15 594");
        } else {
            assertThat(reportRows(turnover, "issuedValue")).containsExactly("HH01 " + expected.cogs(), "NVL01 2000000");
        }

        String[] flow = {"opening", "receipts", "payments", "internalIn", "internalOut", "closing"};
        assertThat(figures(
                        report("cash-flow?from=2027-01-01&to=2027-03-31&groupBy=MONTH")
                                .get("total"),
                        flow))
                .isEqualTo("0 540000000 133100000 0 0 406900000");
        JsonNode forecast = report("cash-forecast");
        assertThat(figures(forecast.get("lines").get(0), "receivable", "payable"))
                .isEqualTo("90350000 0");
        assertThat(figures(forecast, "totalReceivable", "totalPayable", "customerAdvances", "supplierAdvances"))
                .isEqualTo("90350000 0 0 0");

        JsonNode overview = report("overview");
        assertThat(figures(overview.get("sales"), "netRevenueThisMonth", "uninvoicedDeliveries"))
                .isEqualTo("0 0");
        assertThat(figures(overview.get("inventory"), "stockValue", "slowMovingItems"))
                .isEqualTo(plain(new BigDecimal(expected.total())) + " 0");
        assertThat(figures(overview.get("cash"), "cashBalance", "overdueReceivable", "overduePayable"))
                .isEqualTo("406900000 90350000 0");
    }

    // ---- dựng doanh nghiệp ----

    /** Vai trò, người dùng, dữ liệu chủ, luồng duyệt và phương pháp giá theo mục 1 của bộ số liệu. */
    private void setUpCompany(String costingMethod) throws Exception {
        Map<String, UUID> roles = createPeople();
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

    // ---- nghiệp vụ ----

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

    private UUID receivedLine(UUID move, UUID item) throws Exception {
        return movedLine(items(Who.ACCOUNTANT, "/api/receipt-lines?supplierId=" + supplier), move, item);
    }

    // ---- hạ tầng ----
}
