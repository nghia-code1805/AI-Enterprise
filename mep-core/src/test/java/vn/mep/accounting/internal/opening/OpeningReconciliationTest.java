package vn.mep.accounting.internal.opening;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Đối chiếu số dư đầu kỳ (mục 11.2 bước 3, ADR 0045). Bộ số liệu tính tay (đơn vị đồng): Nợ 1111 50.000.000, 1121 250.000.000, 131
 * 88.000.000, 2112 600.000.000, 242 36.000.000; Có 2141 150.000.000, 331 74.000.000, 4111 700.000.000, 4211 100.000.000. Tổng Nợ =
 * tổng Có = 1.024.000.000. Công nợ 131 = 33.000.000 + 55.000.000; 331 = 74.000.000; một thẻ TSCĐ nguyên giá 600.000.000, hao mòn
 * 150.000.000; một thẻ 242 còn 36.000.000.
 */
class OpeningReconciliationTest {

    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final UUID SUPPLIER = UUID.randomUUID();
    private static final UUID UNIT = UUID.randomUUID();

    private static OpeningBalance.AccountBalance dr(String code, String amount) {
        return new OpeningBalance.AccountBalance(code, new BigDecimal(amount), BigDecimal.ZERO, null);
    }

    private static OpeningBalance.AccountBalance cr(String code, String amount) {
        return new OpeningBalance.AccountBalance(code, BigDecimal.ZERO, new BigDecimal(amount), null);
    }

    private static OpeningBalance.OpenItem item(
            String code, PartnerType type, UUID partner, String debit, String credit) {
        return new OpeningBalance.OpenItem(
                code,
                type,
                partner,
                "HD-" + debit + credit,
                LocalDate.of(2025, 12, 1),
                null,
                new BigDecimal(debit),
                new BigDecimal(credit),
                null);
    }

    private static final List<OpeningBalance.AccountBalance> ACCOUNTS = List.of(
            dr("1111", "50000000"),
            dr("1121", "250000000"),
            dr("131", "88000000"),
            dr("2112", "600000000"),
            dr("242", "36000000"),
            cr("2141", "150000000"),
            cr("331", "74000000"),
            cr("4111", "700000000"),
            cr("4211", "100000000"));

    private static final List<OpeningBalance.OpenItem> ITEMS = List.of(
            item("131", PartnerType.CUSTOMER, CUSTOMER, "33000000", "0"),
            item("131", PartnerType.CUSTOMER, CUSTOMER, "55000000", "0"),
            item("331", PartnerType.SUPPLIER, SUPPLIER, "0", "74000000"));

    private static final List<OpeningBalance.Asset> ASSETS = List.of(new OpeningBalance.Asset(
            "TS-001",
            "Máy cưa CNC",
            UNIT,
            "2112",
            "2141",
            "6274",
            new BigDecimal("600000000"),
            new BigDecimal("150000000"),
            45,
            LocalDate.of(2024, 4, 10)));

    private static final List<OpeningBalance.DeferredItem> DEFERRED = List.of(new OpeningBalance.DeferredItem(
            "CP-001", "Tiền thuê kho trả trước", UNIT, "242", "6417", new BigDecimal("36000000"), 6));

    @Test
    void matchingDetailsReconcile() {
        OpeningReconciliation.Result result =
                OpeningReconciliation.of(ACCOUNTS, ITEMS, ASSETS, DEFERRED, List.of(), BigDecimal.ZERO);

        assertThat(result.ok()).isTrue();
        assertThat(result.violations()).isEmpty();
        assertThat(result.checks())
                .extracting(OpeningReconciliation.Check::area, OpeningReconciliation.Check::accountCode)
                .containsExactly(
                        tuple(OpeningReconciliation.Area.BALANCE, null),
                        tuple(OpeningReconciliation.Area.OPEN_ITEM, "131"),
                        tuple(OpeningReconciliation.Area.OPEN_ITEM, "331"),
                        tuple(OpeningReconciliation.Area.ASSET_COST, "2112"),
                        tuple(OpeningReconciliation.Area.ASSET_ACCUMULATED, "2141"),
                        tuple(OpeningReconciliation.Area.DEFERRED_EXPENSE, "242"));
        assertThat(result.checks().get(0).ledger()).isEqualByComparingTo("1024000000");
        assertThat(result.checks().get(4).ledger()).isEqualByComparingTo("150000000");
    }

    @Test
    void everyDifferenceIsReportedPerAccount() {
        // Thiếu một hóa đơn 131, thiếu cả thẻ 242, và hao mòn thẻ ghi sai.
        List<OpeningBalance.Asset> wrongAsset = List.of(new OpeningBalance.Asset(
                "TS-001",
                "Máy cưa CNC",
                UNIT,
                "2112",
                "2141",
                "6274",
                new BigDecimal("600000000"),
                new BigDecimal("140000000"),
                46,
                LocalDate.of(2024, 4, 10)));

        OpeningReconciliation.Result result = OpeningReconciliation.of(
                ACCOUNTS, ITEMS.subList(1, 3), wrongAsset, List.of(), List.of(), BigDecimal.ZERO);

        assertThat(result.ok()).isFalse();
        assertThat(result.violations())
                .extracting(FieldViolation::field, FieldViolation::message)
                .containsExactly(
                        tuple("openItems", "Tài khoản 131: số dư 88000000, tổng hóa đơn còn mở 55000000."),
                        tuple("assets", "Tài khoản 2141: số dư Có 150000000, tổng hao mòn thẻ 140000000."),
                        tuple("deferredItems", "Tài khoản 242: số dư 36000000, tổng số còn lại của thẻ 0."));
    }

    /** Thiết kế GĐ 3 mục 10: 154 = dở dang của lệnh (7.000.000 + 2.000.000) cộng bán thành phẩm trong kho 2.400.000. */
    @Test
    void workInProgressEqualsOrdersPlusSemiFinishedStock() {
        List<OpeningBalance.WipItem> wip =
                List.of(wip("154", "5000000", "1200000", "800000"), wip("154", "1600000", "300000", "100000"));
        BigDecimal stock = new BigDecimal("2400000");

        assertThat(workInProgress(List.of(dr("154", "11400000"), cr("4111", "11400000")), wip, stock))
                .isEmpty();
        assertThat(workInProgress(List.of(dr("154", "11400000"), cr("4111", "11400000")), wip, BigDecimal.ZERO))
                .as("phiếu nhập bán thành phẩm chưa ghi sổ")
                .containsExactly(
                        tuple(
                                "wipItems",
                                "Tài khoản 154: số dư 11400000, tổng dở dang theo lệnh và bán thành phẩm đã nhập tồn đầu kỳ 9000000."));
        assertThat(workInProgress(List.of(), wip, BigDecimal.ZERO))
                .as("có dở dang mà không có số dư")
                .hasSize(1);
    }

    @Test
    void aDetailAccountCannotHoldLessThanItsOrders() {
        List<OpeningBalance.AccountBalance> accounts =
                List.of(dr("1541", "1000000"), dr("1542", "3000000"), cr("4111", "4000000"));

        assertThat(workInProgress(accounts, List.of(wip("1541", "4000000", "0", "0")), BigDecimal.ZERO))
                .containsExactly(
                        tuple(
                                "wipItems",
                                "Tài khoản 1541: số dư 1000000, tổng dở dang theo lệnh và bán thành phẩm đã nhập tồn đầu kỳ 4000000."));
    }

    @Test
    void workInProgressLinesAreCheckedForShape() {
        assertThat(OpeningRules.wipProblems(wip("154", "0", "1", "0"))).isEmpty();
        assertThat(OpeningRules.wipProblems(wip("152", "0", "0", "0")))
                .extracting(FieldViolation::field)
                .containsExactly("accountCode", "materialAmount");
        assertThat(OpeningRules.wipProblems(wip("154", "-1", "5", "0"))).hasSize(1);
        assertThat(OpeningRules.wipProblems(wip("154", "1.5", "0", "0"))).hasSize(1);
    }

    private static OpeningBalance.WipItem wip(String account, String material, String labor, String overhead) {
        return new OpeningBalance.WipItem(
                UUID.randomUUID(), account, new BigDecimal(material), new BigDecimal(labor), new BigDecimal(overhead));
    }

    private static List<Tuple> workInProgress(
            List<OpeningBalance.AccountBalance> accounts, List<OpeningBalance.WipItem> wip, BigDecimal semiFinished) {
        return OpeningReconciliation.of(accounts, List.of(), List.of(), List.of(), wip, semiFinished)
                .violations()
                .stream()
                .filter(violation -> "wipItems".equals(violation.field()))
                .map(violation -> tuple(violation.field(), violation.message()))
                .toList();
    }

    @Test
    void unbalancedAccountsAndDetailsWithoutBalanceAreReported() {
        List<OpeningBalance.AccountBalance> unbalanced = List.of(dr("1111", "50000000"), cr("4111", "40000000"));
        List<OpeningBalance.OpenItem> stray = List.of(item("131", PartnerType.CUSTOMER, CUSTOMER, "10000000", "0"));

        OpeningReconciliation.Result result =
                OpeningReconciliation.of(unbalanced, stray, List.of(), List.of(), List.of(), BigDecimal.ZERO);

        assertThat(result.violations())
                .extracting(FieldViolation::field, FieldViolation::message)
                .containsExactly(
                        tuple("accounts", "Tổng Nợ 50000000 khác tổng Có 40000000."),
                        tuple("openItems", "Tài khoản 131: số dư 0, tổng hóa đơn còn mở 10000000."));
    }
}
