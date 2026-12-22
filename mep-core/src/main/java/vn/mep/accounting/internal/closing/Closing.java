package vn.mep.accounting.internal.closing;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Tính dòng của chứng từ kết chuyển xác định kết quả kinh doanh cuối tháng (ACC-CLOSE, mục 6, ADR 0042). Lớp thuần, không truy cập
 * dữ liệu.
 * <p>
 * Đầu vào là số dư lũy kế (Nợ trừ Có) đến cuối tháng của từng số hiệu tài khoản. Ba bước, theo thứ tự:
 * <ol>
 *   <li>{@link Step#DEDUCTION}: mỗi tài khoản giảm trừ doanh thu (521…) chuyển hết số dư sang tài khoản doanh thu người lập chọn
 *       (511…).</li>
 *   <li>{@link Step#RESULT}: mỗi tài khoản doanh thu, thu nhập, giá vốn và chi phí ({@link #RESULT_PREFIXES}) chuyển số dư (cộng phần
 *       bước 1 chuyển vào) sang tài khoản xác định kết quả (911…).</li>
 *   <li>{@link Step#SUMMARY}: mỗi tài khoản 911… chuyển số dư (cộng phần bước 2 chuyển vào) sang lợi nhuận chưa phân phối năm nay
 *       (4212…).</li>
 * </ol>
 * Số chuyển ({@code amount}) mang dấu của số dư: dương (dư Nợ) thì Nợ tài khoản nhận, Có tài khoản kết chuyển; âm thì ngược lại. Sau
 * chứng từ mọi tài khoản trên về 0. Không đụng 621, 622, 623, 627, 154 (giá thành, MFG-CLOSE).
 */
final class Closing {

    /** Bước kết chuyển của một dòng. */
    enum Step {
        DEDUCTION,
        RESULT,
        SUMMARY
    }

    /** Tiền tố của tài khoản giảm trừ doanh thu (TT99: 521). */
    static final List<String> DEDUCTION_PREFIXES = List.of("521");

    /**
     * Tiền tố của tài khoản kết chuyển sang 911 (mục 6, dòng ACC-CLOSE): doanh thu 511, 515, thu nhập khác 711; giá vốn 632, chi phí
     * tài chính 635, bán hàng 641, quản lý 642, khác 811, thuế thu nhập doanh nghiệp 821.
     */
    static final List<String> RESULT_PREFIXES = List.of("511", "515", "711", "632", "635", "641", "642", "811", "821");

    /** Tiền tố của tài khoản xác định kết quả kinh doanh. */
    static final List<String> SUMMARY_PREFIXES = List.of("911");

    /** Mọi tiền tố phải về 0 sau khi kết chuyển (khóa kỳ kiểm bằng danh sách này). */
    static final List<String> ALL_PREFIXES = concat(DEDUCTION_PREFIXES, RESULT_PREFIXES, SUMMARY_PREFIXES);

    /** Tài khoản nhận của ba bước. */
    record Accounts(String revenue, String result, String retained) {}

    private Closing() {}

    /**
     * Dòng của chứng từ theo {@code balances} (số hiệu → số dư Nợ trừ Có; số hiệu ngoài {@link #ALL_PREFIXES} bị bỏ qua), theo thứ tự
     * bước, rồi thứ tự tiền tố trong danh sách của bước (doanh thu và thu nhập trước giá vốn và chi phí, như mục 6), rồi số hiệu. Một tài khoản có số dư 0 chỉ có dòng khi nhận số chuyển vào; dòng có số chuyển 0 vẫn giữ (kiểm toán thấy tài
     * khoản đã xét).
     */
    static List<ClosingRunLine.Content> lines(Map<String, BigDecimal> balances, Accounts accounts) {
        Map<String, BigDecimal> incoming = new HashMap<>();
        List<ClosingRunLine.Content> lines = new ArrayList<>();
        step(Step.DEDUCTION, DEDUCTION_PREFIXES, accounts.revenue(), balances, incoming, lines);
        step(Step.RESULT, RESULT_PREFIXES, accounts.result(), balances, incoming, lines);
        step(Step.SUMMARY, SUMMARY_PREFIXES, accounts.retained(), balances, incoming, lines);
        return lines;
    }

    /** Chứng từ có ít nhất một dòng chuyển số khác 0. */
    static boolean hasTransfer(List<ClosingRunLine.Content> lines) {
        return lines.stream().anyMatch(line -> line.amount().signum() != 0);
    }

    /** Lãi (dương) hoặc lỗ (âm) chuyển vào lợi nhuận chưa phân phối: số đối dấu của tổng số chuyển ở bước tổng hợp. */
    static BigDecimal netResult(List<ClosingRunLine.Content> lines) {
        return lines.stream()
                .filter(line -> line.step() == Step.SUMMARY)
                .map(ClosingRunLine.Content::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .negate();
    }

    /** Số hiệu {@code accountCode} thuộc một trong các tiền tố {@code prefixes}. */
    static boolean matches(String accountCode, List<String> prefixes) {
        return prefixes.stream().anyMatch(accountCode::startsWith);
    }

    private static void step(
            Step step,
            List<String> prefixes,
            String target,
            Map<String, BigDecimal> balances,
            Map<String, BigDecimal> incoming,
            List<ClosingRunLine.Content> lines) {
        TreeSet<String> accounts = new TreeSet<>(Comparator.comparingInt((String code) -> prefixIndex(code, prefixes))
                .thenComparing(Comparator.naturalOrder()));
        balances.forEach((code, balance) -> {
            if (balance.signum() != 0 && matches(code, prefixes)) {
                accounts.add(code);
            }
        });
        incoming.forEach((code, amount) -> {
            if (amount.signum() != 0 && matches(code, prefixes)) {
                accounts.add(code);
            }
        });
        for (String code : accounts) {
            BigDecimal balance = balances.getOrDefault(code, BigDecimal.ZERO);
            BigDecimal amount = balance.add(incoming.getOrDefault(code, BigDecimal.ZERO));
            lines.add(new ClosingRunLine.Content(step, code, balance, amount, target));
            incoming.merge(target, amount, BigDecimal::add);
        }
    }

    /** Vị trí của tiền tố đầu tiên khớp {@code code} trong {@code prefixes} (số hiệu đã được lọc nên luôn khớp). */
    private static int prefixIndex(String code, List<String> prefixes) {
        for (int i = 0; i < prefixes.size(); i++) {
            if (code.startsWith(prefixes.get(i))) {
                return i;
            }
        }
        return prefixes.size();
    }

    @SafeVarargs
    private static List<String> concat(List<String>... lists) {
        List<String> all = new ArrayList<>();
        for (List<String> list : lists) {
            all.addAll(list);
        }
        return List.copyOf(all);
    }
}
