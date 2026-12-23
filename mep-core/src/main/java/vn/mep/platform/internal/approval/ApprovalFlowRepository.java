package vn.mep.platform.internal.approval;

import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Luồng duyệt của tenant hiện tại. Gọi trong transaction của service (phương thức khai báo thêm không tự mở transaction). */
public interface ApprovalFlowRepository extends JpaRepository<ApprovalFlow, UUID> {

    boolean existsByDocTypeAndName(String docType, String name);

    boolean existsByDocType(String docType);

    Optional<ApprovalFlow> findByDocTypeAndName(String docType, String name);

    Page<ApprovalFlow> findByDocType(String docType, Pageable pageable);

    /** Luồng áp dụng cho chứng từ có giá trị {@code amount}: luồng active ưu tiên cao nhất, rồi cận dưới cao nhất. */
    @Query("""
            select f from ApprovalFlow f
            where f.docType = :docType and f.active = true
              and (f.minAmount is null or f.minAmount <= :amount)
              and (f.maxAmount is null or f.maxAmount > :amount)
            order by f.priority desc, f.minAmount desc nulls last, f.id
            """)
    List<ApprovalFlow> matching(@Param("docType") String docType, @Param("amount") BigDecimal amount);

    /** Luồng áp dụng cho chứng từ không có giá trị: chỉ luồng không giới hạn giá trị. */
    @Query("""
            select f from ApprovalFlow f
            where f.docType = :docType and f.active = true and f.minAmount is null and f.maxAmount is null
            order by f.priority desc, f.id
            """)
    List<ApprovalFlow> matchingWithoutAmount(@Param("docType") String docType);

    /** Nạp luồng kèm tăng {@code version} lúc flush (đổi cấp chỉ đổi dòng cấp, không đổi dòng luồng). */
    @Lock(LockModeType.OPTIMISTIC_FORCE_INCREMENT)
    @Query("select f from ApprovalFlow f where f.id = :id")
    Optional<ApprovalFlow> findForUpdate(@Param("id") UUID id);
}
