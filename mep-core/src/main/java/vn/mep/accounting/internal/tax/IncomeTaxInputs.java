package vn.mep.accounting.internal.tax;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Phần kế toán gửi lên cho một chứng từ thuế: kiểm dạng, rồi điền chỗ bỏ trống từ chứng từ trước trong năm hoặc từ gợi ý (ADR 0071). Trống nghĩa là
 * "không gửi", khác với danh sách rỗng hay số 0.
 */
record IncomeTaxInputs(
        @Nullable List<IncomeTax.Item> items,
        @Nullable BigDecimal priorProfit,
        @Nullable String priorProfitReason,
        @Nullable BigDecimal taxRate,
        @Nullable String rateReason,
        @Nullable BigDecimal reductionPercent,
        @Nullable String reductionReason,
        @Nullable BigDecimal bookedOutside,
        @Nullable String bookedOutsideReason) {

    static final int MAX_ADJUSTMENTS = 100;

    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal MAX_VND = new BigDecimal("999999999999999999");

    /** @throws BusinessException {@code VALIDATION}, mọi chỗ sai một lần */
    IncomeTaxInputs checked() {
        List<FieldViolation> violations = new ArrayList<>();
        List<IncomeTax.Item> clean = items == null ? null : checkedItems(items, violations);
        requireVnd("priorProfit", priorProfit, violations);
        requireVnd("bookedOutside", bookedOutside, violations);
        if (taxRate != null && (taxRate.signum() <= 0 || !isPercent(taxRate))) {
            violations.add(new FieldViolation("taxRate", "Phải lớn hơn 0, không quá 100, tối đa hai số lẻ."));
        }
        if (reductionPercent != null && (reductionPercent.signum() < 0 || !isPercent(reductionPercent))) {
            violations.add(new FieldViolation("reductionPercent", "Phải từ 0 đến 100, tối đa hai số lẻ."));
        }
        String prior = reason("priorProfitReason", priorProfitReason, violations);
        String rate = reason("rateReason", rateReason, violations);
        String reduction = reason("reductionReason", reductionReason, violations);
        String outside = reason("bookedOutsideReason", bookedOutsideReason, violations);
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION, "Số liệu của chứng từ thuế không hợp lệ.", violations);
        }
        return new IncomeTaxInputs(
                clean, priorProfit, prior, taxRate, rate, reductionPercent, reduction, bookedOutside, outside);
    }

    /**
     * Điền chỗ bỏ trống. Mỗi số đi cùng lý do của nó: gửi số thì dùng lý do gửi kèm, không gửi thì chép cả hai từ {@code previous}.
     *
     * @param previous chứng từ còn hiệu lực ghi sổ sau cùng của năm, {@code null} khi không chép
     * @throws BusinessException {@code INCOME_TAX_INVALID} khi không có thuế suất nào để dùng
     */
    IncomeTax.Inputs resolve(IncomeTax.@Nullable Inputs previous, IncomeTax.Ledger ledger) {
        Reasoned rate = Reasoned.of(
                taxRate, rateReason, previous == null ? null : new Reasoned(previous.taxRate(), previous.rateReason()));
        BigDecimal value = rate.value() != null ? rate.value() : ledger.suggestedRate();
        if (value == null) {
            throw new BusinessException(
                    AccountingErrorCode.INCOME_TAX_INVALID,
                    "Sổ cái không có đủ số liệu năm trước để gợi ý thuế suất.",
                    List.of(new FieldViolation("taxRate", "Nhập thuế suất kèm lý do.")));
        }
        Reasoned prior = Reasoned.of(
                priorProfit,
                priorProfitReason,
                previous == null ? null : new Reasoned(previous.priorProfit(), previous.priorProfitReason()));
        Reasoned reduction = Reasoned.of(
                reductionPercent,
                reductionReason,
                previous == null ? null : new Reasoned(previous.reductionPercent(), previous.reductionReason()));
        Reasoned outside = Reasoned.of(
                bookedOutside,
                bookedOutsideReason,
                previous == null ? null : new Reasoned(previous.bookedOutside(), previous.bookedOutsideReason()));
        IncomeTax.Inputs resolved = new IncomeTax.Inputs(
                items != null ? items : previous != null ? previous.items() : List.of(),
                orZero(prior.value()),
                prior.reason(),
                value,
                rate.reason(),
                orZero(reduction.value()),
                reduction.reason(),
                orZero(outside.value()),
                outside.reason());
        return items == null ? withLossesThatFit(resolved, ledger) : resolved;
    }

    /** Lỗ chép từ chứng từ trước có thể vượt thu nhập lũy kế hiện nay (quý này lỗ): giữ năm cũ trước, bớt phần vượt. */
    private static IncomeTax.Inputs withLossesThatFit(IncomeTax.Inputs inputs, IncomeTax.Ledger ledger) {
        BigDecimal room = IncomeTax.maxLoss(inputs, ledger);
        if (IncomeTax.total(inputs.items(), IncomeTaxItemKind.LOSS).compareTo(room) <= 0) {
            return inputs;
        }
        List<IncomeTax.Item> kept = new ArrayList<>(inputs.items().stream()
                .filter(item -> item.kind() != IncomeTaxItemKind.LOSS)
                .toList());
        List<IncomeTax.Item> losses = inputs.items().stream()
                .filter(item -> item.kind() == IncomeTaxItemKind.LOSS)
                .sorted(Comparator.comparing(IncomeTax.Item::lossYear, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        for (IncomeTax.Item loss : losses) {
            BigDecimal taken = loss.amount().min(room);
            if (taken.signum() > 0) {
                kept.add(new IncomeTax.Item(loss.kind(), loss.lossYear(), loss.description(), taken));
                room = room.subtract(taken);
            }
        }
        return new IncomeTax.Inputs(
                kept,
                inputs.priorProfit(),
                inputs.priorProfitReason(),
                inputs.taxRate(),
                inputs.rateReason(),
                inputs.reductionPercent(),
                inputs.reductionReason(),
                inputs.bookedOutside(),
                inputs.bookedOutsideReason());
    }

    private static List<IncomeTax.Item> checkedItems(List<IncomeTax.Item> items, List<FieldViolation> violations) {
        List<IncomeTax.Item> clean = new ArrayList<>();
        Set<Integer> lossYears = new HashSet<>();
        long adjustments = items.stream()
                .filter(item -> item.kind() != IncomeTaxItemKind.LOSS)
                .count();
        if (adjustments > MAX_ADJUSTMENTS) {
            violations.add(new FieldViolation("items", "Tối đa " + MAX_ADJUSTMENTS + " dòng điều chỉnh."));
        }
        for (int i = 0; i < items.size(); i++) {
            IncomeTax.Item item = items.get(i);
            String at = "items[" + i + "].";
            boolean loss = item.kind() == IncomeTaxItemKind.LOSS;
            String text = item.description() == null || item.description().isBlank()
                    ? null
                    : item.description().strip();
            if (!isVnd(item.amount()) || item.amount().signum() <= 0) {
                violations.add(new FieldViolation(at + "amount", "Phải là số tiền VND nguyên dương."));
            }
            if (text != null && text.length() > 500) {
                violations.add(new FieldViolation(at + "description", "Tối đa 500 ký tự."));
            }
            if (!loss && text == null) {
                violations.add(new FieldViolation(at + "description", "Bắt buộc."));
            }
            if (loss && item.lossYear() == null) {
                violations.add(new FieldViolation(at + "lossYear", "Dòng lỗ phải nêu năm phát sinh lỗ."));
            } else if (!loss && item.lossYear() != null) {
                violations.add(new FieldViolation(at + "lossYear", "Chỉ dùng cho dòng lỗ."));
            } else if (loss && !lossYears.add(item.lossYear())) {
                violations.add(new FieldViolation(at + "lossYear", "Mỗi năm lỗ một dòng."));
            }
            clean.add(new IncomeTax.Item(item.kind(), item.lossYear(), text, item.amount()));
        }
        return clean;
    }

    private static @Nullable String reason(String field, @Nullable String text, List<FieldViolation> violations) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String stripped = text.strip();
        if (stripped.length() < 10 || stripped.length() > 500) {
            violations.add(new FieldViolation(field, "Phải từ 10 đến 500 ký tự."));
        }
        return stripped;
    }

    private static void requireVnd(String field, @Nullable BigDecimal value, List<FieldViolation> violations) {
        if (value != null && !isVnd(value)) {
            violations.add(new FieldViolation(field, "Phải là số tiền VND nguyên."));
        }
    }

    private static boolean isVnd(BigDecimal value) {
        return value.stripTrailingZeros().scale() <= 0 && value.abs().compareTo(MAX_VND) <= 0;
    }

    private static boolean isPercent(BigDecimal value) {
        return value.stripTrailingZeros().scale() <= IncomeTaxRun.PERCENT_SCALE && value.compareTo(ONE_HUNDRED) <= 0;
    }

    private static BigDecimal orZero(@Nullable BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    /** Một số đi cùng lý do của nó. */
    private record Reasoned(
            @Nullable BigDecimal value, @Nullable String reason) {

        static Reasoned of(@Nullable BigDecimal sent, @Nullable String reason, @Nullable Reasoned copied) {
            return sent == null && copied != null ? copied : new Reasoned(sent, reason);
        }
    }
}
