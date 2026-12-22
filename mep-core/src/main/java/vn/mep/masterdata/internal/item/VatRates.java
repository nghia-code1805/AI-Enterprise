package vn.mep.masterdata.internal.item;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.springframework.stereotype.Component;
import vn.mep.masterdata.VatCategory;
import vn.mep.platform.LegalParamValue;
import vn.mep.platform.PlatformApi;

/**
 * Tra thuế suất GTGT theo loại thuế và ngày chứng từ (GĐ 2, D-19) cho {@code MasterDataApi.vatRate}: thuế suất là tham số pháp
 * lý (nguyên tắc 4), không viết cứng. Loại không tính thuế trả 0 mà không tra.
 */
@Component
public class VatRates {

    private final PlatformApi platform;

    VatRates(PlatformApi platform) {
        this.platform = platform;
    }

    public BigDecimal rate(VatCategory category, LocalDate onDate) {
        String key = category.legalParamKey();
        if (key == null) {
            return BigDecimal.ZERO;
        }
        LegalParamValue value = platform.legalParam(key, null, onDate);
        if (value.unit() != LegalParamValue.Unit.PERCENT) {
            // Một khóa giữ một đơn vị (ADR 0027): khóa thuế suất ghi đơn vị khác là lỗi dữ liệu của bên vận hành.
            throw new IllegalStateException(
                    "Tham số " + key + " phải có đơn vị PERCENT, đang là " + value.unit() + ".");
        }
        return value.value();
    }
}
