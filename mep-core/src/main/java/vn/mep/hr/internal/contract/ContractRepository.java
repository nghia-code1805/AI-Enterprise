package vn.mep.hr.internal.contract;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.mep.platform.kernel.DocumentStatus;

/** Hợp đồng của tenant hiện tại. Gọi trong transaction của service. */
interface ContractRepository extends JpaRepository<Contract, UUID> {

    /** Nạp và tăng phiên bản ngay (sửa phụ cấp phải đổi {@code ETag} của hợp đồng). */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select c from Contract c where c.id = :id")
    Optional<Contract> findForLineEdit(@Param("id") UUID id);

    /** Mọi bản đã duyệt của một nhân viên, theo ngày hiệu lực. */
    @Query("""
            select c from Contract c
            where c.employeeId = :employeeId and c.status = vn.mep.platform.kernel.DocumentStatus.APPROVED
            order by c.effectiveFrom
            """)
    List<Contract> approvedOf(@Param("employeeId") UUID employeeId);

    /** Mọi bản đã duyệt có hiệu lực không sau {@code date}, theo nhân viên rồi theo ngày hiệu lực. */
    @Query("""
            select c from Contract c
            where c.status = vn.mep.platform.kernel.DocumentStatus.APPROVED and c.effectiveFrom <= :date
            order by c.employeeId, c.effectiveFrom
            """)
    List<Contract> approvedUpTo(@Param("date") LocalDate date);

    /** Bản đã duyệt có ngày hiệu lực lớn nhất không sau {@code date}; người gọi còn phải xét {@code endDate}. */
    @Query("""
            select c from Contract c
            where c.employeeId = :employeeId and c.status = vn.mep.platform.kernel.DocumentStatus.APPROVED
                and c.effectiveFrom <= :date
            order by c.effectiveFrom desc limit 1
            """)
    Optional<Contract> latestOn(@Param("employeeId") UUID employeeId, @Param("date") LocalDate date);

    @Query("""
            select c from Contract c
            where (:employeeId is null or c.employeeId = :employeeId) and (:status is null or c.status = :status)
                and (:orgUnitId is null or c.orgUnitId = :orgUnitId)
            """)
    Page<Contract> search(
            @Param("employeeId") @Nullable UUID employeeId,
            @Param("orgUnitId") @Nullable UUID orgUnitId,
            @Param("status") @Nullable DocumentStatus status,
            Pageable pageable);
}
