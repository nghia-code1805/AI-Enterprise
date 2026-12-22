package vn.mep.masterdata;

import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * Loại thuế GTGT của mặt hàng ({@code md.item.vat_category}, GĐ 2 thiết kế mục 2.3, D-19). {@code masterdata} chỉ lưu nhãn; thuế
 * suất là tham số pháp lý ({@code plt.legal_param}, nguyên tắc 4) tra theo ngày chứng từ qua {@link MasterDataApi#vatRate}. Dòng
 * chứng từ mua bán chép loại và thuế suất lúc lưu và người lập sửa được thuế suất trên dòng (hàng được giảm thuế theo thời kỳ).
 */
public enum VatCategory {

    /** Thuế suất phổ thông ({@code vat.rate.standard}). */
    STANDARD,

    /** Thuế suất ưu đãi ({@code vat.rate.reduced}). */
    REDUCED,

    /** Thuế suất 0% ({@code vat.rate.zero}), ví dụ hàng xuất khẩu. */
    ZERO,

    /** Không chịu thuế GTGT: thuế 0, không tra tham số. */
    EXEMPT,

    /** Không phải kê khai, tính nộp thuế GTGT: thuế 0, không tra tham số. */
    NOT_DECLARED;

    /** Khóa tham số pháp lý của thuế suất ({@code vat.rate.<loại viết thường>}); {@code null} khi loại không tính thuế. */
    public @Nullable String legalParamKey() {
        return this == EXEMPT || this == NOT_DECLARED ? null : "vat.rate." + name().toLowerCase(Locale.ROOT);
    }
}
