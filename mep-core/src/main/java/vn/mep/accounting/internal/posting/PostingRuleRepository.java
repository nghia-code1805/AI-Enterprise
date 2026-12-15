package vn.mep.accounting.internal.posting;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface PostingRuleRepository extends JpaRepository<PostingRule, UUID> {

    /**
     * Quy tắc để sửa: khóa dòng và tăng {@code version} (ETag) ngay lúc nạp, nên ETag tăng cả khi chỉ bộ dòng đổi và phản hồi
     * mang đúng phiên bản sau cùng. Đã tăng một lần, nên người gọi so {@code If-Match + 1}.
     */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select r from PostingRule r where r.id = :id")
    Optional<PostingRule> findForUpdate(@Param("id") UUID id);

    /** Các quy tắc đang dùng của mã sự kiện có hiệu lực không sau {@code date}, mới nhất trước. */
    @Query("""
            select r from PostingRule r
            where r.eventCode = :eventCode and r.status = vn.mep.accounting.internal.posting.PostingRuleStatus.ACTIVE
              and r.effectiveFrom <= :date
            order by r.effectiveFrom desc
            """)
    List<PostingRule> findApplicable(
            @Param("eventCode") String eventCode, @Param("date") LocalDate date, Pageable limit);

    boolean existsByEventCodeAndEffectiveFrom(String eventCode, LocalDate effectiveFrom);

    /** Tenant đã có quy tắc (ở mọi trạng thái, mọi ngày hiệu lực) cho mã sự kiện: nạp quy tắc mặc định bỏ qua. */
    boolean existsByEventCode(String eventCode);

    Page<PostingRule> findByEventCode(String eventCode, Pageable pageable);
}
