package vn.mep.sales.internal.invoice;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.VatCategory;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.sales.internal.SalesErrorCode;

/**
 * Kiểm và tính dòng của hóa đơn thu nhập khác (ADR 0069). Số hiệu chỉ kiểm theo nhóm 711; tài khoản không hạch toán được thì sự kiện vào
 * hàng đợi lỗi của kế toán, như mọi chứng từ nghiệp vụ.
 */
@Component
class IncomeLines {

    static final String DEFAULT_ACCOUNT = "711";
    private static final Pattern ACCOUNT = Pattern.compile("711[0-9A-Za-z.-]{0,17}");

    private final MasterDataApi masterData;

    IncomeLines(MasterDataApi masterData) {
        this.masterData = masterData;
    }

    /** Một dòng người lập nhập; {@code accountCode} trống là {@value IncomeLines#DEFAULT_ACCOUNT}. */
    public record Input(
            String description,
            String unit,
            BigDecimal quantity,
            BigDecimal unitPrice,
            VatCategory vatCategory,
            @Nullable String accountCode) {

        public Input {
            Objects.requireNonNull(description, "description");
            Objects.requireNonNull(unit, "unit");
            Objects.requireNonNull(quantity, "quantity");
            Objects.requireNonNull(unitPrice, "unitPrice");
            Objects.requireNonNull(vatCategory, "vatCategory");
        }

        static Input of(InvoiceIncomeLine line) {
            return new Input(
                    line.getDescription(),
                    line.getUnit(),
                    line.getQuantity(),
                    line.getUnitPrice(),
                    line.getVatCategory(),
                    line.getAccountCode());
        }
    }

    /**
     * @param taxDate ngày tra thuế suất
     * @throws BusinessException {@code INVOICE_INVALID}
     */
    List<InvoiceIncomeLine.Content> build(List<Input> inputs, LocalDate taxDate) {
        List<FieldViolation> violations = new ArrayList<>();
        if (inputs.isEmpty()) {
            violations.add(new FieldViolation("incomeLines", "Hóa đơn thu nhập khác cần ít nhất một dòng."));
        }
        List<InvoiceIncomeLine.Content> lines = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (int i = 0; i < inputs.size(); i++) {
            Input input = inputs.get(i);
            String path = "incomeLines[" + i + "].";
            int before = violations.size();
            String account = input.accountCode() == null ? DEFAULT_ACCOUNT : input.accountCode();
            if (input.quantity().signum() <= 0
                    || input.quantity().stripTrailingZeros().scale() > Amounts.QUANTITY_SCALE) {
                violations.add(new FieldViolation(path + "quantity", "Số lượng lớn hơn 0, tối đa bốn chữ số lẻ."));
            }
            if (input.unitPrice().signum() < 0
                    || input.unitPrice().stripTrailingZeros().scale() > Amounts.UNIT_PRICE_SCALE) {
                violations.add(new FieldViolation(path + "unitPrice", "Đơn giá không âm, tối đa bốn chữ số lẻ."));
            }
            if (!ACCOUNT.matcher(account).matches()) {
                violations.add(new FieldViolation(
                        path + "accountCode", "Chỉ dùng tài khoản 711 và tài khoản chi tiết của nó."));
            }
            if (violations.size() > before) {
                continue;
            }
            BigDecimal amount = Amounts.lineAmount(input.quantity(), input.unitPrice());
            BigDecimal rate = masterData.vatRate(input.vatCategory(), taxDate);
            BigDecimal vat = Amounts.vndPercentOf(amount, rate);
            total = total.add(amount).add(vat);
            lines.add(new InvoiceIncomeLine.Content(
                    input.description(),
                    input.unit(),
                    input.quantity(),
                    input.unitPrice(),
                    amount,
                    input.vatCategory(),
                    rate,
                    vat,
                    account));
        }
        if (violations.isEmpty() && total.signum() == 0) {
            violations.add(new FieldViolation("incomeLines", "Tổng thanh toán của hóa đơn phải lớn hơn 0."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    SalesErrorCode.INVOICE_INVALID, "Hóa đơn thu nhập khác không hợp lệ.", violations);
        }
        return lines;
    }
}
