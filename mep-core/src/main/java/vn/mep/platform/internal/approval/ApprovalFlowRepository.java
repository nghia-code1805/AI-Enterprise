package vn.mep.platform.internal.approval;

import jakarta.persistence.LockModeType;
import java.util.Collection;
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

    /** Các luồng đang dùng của những loại này; chọn luồng cho từng chứng từ ở {@link ConfiguredApprovalFlowResolver}. */
    List<ApprovalFlow> findByDocTypeInAndActiveTrue(Collection<String> docTypes);

    List<ApprovalFlow> findByActiveTrue();

    /** Nạp luồng kèm tăng {@code version} lúc flush (đổi cấp chỉ đổi dòng cấp, không đổi dòng luồng). */
    @Lock(LockModeType.OPTIMISTIC_FORCE_INCREMENT)
    @Query("select f from ApprovalFlow f where f.id = :id")
    Optional<ApprovalFlow> findForUpdate(@Param("id") UUID id);
}
