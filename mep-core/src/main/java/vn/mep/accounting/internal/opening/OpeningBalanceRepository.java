package vn.mep.accounting.internal.opening;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.mep.platform.kernel.DocumentStatus;

interface OpeningBalanceRepository extends JpaRepository<OpeningBalance, UUID> {

    /** Chứng từ số dư đầu kỳ của tenant (tối đa một, chỉ mục {@code opening_balance_tenant_uq}). */
    @Query("select o from OpeningBalance o")
    Optional<OpeningBalance> findOfTenant();

    /** Nạp để thay dòng: tăng {@code version} của gốc (ETag) và xếp hàng hai lần nạp tệp đồng thời. */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select o from OpeningBalance o where o.id = :id")
    Optional<OpeningBalance> findForLineEdit(@Param("id") UUID id);

    @Query("select count(o) from OpeningBalance o where o.docDate between :from and :to and o.status <> :posted")
    long countUnpostedBetween(
            @Param("from") LocalDate from, @Param("to") LocalDate to, @Param("posted") DocumentStatus posted);
}
