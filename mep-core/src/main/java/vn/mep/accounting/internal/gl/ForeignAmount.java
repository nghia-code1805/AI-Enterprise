package vn.mep.accounting.internal.gl;

import java.math.BigDecimal;
import java.util.Objects;
import vn.mep.platform.kernel.Amounts;

/**
 * Chiều ngoại tệ của một dòng sổ cái (ADR 0041): số ngoại tệ gốc và tỷ giá đã dùng. Số tiền Nợ/Có của dòng vẫn là VND và
 * bằng {@link Amounts#vndOfForeign} của hai số này. Riêng dòng điều chỉnh chênh lệch tỷ giá của chứng từ ACC-FX mang
 * {@code amount = 0} và tỷ giá đánh giá lại, chỉ qua {@link GeneralLedger#postFxRevaluation}; đường thường chỉ nhận
 * {@code amount > 0}.
 *
 * @param currency mã ngoại tệ ISO 4217 viết hoa, không phải VND
 * @param amount   số ngoại tệ không âm (0 chỉ ở dòng điều chỉnh của ACC-FX) (số chữ số lẻ theo loại tiền, kiểm ở {@link GeneralLedger})
 * @param rate     VND cho một đơn vị ngoại tệ, tối đa bốn số lẻ
 */
public record ForeignAmount(String currency, BigDecimal amount, BigDecimal rate) {

    public ForeignAmount {
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(rate, "rate");
    }

    /** Số VND mà số ngoại tệ này quy đổi ra theo tỷ giá của dòng (làm tròn một lần). */
    public BigDecimal vnd() {
        return Amounts.vndOfForeign(amount, rate);
    }
}
