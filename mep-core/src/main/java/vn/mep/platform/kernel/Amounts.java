package vn.mep.platform.kernel;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * Nơi duy nhất của lõi làm tròn tiền và số lượng ({@code BigDecimal}), theo ADR 0015
 * ({@code docs/adr/0015-lam-tron-half-up.md}).
 * <p>
 * Ba điều được chốt:
 * <ul>
 *   <li>mọi phép làm tròn dùng {@link #ROUNDING} ({@code HALF_UP}: nửa thì làm tròn ra xa số không, {@code 2,5 → 3},
 *       {@code -2,5 → -3});
 *   <li>VND scale {@link #VND_SCALE} (0), số lượng {@link #QUANTITY_SCALE} và đơn giá {@link #UNIT_PRICE_SCALE}
 *       (cùng 4);
 *   <li>làm tròn <b>một lần ở cuối</b> mỗi phép tính dẫn xuất: các thừa số và tỷ lệ giữ nguyên độ chính xác đầu vào,
 *       chỉ kết quả được làm tròn. Làm tròn từng bước (số lượng trước, rồi tích, rồi thuế) cộng dồn sai số lệch nhau
 *       từng đồng giữa các nơi tính, và tổng các dòng sẽ không khớp tổng chứng từ.
 * </ul>
 * Ngoài lớp này không ai được gọi {@code setScale(int, RoundingMode)}, {@code divide} có {@code RoundingMode} hay
 * {@code MathContext}, {@code round(MathContext)}: quy tắc {@code ROUNDING_ONLY_IN_AMOUNTS} của
 * {@code ArchitectureRulesTest} làm hỏng build. Cần một cách làm tròn chưa có ở đây thì thêm vào lớp này, không rải
 * {@code RoundingMode} ra module khác.
 * <p>
 * Ngoại tệ và tỷ giá (ADR 0041): tỷ giá là VND cho một đơn vị ngoại tệ, scale {@value #EXCHANGE_RATE_SCALE}; số ngoại tệ làm
 * tròn theo số lẻ của loại tiền; quy đổi sang VND làm tròn một lần ở cuối. Thuế suất và tỷ lệ bảo hiểm là tham số pháp lý đọc từ
 * {@code plt.legal_param} (ADR 0006), lớp này chỉ áp tỷ lệ đã đọc được lên số tiền.
 * <p>
 * Mọi tham số {@code null} ném {@link NullPointerException} có tên tham số. Lớp không tạo được instance.
 */
public final class Amounts {

    /** Chế độ làm tròn duy nhất của lõi: {@code HALF_UP}. */
    public static final RoundingMode ROUNDING = RoundingMode.HALF_UP;

    /** Số chữ số thập phân của tiền VND: 0. */
    public static final int VND_SCALE = 0;

    /** Số chữ số thập phân của số lượng: 4. */
    public static final int QUANTITY_SCALE = 4;

    /** Số chữ số thập phân của đơn giá: 4. */
    public static final int UNIT_PRICE_SCALE = 4;

    /** Số chữ số thập phân của tỷ giá (VND cho một đơn vị ngoại tệ): 4, như đơn giá (ADR 0041). */
    public static final int EXCHANGE_RATE_SCALE = 4;

    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100L);

    private Amounts() {}

    /** Làm tròn {@code value} về tiền VND (scale {@value #VND_SCALE}, {@code HALF_UP}). */
    public static BigDecimal vnd(BigDecimal value) {
        return Objects.requireNonNull(value, "value").setScale(VND_SCALE, ROUNDING);
    }

    /** Làm tròn {@code value} về số lượng (scale {@value #QUANTITY_SCALE}, {@code HALF_UP}). */
    public static BigDecimal quantity(BigDecimal value) {
        return Objects.requireNonNull(value, "value").setScale(QUANTITY_SCALE, ROUNDING);
    }

    /** Làm tròn {@code value} về đơn giá (scale {@value #UNIT_PRICE_SCALE}, {@code HALF_UP}). */
    public static BigDecimal unitPrice(BigDecimal value) {
        return Objects.requireNonNull(value, "value").setScale(UNIT_PRICE_SCALE, ROUNDING);
    }

    /** Làm tròn {@code value} về tỷ giá (scale {@value #EXCHANGE_RATE_SCALE}, {@code HALF_UP}). */
    public static BigDecimal exchangeRate(BigDecimal value) {
        return Objects.requireNonNull(value, "value").setScale(EXCHANGE_RATE_SCALE, ROUNDING);
    }

    /**
     * Làm tròn số tiền ngoại tệ về số chữ số lẻ của loại tiền ({@code minorUnits}: USD 2, JPY 0; {@code HALF_UP}).
     *
     * @throws IllegalArgumentException khi {@code minorUnits} ngoài khoảng 0 đến 3
     */
    public static BigDecimal foreign(BigDecimal value, int minorUnits) {
        Objects.requireNonNull(value, "value");
        if (minorUnits < 0 || minorUnits > 3) {
            throw new IllegalArgumentException("minorUnits phải từ 0 đến 3: " + minorUnits);
        }
        return value.setScale(minorUnits, ROUNDING);
    }

    /**
     * Quy đổi số tiền ngoại tệ sang VND: {@code số ngoại tệ × tỷ giá}, làm tròn VND một lần ở cuối; hai thừa số được nhân
     * đúng như nhận vào, không làm tròn trước (ADR 0041).
     */
    public static BigDecimal vndOfForeign(BigDecimal foreignAmount, BigDecimal rate) {
        Objects.requireNonNull(foreignAmount, "foreignAmount");
        Objects.requireNonNull(rate, "rate");
        return vnd(foreignAmount.multiply(rate));
    }

    /**
     * Thành tiền của một dòng: {@code số lượng × đơn giá}, làm tròn VND một lần ở cuối. Hai thừa số được nhân đúng như
     * nhận vào, không làm tròn trước.
     */
    public static BigDecimal lineAmount(BigDecimal quantity, BigDecimal unitPrice) {
        Objects.requireNonNull(quantity, "quantity");
        Objects.requireNonNull(unitPrice, "unitPrice");
        return vnd(quantity.multiply(unitPrice));
    }

    /**
     * Tiền VND bằng {@code ratePercent}% của {@code base} (thuế, phụ phí, chiết khấu theo tỷ lệ):
     * {@code base × ratePercent / 100}, làm tròn VND một lần ở cuối. {@code ratePercent} là phần trăm, ví dụ {@code 10}
     * cho 10%, không phải {@code 0,1}.
     */
    public static BigDecimal vndPercentOf(BigDecimal base, BigDecimal ratePercent) {
        Objects.requireNonNull(base, "base");
        Objects.requireNonNull(ratePercent, "ratePercent");
        return base.multiply(ratePercent).divide(ONE_HUNDRED, VND_SCALE, ROUNDING);
    }

    /**
     * Thương {@code dividend / divisor} làm tròn về {@code scale} chữ số thập phân ({@code HALF_UP}).
     *
     * @throws ArithmeticException khi {@code divisor} bằng 0
     */
    public static BigDecimal divide(BigDecimal dividend, BigDecimal divisor, int scale) {
        Objects.requireNonNull(dividend, "dividend");
        Objects.requireNonNull(divisor, "divisor");
        return dividend.divide(divisor, scale, ROUNDING);
    }
}
