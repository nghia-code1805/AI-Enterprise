package vn.mep.masterdata.internal.currency;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

/** Tỷ giá của tenant hiện tại. Gọi trong transaction của service. */
public interface ExchangeRateRepository extends JpaRepository<ExchangeRate, UUID> {

    Page<ExchangeRate> findByCurrencyId(UUID currencyId, Pageable pageable);

    /**
     * Tỷ giá hiệu lực ở {@code onDate}: dòng có ngày lớn nhất không sau ngày hỏi; cùng ngày thì dòng ghi sau cùng (cột {@code seq}
     * identity, không dùng id UUID v7 vì nhiều bản core-api có đồng hồ lệch nhau), nên nhập lại tỷ giá cùng ngày thay dòng cũ.
     */
    Optional<ExchangeRate> findFirstByCurrencyIdAndRateDateLessThanEqualOrderByRateDateDescSeqDesc(
            UUID currencyId, LocalDate onDate);
}
