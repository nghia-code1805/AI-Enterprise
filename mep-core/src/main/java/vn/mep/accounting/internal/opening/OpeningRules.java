package vn.mep.accounting.internal.opening;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Quy tắc dạng của từng dòng số dư đầu kỳ (ADR 0045), dùng chung cho mẫu nhập (báo theo dòng, cột của tệp) và cho service (kiểm lại
 * cả chứng từ lúc trình và duyệt). Không đọc database; tài khoản hạch toán được, đối tượng và đơn vị dùng được do sổ cái kiểm lúc
 * trình.
 */
final class OpeningRules {

    /** Số tháng khấu hao, phân bổ tối đa (như chứng từ ghi tăng và ghi nhận). */
    static final int MAX_MONTHS = 1200;

    private OpeningRules() {}

    /** Số hiệu đã chuẩn hóa (bỏ khoảng trắng hai đầu, chữ hoa). */
    static String normalize(String accountCode) {
        return accountCode.strip().toUpperCase(Locale.ROOT);
    }

    /** Chỉ tài khoản loại 1–4 có số dư đầu kỳ: loại 5–9 đã kết chuyển hết ở hệ thống cũ trước ngày chuyển đổi (ADR 0045). */
    static boolean isBalanceSheetAccount(String accountCode) {
        char first = accountCode.isEmpty() ? ' ' : accountCode.charAt(0);
        return first >= '1' && first <= '4';
    }

    /** Đối tượng bắt buộc của tài khoản công nợ: 131 khách hàng, 331 nhà cung cấp; tài khoản khác không có chi tiết theo hóa đơn. */
    static @Nullable PartnerType partnerOf(String accountCode) {
        if (accountCode.startsWith("131")) {
            return PartnerType.CUSTOMER;
        }
        if (accountCode.startsWith("331")) {
            return PartnerType.SUPPLIER;
        }
        return null;
    }

    static boolean isAssetAccount(String code) {
        return code.startsWith("211") || code.startsWith("213");
    }

    /** Hao mòn của TSCĐ hữu hình (2141) và vô hình (2143): tài khoản có thẻ, nên số dư phải khớp tổng thẻ. */
    static boolean isCardAccumulatedAccount(String code) {
        return code.startsWith("2141") || code.startsWith("2143");
    }

    static boolean isDeferredAccount(String code) {
        return code.startsWith("242");
    }

    static boolean isWipAccount(String code) {
        return code.startsWith("154");
    }

    /** Tài khoản chi phí nhận khấu hao hoặc phân bổ: 627, 641, 642. */
    static boolean isExpenseAccount(String code) {
        return code.startsWith("627") || code.startsWith("641") || code.startsWith("642");
    }

    static boolean isVnd(BigDecimal amount) {
        return amount.signum() >= 0 && amount.stripTrailingZeros().scale() <= 0;
    }

    /** Đúng một bên là số VND nguyên dương, bên kia bằng 0. */
    static @Nullable String sideProblem(BigDecimal debit, BigDecimal credit) {
        if (!isVnd(debit) || !isVnd(credit)) {
            return "Số tiền là số VND nguyên không âm.";
        }
        if ((debit.signum() > 0) == (credit.signum() > 0)) {
            return "Đúng một bên Nợ hoặc Có dương.";
        }
        return null;
    }

    /** Lỗi dạng của cả chứng từ, trường theo phần và vị trí dòng ({@code accounts[0].accountCode}). */
    static List<FieldViolation> problems(OpeningBalance document) {
        List<FieldViolation> violations = new ArrayList<>();
        LocalDate conversion = document.getDocDate();
        Set<String> codes = new HashSet<>();
        List<OpeningBalance.AccountBalance> accounts = document.accounts();
        for (int i = 0; i < accounts.size(); i++) {
            OpeningBalance.AccountBalance line = accounts.get(i);
            String prefix = "accounts[" + i + "].";
            if (!isBalanceSheetAccount(line.accountCode())) {
                violations.add(new FieldViolation(prefix + "accountCode", "Chỉ nhập số dư tài khoản loại 1 đến 4."));
            }
            if (!codes.add(line.accountCode())) {
                violations.add(new FieldViolation(prefix + "accountCode", "Tài khoản đã có ở dòng trước."));
            }
            add(violations, prefix + "debit", sideProblem(line.debit(), line.credit()));
        }
        List<OpeningBalance.OpenItem> items = document.openItems();
        for (int i = 0; i < items.size(); i++) {
            OpeningBalance.OpenItem item = items.get(i);
            String prefix = "openItems[" + i + "].";
            PartnerType expected = partnerOf(item.accountCode());
            if (expected == null) {
                violations.add(new FieldViolation(
                        prefix + "accountCode", "Công nợ theo hóa đơn chỉ cho tài khoản 131 hoặc 331."));
            } else if (expected != item.partnerType()) {
                violations.add(new FieldViolation(
                        prefix + "partnerType",
                        expected == PartnerType.CUSTOMER
                                ? "Tài khoản 131 theo khách hàng."
                                : "Tài khoản 331 theo nhà cung cấp."));
            }
            if (!item.invoiceDate().isBefore(conversion)) {
                violations.add(new FieldViolation(prefix + "invoiceDate", "Ngày hóa đơn phải trước ngày chuyển đổi."));
            }
            LocalDate due = item.dueDate();
            if (due != null && due.isBefore(item.invoiceDate())) {
                violations.add(new FieldViolation(prefix + "dueDate", "Hạn thanh toán không được trước ngày hóa đơn."));
            }
            add(violations, prefix + "debit", sideProblem(item.debit(), item.credit()));
        }
        Set<String> assetCodes = new HashSet<>();
        List<OpeningBalance.Asset> assets = document.assets();
        for (int i = 0; i < assets.size(); i++) {
            String prefix = "assets[" + i + "].";
            OpeningBalance.Asset asset = assets.get(i);
            if (!assetCodes.add(asset.code().toLowerCase(Locale.ROOT))) {
                violations.add(new FieldViolation(prefix + "code", "Mã thẻ đã có ở dòng trước."));
            }
            for (FieldViolation v : assetProblems(asset, conversion)) {
                violations.add(new FieldViolation(prefix + v.field(), v.message()));
            }
        }
        Set<String> deferredCodes = new HashSet<>();
        List<OpeningBalance.DeferredItem> deferred = document.deferredItems();
        for (int i = 0; i < deferred.size(); i++) {
            String prefix = "deferredItems[" + i + "].";
            OpeningBalance.DeferredItem item = deferred.get(i);
            if (!deferredCodes.add(item.code().toLowerCase(Locale.ROOT))) {
                violations.add(new FieldViolation(prefix + "code", "Mã thẻ đã có ở dòng trước."));
            }
            for (FieldViolation v : deferredProblems(item)) {
                violations.add(new FieldViolation(prefix + v.field(), v.message()));
            }
        }
        Set<UUID> orders = new HashSet<>();
        List<OpeningBalance.WipItem> wip = document.wipItems();
        for (int i = 0; i < wip.size(); i++) {
            String prefix = "wipItems[" + i + "].";
            OpeningBalance.WipItem item = wip.get(i);
            if (!orders.add(item.productionOrderId())) {
                violations.add(new FieldViolation(prefix + "productionOrderId", "Lệnh đã có ở dòng trước."));
            }
            for (FieldViolation v : wipProblems(item)) {
                violations.add(new FieldViolation(prefix + v.field(), v.message()));
            }
        }
        return violations;
    }

    /** Lỗi dạng của một thẻ TSCĐ; trường là tên thành phần của {@link OpeningBalance.Asset}. */
    static List<FieldViolation> assetProblems(OpeningBalance.Asset asset, LocalDate conversion) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!isAssetAccount(asset.assetAccount())) {
            violations.add(
                    new FieldViolation("assetAccount", "Nguyên giá phải là tài khoản bắt đầu bằng 211 hoặc 213."));
        }
        // Thẻ hữu hình (211) đi với hao mòn 2141, vô hình (213) với 2143: cặp khác thì đối chiếu vẫn khớp nhưng B01 sai
        // chỉ tiêu.
        String pair = asset.assetAccount().startsWith("213") ? "2143" : "2141";
        if (!asset.accumulatedAccount().startsWith(pair)) {
            violations.add(new FieldViolation(
                    "accumulatedAccount",
                    "Hao mòn của tài sản " + asset.assetAccount() + " phải là tài khoản bắt đầu bằng " + pair + "."));
        }
        if (!isExpenseAccount(asset.expenseAccount())) {
            violations.add(new FieldViolation(
                    "expenseAccount", "Chi phí khấu hao phải là tài khoản bắt đầu bằng 627, 641, 642."));
        }
        if (!isVnd(asset.originalCost()) || asset.originalCost().signum() == 0) {
            violations.add(new FieldViolation("originalCost", "Nguyên giá là số VND nguyên dương."));
        }
        if (!isVnd(asset.accumulatedDepreciation())
                || asset.accumulatedDepreciation().compareTo(asset.originalCost()) > 0) {
            violations.add(new FieldViolation(
                    "accumulatedDepreciation", "Hao mòn lũy kế là số VND nguyên từ 0 đến nguyên giá."));
        }
        boolean fullyDepreciated = asset.accumulatedDepreciation().compareTo(asset.originalCost()) == 0;
        if (asset.remainingMonths() < 0
                || asset.remainingMonths() > MAX_MONTHS
                || (asset.remainingMonths() == 0 && !fullyDepreciated)) {
            violations.add(new FieldViolation(
                    "remainingMonths",
                    "Số tháng còn khấu hao từ 1 đến " + MAX_MONTHS + " (0 chỉ khi đã khấu hao hết)."));
        }
        if (!asset.inServiceDate().isBefore(conversion)) {
            violations.add(new FieldViolation("inServiceDate", "Ngày đưa vào sử dụng phải trước ngày chuyển đổi."));
        }
        return violations;
    }

    /** Lỗi dạng của một thẻ chi phí chờ phân bổ; trường là tên thành phần của {@link OpeningBalance.DeferredItem}. */
    static List<FieldViolation> deferredProblems(OpeningBalance.DeferredItem item) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!isDeferredAccount(item.deferredAccount())) {
            violations.add(
                    new FieldViolation("deferredAccount", "Chi phí chờ phân bổ phải là tài khoản bắt đầu bằng 242."));
        }
        if (!isExpenseAccount(item.expenseAccount())) {
            violations.add(new FieldViolation(
                    "expenseAccount", "Chi phí phân bổ phải là tài khoản bắt đầu bằng 627, 641, 642."));
        }
        if (!isVnd(item.remainingAmount()) || item.remainingAmount().signum() == 0) {
            violations.add(new FieldViolation("remainingAmount", "Số còn lại là số VND nguyên dương."));
        }
        if (item.remainingPeriods() < 1 || item.remainingPeriods() > MAX_MONTHS) {
            violations.add(new FieldViolation("remainingPeriods", "Số tháng còn phân bổ từ 1 đến " + MAX_MONTHS + "."));
        }
        return violations;
    }

    /** Lỗi dạng của chi phí dở dang một lệnh; trường là tên thành phần của {@link OpeningBalance.WipItem}. */
    static List<FieldViolation> wipProblems(OpeningBalance.WipItem item) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!isWipAccount(item.accountCode())) {
            violations.add(new FieldViolation("accountCode", "Chi phí dở dang phải là tài khoản bắt đầu bằng 154."));
        }
        if (!isVnd(item.materialAmount()) || !isVnd(item.laborAmount()) || !isVnd(item.overheadAmount())) {
            violations.add(new FieldViolation("materialAmount", "Số tiền là số VND nguyên không âm."));
        } else if (item.total().signum() == 0) {
            violations.add(new FieldViolation("materialAmount", "Cần ít nhất một phần chi phí lớn hơn 0."));
        }
        return violations;
    }

    private static void add(List<FieldViolation> violations, String field, @Nullable String message) {
        if (message != null) {
            violations.add(new FieldViolation(field, message));
        }
    }
}
