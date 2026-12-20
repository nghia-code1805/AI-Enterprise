package vn.mep.masterdata.internal.currency;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.MasterDataNotFound;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/** Tỷ giá (ADR 0041); quyền {@code masterdata.exchange-rate:*} kiểm ở đây. Chỉ thêm, không sửa. */
@Service
public class ExchangeRateService {

    private static final String TOPIC = "md.exchange_rate";

    private final ExchangeRateRepository rates;
    private final CurrencyRepository currencies;
    private final PlatformApi platform;

    ExchangeRateService(ExchangeRateRepository rates, CurrencyRepository currencies, PlatformApi platform) {
        this.rates = rates;
        this.currencies = currencies;
        this.platform = platform;
    }

    /** Danh sách; có {@code currencyId} thì chỉ tỷ giá của ngoại tệ đó. */
    @PreAuthorize("hasAuthority('masterdata.exchange-rate:read')")
    @Transactional(readOnly = true)
    public Page<ExchangeRate> page(@Nullable UUID currencyId, Pageable pageable) {
        return currencyId == null ? rates.findAll(pageable) : rates.findByCurrencyId(currencyId, pageable);
    }

    @PreAuthorize("hasAuthority('masterdata.exchange-rate:read')")
    @Transactional(readOnly = true)
    public ExchangeRate get(UUID id) {
        return rates.findById(id).orElseThrow(() -> MasterDataNotFound.of("tỷ giá", id));
    }

    /** Tỷ giá hiệu lực của ngoại tệ theo mã ở {@code onDate}; chưa có thì {@code MEP-MD-EXCHANGE-RATE-NOT-FOUND}. */
    @PreAuthorize("hasAuthority('masterdata.exchange-rate:read')")
    @Transactional(readOnly = true)
    public Effective lookup(String currencyCode, LocalDate onDate) {
        Currency currency = currencies
                .findByCode(currencyCode)
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Không tìm thấy ngoại tệ \"" + currencyCode + "\""));
        ExchangeRate rate = rates.findFirstByCurrencyIdAndRateDateLessThanEqualOrderByRateDateDescSeqDesc(
                        currency.requireId(), onDate)
                .orElseThrow(() -> new BusinessException(
                        MasterDataErrorCode.EXCHANGE_RATE_NOT_FOUND,
                        "Chưa có tỷ giá " + currencyCode + " từ ngày " + onDate + " trở về trước"));
        return new Effective(currency, rate);
    }

    @PreAuthorize("hasAuthority('masterdata.exchange-rate:create')")
    @Transactional
    public ExchangeRate create(UUID currencyId, LocalDate rateDate, BigDecimal buyRate, BigDecimal sellRate) {
        validate(buyRate, sellRate);
        // FOR SHARE: ngoại tệ không bị ngừng dùng giữa lúc kiểm và lúc ghi tỷ giá.
        Currency currency = currencies
                .findForShare(currencyId)
                .orElseThrow(() -> new BusinessException(
                        MasterDataErrorCode.REFERENCE_INACTIVE, "Ngoại tệ được chọn không có trong doanh nghiệp"));
        if (currency.getStatus() != MasterStatus.ACTIVE) {
            throw new BusinessException(
                    MasterDataErrorCode.REFERENCE_INACTIVE, "Ngoại tệ " + currency.getCode() + " đã ngừng dùng");
        }
        ExchangeRate saved = rates.saveAndFlush(new ExchangeRate(
                currencyId,
                rateDate,
                buyRate.setScale(Amounts.EXCHANGE_RATE_SCALE),
                sellRate.setScale(Amounts.EXCHANGE_RATE_SCALE)));
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private static void validate(BigDecimal buyRate, BigDecimal sellRate) {
        List<FieldViolation> violations = new ArrayList<>();
        check("buyRate", buyRate, violations);
        check("sellRate", sellRate, violations);
        if (violations.isEmpty() && sellRate.compareTo(buyRate) < 0) {
            violations.add(new FieldViolation("sellRate", "Giá bán không được nhỏ hơn giá mua"));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(MasterDataErrorCode.EXCHANGE_RATE_INVALID, "Tỷ giá không hợp lệ", violations);
        }
    }

    private static void check(String field, BigDecimal value, List<FieldViolation> violations) {
        if (value.signum() <= 0) {
            violations.add(new FieldViolation(field, "Tỷ giá phải lớn hơn 0"));
        } else if (value.stripTrailingZeros().scale() > Amounts.EXCHANGE_RATE_SCALE) {
            violations.add(new FieldViolation(field, "Tỷ giá tối đa " + Amounts.EXCHANGE_RATE_SCALE + " chữ số lẻ"));
        }
    }

    /** Tỷ giá hiệu lực kèm ngoại tệ của nó. */
    public record Effective(Currency currency, ExchangeRate rate) {}
}
