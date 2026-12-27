package vn.mep.accounting.internal.disposal;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.accounting.internal.gl.LedgerLine;

/**
 * Bút toán của chứng từ ghi giảm (thiết kế lát 4 mục 8), thứ tự và cách gộp cố định nên bút toán của phiếu đảo là ảnh đổi bên đúng của bút toán
 * gốc. Khấu hao còn thiếu ghi dòng riêng, không trừ vào dòng xóa hao mòn, để phát sinh của 214 đúng.
 */
final class DisposalEntry {

    private record Key(String account, @Nullable UUID orgUnitId) {}

    private DisposalEntry() {}

    static List<LedgerLine> of(AssetDisposal disposal) {
        Group depreciation = new Group();
        Group accrued = new Group();
        Group cleared = new Group();
        Group writtenOff = new Group();
        Group cards = new Group();
        for (AssetDisposalLine line : disposal.sortedLines()) {
            String accumulatedAccount = line.getAccumulatedAccount();
            if (accumulatedAccount == null) {
                cards.add(line.getCardAccount(), null, line.getWrittenOffAmount());
            } else {
                boolean reversal = disposal.getReversalOfId() != null;
                // Số "trước" của phiếu đảo đã gồm khấu hao còn thiếu.
                BigDecimal accumulated = reversal
                        ? line.getAccumulatedBefore()
                        : line.getAccumulatedBefore().add(line.getDepreciationAmount());
                depreciation.add(line.getExpenseAccount(), line.getOrgUnitId(), line.getDepreciationAmount());
                accrued.add(accumulatedAccount, null, line.getDepreciationAmount());
                cleared.add(accumulatedAccount, null, accumulated);
                cards.add(line.getCardAccount(), null, line.getInitialAmount());
            }
            writtenOff.add(line.getWriteOffAccount(), line.getOrgUnitId(), line.getWrittenOffAmount());
        }
        List<LedgerLine> lines = new ArrayList<>();
        String text = disposal.getReason();
        depreciation.debit(lines, text);
        accrued.credit(lines, text);
        cleared.debit(lines, text);
        writtenOff.debit(lines, text);
        cards.credit(lines, text);
        return disposal.getReversalOfId() == null
                ? lines
                : lines.stream().map(LedgerLine::reversed).toList();
    }

    /** Có chi phí 627: tháng đã chốt giá thành thì không ghi thêm được. */
    static boolean touchesProductionOverhead(List<LedgerLine> lines) {
        return lines.stream().anyMatch(line -> line.accountCode().startsWith("627"));
    }

    /** Số tiền cộng theo (tài khoản, đơn vị); dòng 0 đồng thì bỏ. */
    private static final class Group {

        private final Map<Key, BigDecimal> amounts =
                new TreeMap<>(Comparator.comparing(Key::account).thenComparing(key -> String.valueOf(key.orgUnitId())));

        void add(String account, @Nullable UUID orgUnitId, BigDecimal amount) {
            if (amount.signum() > 0) {
                amounts.merge(new Key(account, orgUnitId), amount, BigDecimal::add);
            }
        }

        void debit(List<LedgerLine> lines, String text) {
            amounts.forEach((key, amount) -> lines.add(line(key, amount, BigDecimal.ZERO, text)));
        }

        void credit(List<LedgerLine> lines, String text) {
            amounts.forEach((key, amount) -> lines.add(line(key, BigDecimal.ZERO, amount, text)));
        }

        private static LedgerLine line(Key key, BigDecimal debit, BigDecimal credit, String text) {
            return new LedgerLine(key.account(), debit, credit, text, null, null, key.orgUnitId());
        }
    }
}
