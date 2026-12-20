package vn.mep.masterdata;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Tỷ giá hiệu lực của một ngoại tệ (ADR 0041): VND cho một đơn vị ngoại tệ, scale 4. {@code buyRate} dùng cho số dư tài sản,
 * {@code sellRate} cho số dư nợ phải trả khi đánh giá lại. {@code rateDate} là ngày của dòng tỷ giá tìm được (không sau ngày
 * hỏi).
 */
public record ExchangeRateInfo(String currency, LocalDate rateDate, BigDecimal buyRate, BigDecimal sellRate) {}
