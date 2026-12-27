package vn.mep.accounting.internal.disposal;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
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

/** Chứng từ ghi giảm của tenant hiện tại. Gọi trong transaction của service. */
interface AssetDisposalRepository extends JpaRepository<AssetDisposal, UUID> {

    /** Nạp để <b>sửa dòng</b>: khóa {@code PESSIMISTIC_FORCE_INCREMENT}, đã tăng {@code version} một lần. */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select d from AssetDisposal d where d.id = :id")
    Optional<AssetDisposal> findForLineEdit(@Param("id") UUID id);

    /** Nạp và khóa dòng ({@code FOR UPDATE}): hai người không cùng lập phiếu đảo. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from AssetDisposal d where d.id = :id")
    Optional<AssetDisposal> findForUpdate(@Param("id") UUID id);

    Optional<AssetDisposal> findByReversalOfId(UUID reversalOfId);

    @Query("""
            select d from AssetDisposal d
            where d.docDate between :from and :to and (:status is null or d.status = :status) and (:kind is null or d.kind = :kind)
              and (:missingInvoice = false or (
                d.kind = vn.mep.accounting.internal.disposal.AssetDisposalKind.SALE
                and d.status = vn.mep.platform.kernel.DocumentStatus.POSTED and d.reversalOfId is null
                and not exists (select 1 from AssetDisposal r
                    where r.reversalOfId = d.id and r.status = vn.mep.platform.kernel.DocumentStatus.POSTED)
                and not exists (select 1 from AssetDisposalInvoice i where i.assetDisposalId = d.id and i.removedAt is null
                    and i.docType = vn.mep.accounting.internal.disposal.DisposalInvoiceType.SALES_INVOICE)))
            """)
    Page<AssetDisposal> page(
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            @Param("status") @Nullable DocumentStatus status,
            @Param("kind") @Nullable AssetDisposalKind kind,
            @Param("missingInvoice") boolean missingInvoice,
            Pageable pageable);

    /** Số chứng từ chưa ghi sổ có ngày trong {@code [from, to]} (chặn khóa kỳ). */
    @Query("select count(d) from AssetDisposal d where d.docDate between :from and :to and d.status <> :posted")
    long countUnpostedBetween(
            @Param("from") LocalDate from, @Param("to") LocalDate to, @Param("posted") DocumentStatus posted);
}
