package vn.mep.accounting.internal.opening;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Đối chiếu số dư đầu kỳ (mục 11.2 bước 3, ADR 0045): số dư tài khoản phải cân (Nợ = Có), và số chi tiết phải bằng số dư của từng
 * tài khoản có chi tiết: công nợ theo hóa đơn với 131/331, nguyên giá thẻ TSCĐ với 211/213, hao mòn thẻ với 2141/2143 (và mọi tài
 * khoản hao mòn thẻ dùng), số còn lại của thẻ 242 với 242, dở dang theo lệnh cộng bán thành phẩm tồn đầu kỳ với 154 (thiết kế GĐ 3 mục 10). Tài khoản tiền không đối chiếu với quỹ (accounting không đọc finance).
 */
final class OpeningReconciliation {

    /** Loại đối chiếu. */
    enum Area {
        /** Tổng Nợ với tổng Có của số dư tài khoản. */
        BALANCE,
        /** Tổng công nợ theo hóa đơn (Nợ trừ Có) với số dư 131/331. */
        OPEN_ITEM,
        /** Tổng nguyên giá thẻ với số dư Nợ 211/213. */
        ASSET_COST,
        /** Tổng hao mòn thẻ với số dư Có 214. */
        ASSET_ACCUMULATED,
        /** Tổng số còn lại của thẻ với số dư Nợ 242. */
        DEFERRED_EXPENSE,
        /** Tổng dở dang theo lệnh cộng giá trị bán thành phẩm của phiếu nhập đầu kỳ với số dư Nợ 154. */
        WORK_IN_PROGRESS
    }

    /**
     * Một phép so: {@code ledger} là số theo số dư tài khoản, {@code detail} là số cộng từ chi tiết.
     *
     * @param accountCode trống với {@link Area#BALANCE}
     */
    record Check(Area area, @Nullable String accountCode, BigDecimal ledger, BigDecimal detail) {
        boolean matches() {
            return ledger.compareTo(detail) == 0;
        }
    }

    record Result(List<Check> checks) {
        boolean ok() {
            return checks.stream().allMatch(Check::matches);
        }

        /** Mỗi phép so lệch một lỗi, trường theo loại đối chiếu. */
        List<FieldViolation> violations() {
            List<FieldViolation> violations = new ArrayList<>();
            for (Check check : checks) {
                if (!check.matches()) {
                    violations.add(new FieldViolation(field(check.area()), message(check)));
                }
            }
            return violations;
        }
    }

    private OpeningReconciliation() {}

    /** @param semiFinished giá trị bán thành phẩm của phiếu nhập tồn đầu kỳ đã ghi sổ */
    static Result of(OpeningBalance document, BigDecimal semiFinished) {
        return of(
                document.accounts(),
                document.openItems(),
                document.assets(),
                document.deferredItems(),
                document.wipItems(),
                semiFinished);
    }

    static Result of(
            List<OpeningBalance.AccountBalance> accounts,
            List<OpeningBalance.OpenItem> openItems,
            List<OpeningBalance.Asset> assets,
            List<OpeningBalance.DeferredItem> deferredItems,
            List<OpeningBalance.WipItem> wipItems,
            BigDecimal semiFinished) {
        List<Check> checks = new ArrayList<>();
        BigDecimal debit =
                accounts.stream().map(OpeningBalance.AccountBalance::debit).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal credit =
                accounts.stream().map(OpeningBalance.AccountBalance::credit).reduce(BigDecimal.ZERO, BigDecimal::add);
        checks.add(new Check(Area.BALANCE, null, debit, credit));
        compare(
                checks,
                Area.OPEN_ITEM,
                accounts,
                code -> OpeningRules.partnerOf(code) != null,
                false,
                openItems,
                OpeningBalance.OpenItem::accountCode,
                OpeningBalance.OpenItem::net);
        compare(
                checks,
                Area.ASSET_COST,
                accounts,
                OpeningRules::isAssetAccount,
                false,
                assets,
                OpeningBalance.Asset::assetAccount,
                OpeningBalance.Asset::originalCost);
        compare(
                checks,
                Area.ASSET_ACCUMULATED,
                accounts,
                OpeningRules::isCardAccumulatedAccount,
                true,
                assets,
                OpeningBalance.Asset::accumulatedAccount,
                OpeningBalance.Asset::accumulatedDepreciation);
        compare(
                checks,
                Area.DEFERRED_EXPENSE,
                accounts,
                OpeningRules::isDeferredAccount,
                false,
                deferredItems,
                OpeningBalance.DeferredItem::deferredAccount,
                OpeningBalance.DeferredItem::remainingAmount);
        compareWorkInProgress(checks, accounts, wipItems, semiFinished);
        return new Result(List.copyOf(checks));
    }

    /**
     * So trên tổng các tài khoản 154, vì bán thành phẩm trong kho không cho biết nằm ở tài khoản chi tiết nào; riêng tài khoản chi tiết
     * có dở dang vượt số dư của nó thì báo thêm, không thì phần còn lại của bút toán thành số âm.
     */
    private static void compareWorkInProgress(
            List<Check> checks,
            List<OpeningBalance.AccountBalance> accounts,
            List<OpeningBalance.WipItem> wipItems,
            BigDecimal semiFinished) {
        Map<String, BigDecimal> balances = new TreeMap<>();
        for (OpeningBalance.AccountBalance account : accounts) {
            if (OpeningRules.isWipAccount(account.accountCode())) {
                balances.merge(account.accountCode(), account.net(), BigDecimal::add);
            }
        }
        Map<String, BigDecimal> wip = new TreeMap<>();
        for (OpeningBalance.WipItem item : wipItems) {
            wip.merge(item.accountCode(), item.total(), BigDecimal::add);
        }
        BigDecimal balance = balances.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal detail = wip.values().stream().reduce(semiFinished, BigDecimal::add);
        if (balances.isEmpty() && detail.signum() == 0) {
            return;
        }
        Check total = new Check(Area.WORK_IN_PROGRESS, "154", balance, detail);
        checks.add(total);
        if (total.matches()) {
            wip.forEach((code, amount) -> {
                BigDecimal available = balances.getOrDefault(code, BigDecimal.ZERO);
                if (amount.compareTo(available) > 0) {
                    checks.add(new Check(Area.WORK_IN_PROGRESS, code, available, amount));
                }
            });
        }
    }

    /**
     * So từng tài khoản: tài khoản có số dư thuộc nhóm {@code inArea}, hoặc được chi tiết nhắc tới. {@code creditSide}: số dư tính
     * theo bên Có (hao mòn).
     */
    private static <T> void compare(
            List<Check> checks,
            Area area,
            List<OpeningBalance.AccountBalance> accounts,
            Predicate<String> inArea,
            boolean creditSide,
            List<T> details,
            Function<T, String> accountOf,
            Function<T, BigDecimal> amountOf) {
        Map<String, BigDecimal> ledger = new TreeMap<>();
        Map<String, BigDecimal> detail = new TreeMap<>();
        for (T item : details) {
            detail.merge(accountOf.apply(item), amountOf.apply(item), BigDecimal::add);
        }
        for (OpeningBalance.AccountBalance account : accounts) {
            if (inArea.test(account.accountCode()) || detail.containsKey(account.accountCode())) {
                ledger.put(account.accountCode(), creditSide ? account.net().negate() : account.net());
            }
        }
        TreeSet<String> codes = new TreeSet<>(ledger.keySet());
        codes.addAll(detail.keySet());
        for (String code : codes) {
            checks.add(new Check(
                    area,
                    code,
                    ledger.getOrDefault(code, BigDecimal.ZERO),
                    detail.getOrDefault(code, BigDecimal.ZERO)));
        }
    }

    private static String field(Area area) {
        return switch (area) {
            case BALANCE -> "accounts";
            case OPEN_ITEM -> "openItems";
            case ASSET_COST, ASSET_ACCUMULATED -> "assets";
            case DEFERRED_EXPENSE -> "deferredItems";
            case WORK_IN_PROGRESS -> "wipItems";
        };
    }

    private static String message(Check check) {
        String ledger = check.ledger().toPlainString();
        String detail = check.detail().toPlainString();
        String account = Objects.requireNonNullElse(check.accountCode(), "");
        return switch (check.area()) {
            case BALANCE -> "Tổng Nợ " + ledger + " khác tổng Có " + detail + ".";
            case OPEN_ITEM -> "Tài khoản " + account + ": số dư " + ledger + ", tổng hóa đơn còn mở " + detail + ".";
            case ASSET_COST -> "Tài khoản " + account + ": số dư " + ledger + ", tổng nguyên giá thẻ " + detail + ".";
            case ASSET_ACCUMULATED ->
                "Tài khoản " + account + ": số dư Có " + ledger + ", tổng hao mòn thẻ " + detail + ".";
            case DEFERRED_EXPENSE ->
                "Tài khoản " + account + ": số dư " + ledger + ", tổng số còn lại của thẻ " + detail + ".";
            case WORK_IN_PROGRESS ->
                "Tài khoản " + account + ": số dư " + ledger
                        + ", tổng dở dang theo lệnh và bán thành phẩm đã nhập tồn đầu kỳ " + detail + ".";
        };
    }
}
