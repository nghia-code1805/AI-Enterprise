package vn.mep.accounting.internal.report;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.accounting.internal.account.AccountReportTag;
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.finance.events.SupplierPaymentMade;

/**
 * Lưu chuyển tiền tệ theo phương pháp trực tiếp, suy từ đối ứng trong từng bút toán (ADR 0043, mục 6). Mỗi dòng không phải tiền của
 * một bút toán có dòng tiền đóng góp (Có − Nợ) vào chỉ tiêu theo tài khoản của nó; bút toán cân nên tổng đóng góp bằng biến động tiền
 * của bút toán. Bút toán chỉ có dòng tiền (chuyển tiền nội bộ) không đóng góp gì; bút toán đánh giá lại ngoại tệ dồn vào chỉ tiêu 61.
 */
final class CashFlowClassifier {

    static final String FX_EFFECT = "61";
    static final String OTHER_IN = "06";
    static final String OTHER_OUT = "07";

    /** Tiền thu, chi thanh lý, nhượng bán tài sản: số thuần, gồm cả thuế GTGT (ADR 0070). */
    static final String ASSET_DISPOSAL = "22";

    private static final String TAX = "333";
    private static final String CORPORATE_INCOME_TAX = "3334";
    private static final String CORPORATE_INCOME_TAX_PAID = "05";

    /** Quy tắc phân loại: tiền tố, nhãn bắt buộc ({@code null} là mọi nhãn), chỉ tiêu khi thu và khi chi. */
    record Rule(String prefix, @Nullable AccountReportTag tag, String inflow, String outflow) {}

    /** Bảng của ADR 0043, mục 6. Khớp tiền tố dài nhất; cùng độ dài thì quy tắc có nhãn trước. */
    static final List<Rule> RULES = sorted(List.of(
            // Hoạt động kinh doanh
            rule("511", "01", "01"),
            rule("521", "01", "01"),
            rule("131", "01", "01"),
            rule("3387", "01", "01"),
            rule("33311", "01", "01"),
            rule("121", "01", "01"),
            rule("331", "02", "02"),
            rule("15", "02", "02"),
            rule("62", "02", "02"),
            rule("632", "02", "02"),
            rule("64", "02", "02"),
            rule("1331", "02", "02"),
            rule("242", "02", "02"),
            rule("335", "02", "02"),
            rule("334", "03", "03"),
            new Rule("635", AccountReportTag.INTEREST, "04", "04"),
            new Rule("335", AccountReportTag.INTEREST, "04", "04"),
            new Rule("242", AccountReportTag.INTEREST, "04", "04"),
            rule("3334", "06", "05"),
            rule("333", OTHER_IN, OTHER_OUT),
            rule("136", OTHER_IN, OTHER_OUT),
            rule("138", OTHER_IN, OTHER_OUT),
            rule("141", OTHER_IN, OTHER_OUT),
            rule("244", OTHER_IN, OTHER_OUT),
            rule("336", OTHER_IN, OTHER_OUT),
            rule("338", OTHER_IN, OTHER_OUT),
            rule("344", OTHER_IN, OTHER_OUT),
            rule("352", OTHER_IN, OTHER_OUT),
            rule("353", OTHER_IN, OTHER_OUT),
            rule("635", OTHER_IN, OTHER_OUT),
            rule("711", OTHER_IN, OTHER_OUT),
            rule("811", OTHER_IN, OTHER_OUT),
            // Hoạt động đầu tư
            rule("211", "22", "21"),
            rule("212", "22", "21"),
            rule("213", "22", "21"),
            rule("215", "22", "21"),
            rule("217", "22", "21"),
            rule("241", "22", "21"),
            rule("1332", "22", "21"),
            rule("1281", "24", "23"),
            rule("1282", "24", "23"),
            rule("1283", "24", "23"),
            rule("1288", "24", "23"),
            rule("221", "26", "25"),
            rule("222", "26", "25"),
            rule("2281", "26", "25"),
            rule("2288", "26", "25"),
            rule("515", "27", "27"),
            // Hoạt động tài chính
            rule("41111", "31", "32"),
            rule("41112", "31", "32"),
            rule("4112", "31", "32"),
            rule("4118", "31", "32"),
            rule("419", "31", "32"),
            rule("3411", "33", "34"),
            rule("3431", "33", "34"),
            rule("3432", "33", "34"),
            rule("3412", "33", "35"),
            rule("332", "36", "36"),
            rule("4211", "36", "36"),
            rule("4212", "36", "36"),
            // Ảnh hưởng tỷ giá
            rule("413", FX_EFFECT, FX_EFFECT)));

    /** Kết quả: số theo chỉ tiêu (thu dương, chi âm) và bút toán có dòng không phân loại được. */
    record Result(Map<String, BigDecimal> flows, Set<UUID> unclassifiedEntries) {}

    private CashFlowClassifier() {}

    private static Rule rule(String prefix, String inflow, String outflow) {
        return new Rule(prefix, null, inflow, outflow);
    }

    private static List<Rule> sorted(List<Rule> rules) {
        List<Rule> copy = new ArrayList<>(rules);
        copy.sort(Comparator.comparingInt((Rule r) -> r.prefix().length())
                .reversed()
                .thenComparing(r -> r.tag() == null ? 1 : 0));
        return List.copyOf(copy);
    }

    /** Quy tắc khớp số hiệu, {@code null} khi không khớp quy tắc nào. */
    static @Nullable Rule ruleFor(String accountCode, @Nullable AccountReportTag tag) {
        for (Rule rule : RULES) {
            if (accountCode.startsWith(rule.prefix()) && (rule.tag() == null || rule.tag() == tag)) {
                return rule;
            }
        }
        return null;
    }

    /** Phân loại các dòng của bút toán có dòng tiền (xếp theo bút toán). */
    static Result classify(List<LedgerRows.EntryLine> lines, ReportTags tags) {
        Map<String, BigDecimal> flows = new LinkedHashMap<>();
        Set<UUID> unclassified = new LinkedHashSet<>();
        Map<UUID, List<LedgerRows.EntryLine>> byEntry = new LinkedHashMap<>();
        for (LedgerRows.EntryLine line : lines) {
            byEntry.computeIfAbsent(line.entryId(), id -> new ArrayList<>()).add(line);
        }
        for (Map.Entry<UUID, List<LedgerRows.EntryLine>> entry : byEntry.entrySet()) {
            List<LedgerRows.EntryLine> entryLines = entry.getValue();
            // Bộ lọc của database theo tiền tố có thể nạp dư (tài khoản con dài hạn dưới tài khoản tương đương tiền):
            // chỉ xét
            // bút toán thật sự có dòng tiền theo nhãn.
            if (entryLines.stream().noneMatch(line -> tags.isCash(line.accountCode()))) {
                continue;
            }
            // Biến động tiền của bút toán ACC-FX là ảnh hưởng tỷ giá (ADR 0041).
            if (GeneralLedger.FX_REVALUATION_DOCUMENT_TYPE.equals(
                    entryLines.get(0).sourceDocType())) {
                BigDecimal cash = BigDecimal.ZERO;
                for (LedgerRows.EntryLine line : entryLines) {
                    if (tags.isCash(line.accountCode())) {
                        cash = cash.add(line.debit()).subtract(line.credit());
                    }
                }
                flows.merge(FX_EFFECT, cash, BigDecimal::add);
                continue;
            }
            for (LedgerRows.EntryLine line : entryLines) {
                if (tags.isCash(line.accountCode())) {
                    continue;
                }
                BigDecimal contribution = line.credit().subtract(line.debit());
                if (contribution.signum() == 0) {
                    continue;
                }
                if (line.assetDisposal()) {
                    flows.merge(ASSET_DISPOSAL, contribution, BigDecimal::add);
                    continue;
                }
                // Nộp thuế bằng phiếu chi, và phiếu đảo của nó, vào cùng một chỉ tiêu (ADR 0071): thuế GTGT không trừ
                // vào tiền
                // bán hàng, tiền hoàn lại không thành tiền thu khác.
                if (SupplierPaymentMade.DOCUMENT_TYPE.equals(line.sourceDocType())
                        && line.accountCode().startsWith(TAX)) {
                    flows.merge(
                            line.accountCode().startsWith(CORPORATE_INCOME_TAX) ? CORPORATE_INCOME_TAX_PAID : OTHER_OUT,
                            contribution,
                            BigDecimal::add);
                    continue;
                }
                Rule rule = ruleFor(line.accountCode(), tags.of(line.accountCode()));
                String code;
                if (rule == null) {
                    unclassified.add(entry.getKey());
                    code = contribution.signum() > 0 ? OTHER_IN : OTHER_OUT;
                } else {
                    code = contribution.signum() > 0 ? rule.inflow() : rule.outflow();
                }
                flows.merge(code, contribution, BigDecimal::add);
            }
        }
        return new Result(flows, unclassified);
    }
}
