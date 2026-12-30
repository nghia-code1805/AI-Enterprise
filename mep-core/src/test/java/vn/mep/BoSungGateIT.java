package vn.mep;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import vn.mep.testsupport.MepWorkerIntegrationTest;

/**
 * Cổng của đợt bổ sung: mục "Cổng" của {@code docs/phases/bo-sung/data/README.md}, gồm một năm của doanh nghiệp thương mại (chi phí mua hàng,
 * trả hàng, đảo phiếu thu, hủy và thay thế hóa đơn, trả tiền khách, thanh lý máy, thuế, chuyển lợi nhuận) và một tháng lương bị ngân hàng trả lại.
 * Đỏ thì đối chiếu với số tính tay, không sửa số cho khớp chương trình.
 */
@MepWorkerIntegrationTest
class BoSungGateIT extends PayrollGateScenario {

    private static final String RECEIPTS = "/api/receipts";
    private static final String CREDIT_NOTES = "/api/supplier-credit-notes";
    private static final String DISPOSALS = "/api/asset-disposals";
    private static final String VAT_RUNS = "/api/vat-deduction-runs";
    private static final String CLOSING_RUNS = "/api/closing-runs";
    private static final String TAX_RUNS = "/api/income-tax-runs";
    private static final String TRANSFERS = "/api/profit-transfers";
    private static final String YEAR = "from=2026-01-01&to=2026-12-31";

    private record Supplier(UUID id, String code, UUID bankAccount) {}

    private UUID piece;
    private UUID goods;
    private UUID warehouse;

    // ---- A. Thương mại, năm 2026

    @Test
    void aTradingYearWithReturnsReplacementsDisposalAndTaxesClosesToTheHandComputedFigures() throws Exception {
        registerCompany("bosung", "Công ty mẫu đợt bổ sung");
        // Trước năm mới hơn 7 ngày: tài khoản nhận vừa khai thì phiếu chi cần thêm một cấp duyệt.
        on("2025-12-15");
        createPeople();
        org = unit("DV1", "LEGAL_ENTITY", null);
        piece = create(Who.ADMIN, "/api/uoms", body("code", "CAI", "name", "Cái", "decimals", 0));
        goods = create(
                Who.ADMIN,
                "/api/items",
                body("code", "A", "name", "Mặt hàng A", "itemType", "MERCHANDISE", "baseUomId", piece));
        warehouse = create(
                Who.ADMIN,
                "/api/warehouses",
                body("code", "KHO", "name", "Kho", "warehouseType", "STANDARD", "orgUnitId", org));
        ok(Who.CHIEF, postJson("/api/fiscal-years", "{\"year\":2026}"));
        bank = cashAccount("NH", "BANK", "112");
        Supplier seller = supplier("NCC1");
        Supplier carrier = supplier("NCC2");
        Supplier maker = supplier("NCC3");
        UUID customer1 = customer("KH1", 30, "500000000");
        UUID customer2 = customer("KH2", "0109876542", 30, "500000000");
        partnerCodes.putAll(Map.of(customer1, "KH1", customer2, "KH2"));
        UUID customerAccount = create(
                Who.ACCOUNTANT,
                "/api/customers/" + customer1 + "/bank-accounts",
                body("bankName", "Ngân hàng C", "accountNo", "550011", "accountHolder", "KHACH HANG 1"));

        // 1. Góp vốn.
        on("2026-01-01");
        voucher("2026-01-01", "Góp vốn", org, line("112", "2000000000", null), line("41111", "-2000000000", null));

        // 2. Nhận 100 cái, lên hóa đơn, trả đủ.
        on("2026-01-05");
        UUID order = submitted(
                Who.BUYER,
                PURCHASE_ORDERS,
                body(
                        "orgUnitId",
                        org,
                        "docDate",
                        "2026-01-05",
                        "supplierId",
                        seller.id(),
                        "warehouseId",
                        warehouse,
                        "description",
                        "Mua mặt hàng A",
                        "lines",
                        List.of(goodsLine("100", "1000000"))));
        JsonNode ordered = approve(Who.PURCHASING_MANAGER, PURCHASE_ORDERS, order, "APPROVED");
        UUID received = submitted(
                Who.BUYER_2,
                MOVES,
                MOVES + "/from-source",
                fromSource(
                        "PURCHASE_ORDER",
                        order,
                        "2026-01-05",
                        body("sourceLineId", lineOf(ordered, goods), "quantity", "100")));
        approve(Who.KEEPER, MOVES, received, "POSTED");
        drain();
        UUID receiptLine =
                movedLine(items(Who.ACCOUNTANT, "/api/receipt-lines?supplierId=" + seller.id()), received, goods);
        UUID goodsInvoice = supplierInvoice(
                seller,
                "2026-01-05",
                "GOODS",
                "lines",
                body("receiptLineId", receiptLine, "quantity", "100", "unitPrice", "1000000"));
        on("2026-01-07");
        pay(seller, "2026-01-07", goodsInvoice, "110000000");

        // 3. Chi phí vận chuyển vào giá hàng.
        on("2026-01-08");
        UUID freight = supplierInvoice(
                carrier,
                "2026-01-08",
                "SERVICE",
                "serviceLines",
                body(
                        "description",
                        "Vận chuyển",
                        "purpose",
                        "LANDED_COST",
                        "amount",
                        "2000000",
                        "vatCategory",
                        "STANDARD",
                        "basis",
                        "VALUE",
                        "allocations",
                        List.of(body("receiptLineId", receiptLine))));
        assertEntry("SUPPLIER_INVOICE", freight, "156 2000000", "1331 200000", "331:NCC2 -2200000");
        assertStock(goods, warehouse, "100", "0", "100", "102000000");

        // 4. Trả lại 20 cái, giảm công nợ.
        on("2026-01-10");
        Map<String, Object> giveBack =
                fromSource("PURCHASE_ORDER", order, "2026-01-10", body("sourceLineId", receiptLine, "quantity", "20"));
        giveBack.put("moveType", "PURCHASE_RETURN");
        UUID returned = submitted(Who.KEEPER, MOVES, MOVES + "/from-source", giveBack);
        approve(Who.KEEPER_2, MOVES, returned, "POSTED");
        drain();
        assertEntry("STOCK_ISSUE", returned, "3388:NCC1 20000000", "632 400000", "156 -20400000");
        assertStock(goods, warehouse, "80", "0", "80", "81600000");
        UUID creditNote = submitted(
                Who.ACCOUNTANT,
                CREDIT_NOTES,
                body(
                        "supplierInvoiceId",
                        goodsInvoice,
                        "kind",
                        "RETURN",
                        "docDate",
                        "2026-01-10",
                        "invoiceNo",
                        "0000900",
                        "invoiceDate",
                        "2026-01-10",
                        "description",
                        "Trả lại 20 cái",
                        "lines",
                        List.of(body(
                                "supplierInvoiceLineId",
                                id(read(Who.ACCOUNTANT, SUPPLIER_INVOICES, goodsInvoice)
                                        .get("lines")
                                        .get(0)),
                                "quantity",
                                "20"))));
        approve(Who.CHIEF, CREDIT_NOTES, creditNote, "APPROVED");
        drain();
        assertEntry("SUPPLIER_CREDIT_NOTE", creditNote, "331:NCC1 22000000", "3388:NCC1 -20000000", "1331 -2000000");

        // 5. Mua máy.
        UUID machineInvoice = supplierInvoice(
                maker,
                "2026-01-10",
                "ASSET",
                "assetLines",
                body(
                        "assetName",
                        "Máy đóng gói",
                        "assetOrgUnitId",
                        org,
                        "assetAccount",
                        "211",
                        "accumulatedAccount",
                        "2141",
                        "expenseAccount",
                        "6424",
                        "usefulLifeMonths",
                        60,
                        "inServiceDate",
                        "2026-01-10",
                        "amount",
                        "60000000",
                        "vatCategory",
                        "STANDARD"));
        assertEntry("SUPPLIER_INVOICE", machineInvoice, "211 60000000", "1332 6000000", "331:NCC3 -66000000");
        UUID machine = id(items(Who.ACCOUNTANT, "/api/fixed-assets").get(0));

        on("2026-01-15");
        pay(carrier, "2026-01-15", freight, "2200000");
        UUID refunded = receive(
                "2026-01-15",
                "22000000",
                "kind",
                "SUPPLIER_REFUND",
                "supplierId",
                seller.id(),
                "lines",
                List.of(settle("SUPPLIER_CREDIT_NOTE", creditNote, "22000000")));
        assertEntry("RECEIPT", refunded, "112 22000000", "331:NCC1 -22000000");

        // 6. H1: thu, đảo phiếu thu, thu lại.
        on("2026-01-20");
        UUID delivered1 = deliver(customer1, "30", "2026-01-20");
        UUID invoice1 = salesInvoice(customer1, delivered1, "30", "2026-01-20");
        issue("SALES_INVOICE", invoice1, "00000001", "2026-01-20");
        assertThat(openItem(customer1, invoice1)).startsWith("66000000 66000000 ");
        on("2026-01-22");
        UUID wrong = collect(customer1, invoice1, "2026-01-22", "66000000");
        assertThat(ledgerBalances()).containsEntry("112", "1975800000");
        on("2026-01-23");
        UUID undone = id(ok(
                Who.CASHIER,
                postJson(
                        RECEIPTS + "/" + wrong + "/reverse",
                        text(body("docDate", "2026-01-23", "reason", "Thu nhầm khách hàng")))));
        submit(Who.CASHIER, RECEIPTS, undone);
        approve(Who.CHIEF, RECEIPTS, undone, "APPROVED");
        drain();
        assertThat(openItem(customer1, invoice1)).startsWith("66000000 66000000 ");
        assertThat(ledgerBalances()).containsEntry("112", "1909800000");
        on("2026-01-24");
        collect(customer1, invoice1, "2026-01-24", "66000000");
        assertThat(openItem(customer1, invoice1)).startsWith("66000000 0 ");
        assertThat(ledgerBalances()).containsEntry("112", "1975800000");

        // 7. H2 bị từ chối vì sai mã số thuế: sửa mã, hủy, lập lại.
        on("2026-01-25");
        UUID delivered2 = deliver(customer2, "10", "2026-01-25");
        UUID refusedInvoice = salesInvoice(customer2, delivered2, "10", "2026-01-25");
        reject(refusedInvoice, "Mã số thuế người mua sai");
        on("2026-01-26");
        String changes = "/api/partner-identity-changes";
        UUID change = create(
                Who.SELLER,
                "/api/customers/" + customer2 + "/identity-changes",
                body("name", "Khách hàng KH2", "taxCode", "0109876543", "reason", "Sai một chữ số khi khai"));
        ok(Who.SALES_MANAGER, approval(Who.SALES_MANAGER, changes, change));
        ok(
                Who.CHIEF,
                postJson(
                                SALES_INVOICES + "/" + refusedInvoice + "/cancel",
                                text(body("reason", "Sai mã số thuế người mua")))
                        .header("If-Match", etag(Who.CHIEF, SALES_INVOICES, refusedInvoice)));
        UUID invoice2 = salesInvoice(customer2, delivered2, "10", "2026-01-26");
        issue("SALES_INVOICE", invoice2, "00000002", "2026-01-26");
        assertThat(read(Who.ACCOUNTANT, SALES_INVOICES, invoice2)
                        .get("buyer")
                        .get("taxCode")
                        .asString())
                .isEqualTo("0109876543");
        assertEntry("SALES_INVOICE", refusedInvoice);

        // 8. H3: thu tiền rồi mới thay thế vì sai đơn giá; phần thừa trả khách.
        on("2026-01-27");
        UUID delivered3 = deliver(customer1, "10", "2026-01-27");
        UUID invoice3 = salesInvoice(customer1, delivered3, "10", "2026-01-27");
        issue("SALES_INVOICE", invoice3, "00000003", "2026-01-27");
        on("2026-01-28");
        UUID collected3 = collect(customer1, invoice3, "2026-01-28", "22000000");
        on("2026-01-29");
        UUID replacement = submitted(
                Who.ACCOUNTANT,
                SALES_INVOICES,
                SALES_INVOICES + "/" + invoice3 + "/replace",
                body(
                        "docDate",
                        "2026-01-29",
                        "agreementNo",
                        "BB-01",
                        "agreementDate",
                        "2026-01-29",
                        "reason",
                        "Sai đơn giá",
                        "lines",
                        List.of(body(
                                "deliveryLineId",
                                read(Who.ACCOUNTANT, SALES_INVOICES, invoice3)
                                        .get("lines")
                                        .get(0)
                                        .get("deliveryLineId")
                                        .asString(),
                                "unitPrice",
                                "1900000",
                                "vatCategory",
                                "STANDARD"))));
        approve(Who.CHIEF, SALES_INVOICES, replacement, "APPROVED");
        issue("SALES_INVOICE", replacement, "00000004", "2026-01-29");
        on("2026-01-30");
        collect(customer2, invoice2, "2026-01-30", "22000000");
        JsonNode credits = ok(Who.ACCOUNTANT, get("/api/payments/customer-credits?customerId=" + customer1));
        assertThat(credits).hasSize(1);
        assertThat(credits.get(0).get("settleDocId").asString()).isEqualTo(collected3.toString());
        assertAmount(credits.get(0), "availableAmount", "1100000");
        UUID repaid = pay(paid(
                "CUSTOMER_REFUND",
                "2026-01-30",
                "1100000",
                "customerId",
                customer1,
                "customerBankAccountId",
                customerAccount,
                "lines",
                List.of(settle("RECEIPT", collected3, "1100000"))));
        assertEntry("PAYMENT", repaid, "131:KH1 1100000", "112 -1100000");
        on("2026-01-31");
        pay(maker, "2026-01-31", machineInvoice, "66000000");

        assertStock(goods, warehouse, "30", "0", "30", "30600000");
        assertNothingOwed();
        assertThat(ledgerBalances()).containsEntry("632", "51400000");

        // 11. Tháng 1: khấu trừ GTGT, kết chuyển, khóa kỳ.
        assertRun(VAT_RUNS, 1, "33311 9900000", "1331 -8200000", "1332 -1700000");
        closeMonth(1, true);

        // 9. Khấu hao tháng 2 tới tháng 5; thuế quý 1.
        for (int month = 2; month <= 5; month++) {
            on(lastDay(2026, month));
            assertRun("/api/depreciation-runs", month, "6424 1000000", "2141 -1000000");
            if (month == 3) {
                taxRun(1, firstYearRate(), "45600000 6840000 6840000", "82111 6840000", "3334 -6840000");
            }
            if (month == 4) {
                payTax("2026-04-28", "CORPORATE_INCOME", "2026-Q1", "6840000", "3334");
            }
            closeMonth(month, true);
        }

        // 10. Nhượng bán máy.
        on("2026-06-10");
        UUID disposal = submitted(
                Who.ACCOUNTANT,
                DISPOSALS,
                body(
                        "orgUnitId",
                        org,
                        "docDate",
                        "2026-06-10",
                        "kind",
                        "SALE",
                        "reason",
                        "Không còn dùng",
                        "minutesNo",
                        "BBTL-01",
                        "minutesDate",
                        "2026-06-10",
                        "lines",
                        List.of(body("fixedAssetId", machine))));
        approve(Who.CHIEF, DISPOSALS, disposal, "POSTED");
        assertEntry("ASSET_DISPOSAL", disposal, "6424 1000000", "2141 4000000", "811 55000000", "211 -60000000");
        on("2026-06-15");
        UUID machineSale = submitted(
                Who.ACCOUNTANT,
                SALES_INVOICES,
                body(
                        "orgUnitId",
                        org,
                        "docDate",
                        "2026-06-15",
                        "customerId",
                        customer1,
                        "kind",
                        "OTHER_INCOME",
                        "description",
                        "Bán máy cũ",
                        "incomeLines",
                        List.of(body(
                                "description",
                                "Máy đóng gói đã dùng",
                                "unit",
                                "Cái",
                                "quantity",
                                "1",
                                "unitPrice",
                                "50000000",
                                "vatCategory",
                                "STANDARD"))));
        approve(Who.CHIEF, SALES_INVOICES, machineSale, "APPROVED");
        issue("SALES_INVOICE", machineSale, "00000005", "2026-06-15");
        ok(
                Who.ACCOUNTANT,
                postJson(
                                DISPOSALS + "/" + disposal + "/invoices",
                                text(body(
                                        "docType",
                                        "SALES_INVOICE",
                                        "docNo",
                                        read(Who.ACCOUNTANT, SALES_INVOICES, machineSale)
                                                .get("docNo")
                                                .asString())))
                        .header("If-Match", etag(Who.ACCOUNTANT, DISPOSALS, disposal)));
        collect(customer1, machineSale, "2026-06-15", "55000000");

        // 11. Tháng 6 trở đi; 12. nộp thuế GTGT tháng 6.
        on("2026-06-30");
        assertRun(VAT_RUNS, 6, "33311 4300000", "1332 -4300000");
        taxRun(2, null, "37600000 5640000 -1200000", "3334 1200000", "82111 -1200000");
        closeMonth(6, true);
        for (int month = 7; month <= 11; month++) {
            on(lastDay(2026, month));
            if (month == 7) {
                JsonNode dues = ok(Who.ACCOUNTANT, get(PAYMENTS + "/tax-dues?period=2026-06"));
                assertThat(dues.get("dues").toString()).contains("VAT").contains("700000");
                payTax("2026-07-20", "VAT", "2026-06", "700000", "33311");
            }
            if (month == 9) {
                taxRun(3, null, "37600000 5640000 0");
            }
            closeMonth(month, false);
        }

        // 13. Quý 4 và cả năm.
        on("2026-12-31");
        taxRun(4, null, "37600000 5640000 0");
        taxRun(
                0,
                body(
                        "items",
                        List.of(body(
                                "kind", "INCREASE", "description", "Chi phí không được trừ", "amount", "2400000"))),
                "37600000 6000000 360000",
                "82111 360000",
                "3334 -360000");
        closeMonth(12, true);

        // 14. Chuyển lợi nhuận, khóa tháng 1/2027.
        on("2027-01-31");
        ok(Who.CHIEF, postJson("/api/fiscal-years", "{\"year\":2027}"));
        assertThat(failed(closePeriod(2027, 1))).as("còn lợi nhuận chưa chuyển").isTrue();
        UUID transfer = submitted(Who.ACCOUNTANT, TRANSFERS, body("orgUnitId", org, "year", 2027));
        approve(Who.CHIEF, TRANSFERS, transfer, "POSTED");
        assertEntry("PROFIT_TRANSFER", transfer, "4212 31600000", "4211 -31600000");
        assertThat(failed(closePeriod(2027, 1))).isFalse();

        assertYearEnd();
        assertNothingOwed();
        assertClean();
    }

    /** B01, B02, B03, thuế, tồn kho và lãi gộp của cả năm. */
    private void assertYearEnd() throws Exception {
        assertThat(ledgerBalances())
                .containsEntry("211", "0")
                .containsEntry("2141", "0")
                .containsEntry("33311", "0")
                .containsEntry("3334", "840000");
        assertThat(statement("B02", YEAR, "01", "11", "20", "31", "32", "50", "51", "60"))
                .isEqualTo("99000000 51400000 47600000 0 5000000 37600000 6000000 31600000");
        assertThat(statement("B03", YEAR, "01", "02", "05", "07", "22", "31", "70"))
                .isEqualTo("108900000 -156200000 -6840000 -700000 55000000 2000000000 2000160000");
        String[] balance = {"110", "153", "140", "270", "411", "421a", "421b", "440"};
        assertThat(statement("B01", YEAR, balance))
                .isEqualTo("2000160000 840000 30600000 2031600000 2000000000 0 31600000 2031600000");
        assertThat(statement("B01", "from=2027-01-01&to=2027-01-31", balance))
                .isEqualTo("2000160000 840000 30600000 2031600000 2000000000 31600000 0 2031600000");

        JsonNode provisional =
                ok(Who.ACCOUNTANT, get(TAX_RUNS + "/summary?year=2026")).get("provisional");
        assertThat(figures(provisional, "annualTax", "requiredTax", "paidTax", "shortfall"))
                .isEqualTo("6000000 4800000 6840000 0");

        JsonNode stock = ok(Who.ACCOUNTANT, get("/api/inventory-reconciliation?date=2026-12-31"));
        assertThat(stock.get("matched").asBoolean()).as(stock.toString()).isTrue();
        assertSales(
                "2026-01-01",
                "2026-12-31",
                "CUSTOMER",
                "99000000 51400000 47600000 48.08",
                "KH1 79000000 40800000 38200000 48.35",
                "KH2 20000000 10200000 9800000 49.00",
                "- 0 400000 -400000 -");
        assertSalesReconciled("2026-01-01", "2026-12-31", "99000000", "51400000 0 0 51400000", "0 0");
    }

    // ---- B. Lương, tháng 1/2027

    @Test
    void salaryReturnedByTheBankIsPaidAgainWithoutLosingTrack() throws Exception {
        registerCompany("bosung-luong", "Công ty mẫu trả lại lương");
        on("2027-01-02");
        createPeople();
        org = unit("DV1", "LEGAL_ENTITY", null);
        units.put("DV1", org);
        units.put("HC", unit("HC", "DEPARTMENT", org));
        units.put("KD", unit("KD", "DEPARTMENT", org));
        ok(Who.CHIEF, postJson("/api/fiscal-years", "{\"year\":2027}"));
        bank = cashAccount("NH", "BANK", "112");
        payrollRules();
        employee("NV01", "HC", "ADMIN", "2026-01-01");
        employee("NV02", "KD", "SALES", "2026-01-01");
        dependents("NV02", "8000000001");
        String indefinite = ",2027-01-01,INDEFINITE,2027-01-01,,TIME,";
        contracts(
                "NV01" + indefinite + "20000000,PROGRESSIVE,Y,Y,Y,\n",
                "NV02" + indefinite + "30000000,PROGRESSIVE,Y,Y,Y,MEAL=1500000\n");
        on("2027-01-31");
        post("HC", days("NV01", 1, "0", Map.of()));
        post("KD", days("NV02", 1, "0", Map.of()));

        UUID payroll = calculated(newPayroll());
        assertThat(slips(payroll)).containsExactlyElementsOf(SLIPS.subList(0, 2));
        submit(Who.HR, PAYROLLS, payroll);
        approve(Who.HR_MANAGER, PAYROLLS, payroll, "PENDING_APPROVAL");
        approve(Who.DIRECTOR, PAYROLLS, payroll, "APPROVED");
        drain();
        assertStatus(Who.HR, PAYROLLS, payroll, "POSTED");

        // Ngân hàng trả lại toàn bộ trong ngày: đảo phiếu chi rồi chi lại.
        UUID first = paySalary(payroll, "2027-01-31", "50585000", null);
        assertPayable("2027-01-31", "0", "0");
        UUID undone = id(ok(
                Who.ACCOUNTANT,
                postJson(
                        PAYMENTS + "/" + first + "/reverse",
                        text(body("docDate", "2027-01-31", "reason", "Ngân hàng trả lại toàn bộ")))));
        submit(Who.ACCOUNTANT, PAYMENTS, undone);
        approve(Who.CHIEF, PAYMENTS, undone, "APPROVED");
        drain();
        assertPayable("2027-01-31", "50585000", "50585000");
        UUID payout = salaryPayout(payroll);
        pay(payment("SALARY", bank, "2027-01-31", "50585000", "payableId", payout));

        // Ngân hàng trả lại riêng lương của NV02.
        on("2027-02-02");
        UUID line = null;
        for (JsonNode candidate : read(Who.HR, PAYOUTS, payout).get("lines")) {
            if (candidate.get("employeeId").asString().equals(people.get("NV02").toString())) {
                line = id(candidate);
            }
        }
        ok(
                Who.HR,
                postJson(
                                PAYOUTS + "/" + payout + "/lines/" + line + "/return",
                                text(body("returnedOn", "2027-02-02", "reason", "Tài khoản đã đóng")))
                        .header("If-Match", etag(Who.HR, PAYOUTS, payout)));
        on("2027-02-03");
        UUID back = receive(
                "2027-02-03",
                "32805000",
                "kind",
                "SALARY_RETURN",
                "salaryReturnIds",
                List.of(line),
                "lines",
                List.of());
        assertEntry("RECEIPT", back, "112 32805000", "334 -32805000");
        on("2027-02-04");
        paySalary(payroll, "2027-02-04", "32805000", "Tài khoản của người nhận bị đóng");

        assertPayable("2027-01-31", "0", "0");
        assertPayable("2027-02-02", "0", "32805000");
        assertPayable("2027-02-03", "32805000", "32805000");
        assertPayable("2027-02-04", "0", "0");
        assertThat(ledgerBalances()).containsEntry("112", "-50585000");
        assertClean();
    }

    private UUID salaryPayout(UUID payroll) throws Exception {
        return create(Who.HR, PAYOUTS, body("payrollId", payroll, "method", "BANK"));
    }

    private UUID paySalary(UUID payroll, String day, String amount, String lateReason) throws Exception {
        Map<String, Object> request = payment("SALARY", bank, day, amount, "payableId", salaryPayout(payroll));
        if (lateReason != null) {
            request.put("lateReason", lateReason);
        }
        return pay(request);
    }

    /** Số dư Có 334 trên sổ cái và số còn phải trả theo nhân sự ở cuối ngày. */
    private void assertPayable(String date, String booked, String payable) throws Exception {
        for (JsonNode account : ok(Who.ACCOUNTANT, get("/api/payroll-reconciliation?date=" + date))
                .get("accounts")) {
            if ("334".equals(account.get("accountCode").asString())) {
                assertThat(figures(account, "ledgerBalance", "payrollBalance"))
                        .as("334 cuối ngày %s", date)
                        .isEqualTo(booked + " " + payable);
                return;
            }
        }
        throw new AssertionError("Không có tài khoản 334");
    }

    // ---- Nghiệp vụ

    private Supplier supplier(String code) throws Exception {
        UUID id = create(
                Who.BUYER, "/api/suppliers", body("code", code, "name", "Nhà cung cấp " + code, "paymentTermDays", 30));
        approvePartner(Who.CHIEF, "/api/suppliers", id);
        partnerCodes.put(id, code);
        return new Supplier(
                id,
                code,
                create(
                        Who.ACCOUNTANT,
                        "/api/suppliers/" + id + "/bank-accounts",
                        body("bankName", "Ngân hàng B", "accountNo", "9900" + code, "accountHolder", code)));
    }

    private Map<String, Object> goodsLine(String quantity, String price) {
        return body("itemId", goods, "uomId", piece, "quantity", quantity, "unitPrice", price);
    }

    private static Map<String, Object> settle(String docType, UUID document, String amount) {
        return body("settleDocType", docType, "settleDocId", document, "amount", amount);
    }

    /** Hóa đơn mua một dòng, duyệt và ghi sổ. */
    private UUID supplierInvoice(Supplier from, String day, String kind, String field, Map<String, Object> line)
            throws Exception {
        UUID invoice = submitted(
                Who.ACCOUNTANT,
                SUPPLIER_INVOICES,
                body(
                        "kind",
                        kind,
                        "orgUnitId",
                        org,
                        "docDate",
                        day,
                        "supplierId",
                        from.id(),
                        "invoiceNo",
                        "0000100",
                        "invoiceDate",
                        day,
                        "description",
                        "Hóa đơn của " + from.code(),
                        field,
                        List.of(line)));
        approve(Who.CHIEF, SUPPLIER_INVOICES, invoice, "APPROVED");
        drain();
        assertStatus(Who.ACCOUNTANT, SUPPLIER_INVOICES, invoice, "POSTED");
        return invoice;
    }

    private Map<String, Object> paid(String kind, String day, String amount, Object... extra) {
        Map<String, Object> request = body(
                "orgUnitId",
                org,
                "docDate",
                day,
                "cashAccountId",
                bank,
                "kind",
                kind,
                "payeeName",
                "Người nhận",
                "amount",
                amount,
                "description",
                "Chi " + kind);
        request.putAll(body(extra));
        return request;
    }

    private void pay(Supplier to, String day, UUID invoice, String amount) throws Exception {
        UUID payment = pay(paid(
                "SUPPLIER",
                day,
                amount,
                "supplierId",
                to.id(),
                "supplierBankAccountId",
                to.bankAccount(),
                "lines",
                List.of(settle("SUPPLIER_INVOICE", invoice, amount))));
        assertEntry("PAYMENT", payment, "331:" + to.code() + " " + amount, "112 -" + amount);
    }

    private void payTax(String day, String type, String period, String amount, String account) throws Exception {
        UUID payment = pay(paid(
                "TAX",
                day,
                amount,
                "lines",
                List.of(),
                "taxLines",
                List.of(body("taxType", type, "period", period, "amount", amount))));
        assertEntry("PAYMENT", payment, account + " " + amount, "112 -" + amount);
    }

    private UUID receive(String day, String amount, Object... extra) throws Exception {
        Map<String, Object> request = body(
                "orgUnitId",
                org,
                "docDate",
                day,
                "cashAccountId",
                bank,
                "payerName",
                "Người nộp",
                "amount",
                amount,
                "description",
                "Thu tiền");
        request.putAll(body(extra));
        UUID receipt = submitted(Who.CASHIER, RECEIPTS, request);
        approve(Who.CHIEF, RECEIPTS, receipt, "APPROVED");
        drain();
        assertStatus(Who.CASHIER, RECEIPTS, receipt, "POSTED");
        return receipt;
    }

    private UUID collect(UUID customer, UUID invoice, String day, String amount) throws Exception {
        return receive(day, amount, "customerId", customer, "lines", List.of(settle("SALES_INVOICE", invoice, amount)));
    }

    /** Đơn bán giá 2.000.000 và phiếu xuất cùng ngày. */
    private UUID deliver(UUID customer, String quantity, String day) throws Exception {
        UUID order = submitted(
                Who.SELLER,
                SALES_ORDERS,
                body(
                        "orgUnitId",
                        org,
                        "docDate",
                        day,
                        "customerId",
                        customer,
                        "warehouseId",
                        warehouse,
                        "description",
                        "Bán mặt hàng A",
                        "lines",
                        List.of(goodsLine(quantity, "2000000"))));
        JsonNode ordered = approve(Who.SALES_MANAGER, SALES_ORDERS, order, "APPROVED");
        UUID move = submitted(
                Who.SELLER,
                MOVES,
                MOVES + "/from-source",
                fromSource(
                        "SALES_ORDER", order, day, body("sourceLineId", lineOf(ordered, goods), "quantity", quantity)));
        approve(Who.KEEPER, MOVES, move, "POSTED");
        drain();
        return move;
    }

    private UUID salesInvoice(UUID customer, UUID delivery, String quantity, String day) throws Exception {
        UUID deliveryLine =
                movedLine(items(Who.ACCOUNTANT, "/api/delivery-lines?customerId=" + customer), delivery, goods);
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
                        "Bán mặt hàng A",
                        "lines",
                        List.of(body("deliveryLineId", deliveryLine, "quantity", quantity))));
        approve(Who.CHIEF, SALES_INVOICES, invoice, "APPROVED");
        return invoice;
    }

    // ---- Cuối tháng

    private static String lastDay(int year, int month) {
        return YearMonth.of(year, month).atEndOfMonth().toString();
    }

    /** Chứng từ chạy tháng của năm 2026: lập, trình, duyệt rồi so bút toán. */
    private void assertRun(String path, int month, String... entry) throws Exception {
        UUID run = submitted(Who.ACCOUNTANT, path, body("orgUnitId", org, "year", 2026, "month", month));
        JsonNode posted = approve(Who.CHIEF, path, run, "POSTED");
        assertThat(LocalDate.parse(posted.get("docDate").asString())).isEqualTo(lastDay(2026, month));
        String type = inTenant(() -> jdbc.sql("select source_doc_type from acc.journal_entry where source_doc_id = :id")
                .param("id", run)
                .query(String.class)
                .single());
        assertEntry(type, run, entry);
    }

    private static Map<String, Object> firstYearRate() {
        return body("taxRate", "15", "rateReason", "Năm đầu hoạt động");
    }

    /** {@code quarter} 0 là chứng từ năm. So lợi nhuận, thuế lũy kế, số ghi rồi bút toán. */
    private void taxRun(int quarter, Map<String, Object> content, String figures, String... entry) throws Exception {
        Map<String, Object> request = body("orgUnitId", org, "year", 2026, "content", content);
        if (quarter != 0) {
            request.put("quarter", quarter);
        }
        UUID run = submitted(Who.ACCOUNTANT, TAX_RUNS, request);
        JsonNode posted = approve(Who.CHIEF, TAX_RUNS, run, "POSTED");
        assertThat(figures(posted, "ledgerProfit", "cumulativeTax", "amount")).isEqualTo(figures);
        assertEntry("INCOME_TAX_RUN", run, entry);
    }

    private void closeMonth(int month, boolean hasResult) throws Exception {
        if (hasResult) {
            UUID run = submitted(Who.ACCOUNTANT, CLOSING_RUNS, body("orgUnitId", org, "year", 2026, "month", month));
            approve(Who.CHIEF, CLOSING_RUNS, run, "POSTED");
        }
        MvcResult closed = closePeriod(2026, month);
        assertThat(failed(closed))
                .as("khóa tháng %s: %s", month, content(closed))
                .isFalse();
    }

    private MvcResult closePeriod(int year, int month) throws Exception {
        JsonNode period = ok(Who.CHIEF, get("/api/fiscal-periods?year=" + year)).get(month - 1);
        return call(
                Who.CHIEF,
                postJson("/api/fiscal-periods/" + id(period) + "/close", "{}")
                        .header("If-Match", "\"" + period.get("version").asString() + "\""));
    }

    // ---- Khẳng định

    private String statement(String form, String range, String... codes) throws Exception {
        JsonNode lines = ok(Who.CHIEF, get("/api/financial-statements/" + form + "?" + range))
                .get("lines");
        List<String> values = new ArrayList<>();
        for (String code : codes) {
            for (JsonNode line : lines) {
                if (line.get("code").asString().equals(code)) {
                    values.add(plain(amount(line, "current")));
                }
            }
        }
        assertThat(values).as("mã chỉ tiêu của %s", form).hasSameSizeAs(codes);
        return String.join(" ", values);
    }

    /** 131, 331 và 3388 của mọi đối tượng về 0. */
    private void assertNothingOwed() {
        ledgerBalances().forEach((account, balance) -> {
            if (account.contains(":")) {
                assertThat(balance).as(account).isEqualTo("0");
            }
        });
    }

    private void assertClean() {
        assertThat(count("select count(*) from acc.posting_event where status <> 'POSTED'"))
                .as("không sự kiện nào nằm ở hàng đợi lỗi")
                .isZero();
        integrityJob.run();
        assertThat(count("select count(*) from plt.document_integrity_issue"))
                .as("mã băm của mọi chứng từ đã ghi sổ còn khớp")
                .isZero();
    }
}
