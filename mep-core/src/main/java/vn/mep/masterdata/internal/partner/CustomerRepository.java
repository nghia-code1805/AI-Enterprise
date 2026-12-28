package vn.mep.masterdata.internal.partner;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Khách hàng của tenant hiện tại. Gọi trong transaction của service. */
public interface CustomerRepository extends JpaRepository<Customer, UUID>, JpaSpecificationExecutor<Customer> {

    boolean existsByCodeIgnoreCaseAndStatusNot(String code, PartnerStatus excluded);

    boolean existsByTaxCodeAndStatusNot(String taxCode, PartnerStatus excluded);

    boolean existsByTaxCodeAndIdNotAndStatusNot(String taxCode, UUID id, PartnerStatus excluded);

    /** Nạp và khóa dòng (FOR UPDATE): duyệt, sửa, ngừng dùng cùng một khách hàng xếp hàng với nhau. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Customer c where c.id = :id")
    Optional<Customer> findForUpdate(UUID id);

    /** Nạp và giữ khóa chia sẻ (FOR SHARE): đối tác không bị ngừng dùng khi tài khoản ngân hàng đang được thêm vào. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select c from Customer c where c.id = :id")
    Optional<Customer> findForShare(UUID id);
}
