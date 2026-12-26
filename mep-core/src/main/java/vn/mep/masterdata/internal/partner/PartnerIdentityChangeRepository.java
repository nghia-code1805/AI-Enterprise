package vn.mep.masterdata.internal.partner;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Đề nghị sửa tên, mã số thuế đối tác của tenant hiện tại. Gọi trong transaction của service. */
public interface PartnerIdentityChangeRepository extends JpaRepository<PartnerIdentityChange, UUID> {

    /** {@code customers}, {@code suppliers}: người xem được thấy đề nghị của bên nào. Tham số {@code null} là không lọc. */
    @Query("""
            select c from PartnerIdentityChange c
            where (:status is null or c.status = :status)
              and (:partnerId is null or c.customerId = :partnerId or c.supplierId = :partnerId)
              and ((:customers = true and c.customerId is not null) or (:suppliers = true and c.supplierId is not null))
            """)
    Page<PartnerIdentityChange> search(
            @Nullable IdentityChangeStatus status,
            @Nullable UUID partnerId,
            boolean customers,
            boolean suppliers,
            Pageable pageable);

    @Query("""
            select count(c) > 0 from PartnerIdentityChange c
            where (c.customerId = :partnerId or c.supplierId = :partnerId)
              and c.status = vn.mep.masterdata.internal.partner.IdentityChangeStatus.PENDING
            """)
    boolean existsPending(UUID partnerId);

    /** Nạp và khóa dòng (FOR UPDATE), sau khi đã khóa dòng đối tác. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from PartnerIdentityChange c where c.id = :id")
    Optional<PartnerIdentityChange> findForUpdate(UUID id);
}
