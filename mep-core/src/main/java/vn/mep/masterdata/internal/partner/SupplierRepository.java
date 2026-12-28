package vn.mep.masterdata.internal.partner;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Nhà cung cấp của tenant hiện tại. Gọi trong transaction của service. */
public interface SupplierRepository extends JpaRepository<Supplier, UUID>, JpaSpecificationExecutor<Supplier> {

    boolean existsByCodeIgnoreCaseAndStatusNot(String code, PartnerStatus excluded);

    boolean existsByTaxCodeAndStatusNot(String taxCode, PartnerStatus excluded);

    boolean existsByTaxCodeAndIdNotAndStatusNot(String taxCode, UUID id, PartnerStatus excluded);

    /** Nạp và khóa dòng (FOR UPDATE): duyệt, sửa, ngừng dùng cùng một nhà cung cấp xếp hàng với nhau. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Supplier s where s.id = :id")
    Optional<Supplier> findForUpdate(UUID id);

    /** Nạp và giữ khóa chia sẻ (FOR SHARE): đối tác không bị ngừng dùng khi tài khoản ngân hàng đang được thêm vào. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select s from Supplier s where s.id = :id")
    Optional<Supplier> findForShare(UUID id);
}
