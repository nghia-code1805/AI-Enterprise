package vn.mep.masterdata.internal.currency;

import java.time.LocalDate;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.CurrencyInfo;
import vn.mep.masterdata.ExchangeRateInfo;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.kernel.BusinessException;

/**
 * Phần ngoại tệ và tỷ giá của {@code MasterDataApi} cho module khác (ADR 0041); {@code PartnerDirectory} là bean cài đặt duy
 * nhất của interface đó và ủy quyền sang đây. Tham gia transaction của người gọi. Ngoại tệ đọc {@code FOR SHARE} như các hàm khác;
 * tỷ giá không khóa vì bảng chỉ thêm (không có dòng nào đổi) và {@code mep_app} không có quyền {@code update} mà khóa dòng đòi.
 */
@Component
public class CurrencyReader {

    private final JdbcClient jdbc;

    CurrencyReader(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Ngoại tệ ở mọi trạng thái (không khóa): dùng khi chỉ lặp lại tham chiếu đã ghi, như bút toán đảo hay đánh giá lại số dư của
     * loại tiền đã ngừng dùng (ADR 0041); tham chiếu mới luôn dùng {@link #usableCurrency}.
     */
    @Transactional
    public Optional<CurrencyInfo> currency(String code) {
        return jdbc.sql("select code, minor_units from md.currency where code = :code")
                .param("code", code)
                .query((rs, rowNum) -> new CurrencyInfo(rs.getString("code"), rs.getInt("minor_units")))
                .optional();
    }

    @Transactional
    public Optional<CurrencyInfo> usableCurrency(String code) {
        return jdbc.sql("select code, minor_units from md.currency where code = :code and status = :status for share")
                .param("code", code)
                .param("status", MasterStatus.ACTIVE.name())
                .query((rs, rowNum) -> new CurrencyInfo(rs.getString("code"), rs.getInt("minor_units")))
                .optional();
    }

    /**
     * Tỷ giá hiệu lực ở {@code onDate}, ở mọi trạng thái của ngoại tệ (số dư đã ghi vẫn phải đánh giá lại được khi loại tiền đã
     * ngừng dùng).
     *
     * @throws BusinessException {@code MEP-MD-EXCHANGE-RATE-NOT-FOUND} khi chưa có tỷ giá nào từ {@code onDate} trở về trước
     */
    @Transactional
    public ExchangeRateInfo exchangeRate(String code, LocalDate onDate) {
        return jdbc.sql("""
                        select c.code, r.rate_date, r.seq, r.buy_rate, r.sell_rate
                        from md.exchange_rate r join md.currency c on c.tenant_id = r.tenant_id and c.id = r.currency_id
                        where c.code = :code and r.rate_date <= :onDate
                        order by r.rate_date desc, r.seq desc
                        limit 1
                        """)
                .param("code", code)
                .param("onDate", onDate)
                .query((rs, rowNum) -> new ExchangeRateInfo(
                        rs.getString("code"),
                        rs.getObject("rate_date", LocalDate.class),
                        rs.getLong("seq"),
                        rs.getBigDecimal("buy_rate"),
                        rs.getBigDecimal("sell_rate")))
                .optional()
                .orElseThrow(() -> new BusinessException(
                        MasterDataErrorCode.EXCHANGE_RATE_NOT_FOUND,
                        "Chưa có tỷ giá " + code + " từ ngày " + onDate + " trở về trước"));
    }
}
