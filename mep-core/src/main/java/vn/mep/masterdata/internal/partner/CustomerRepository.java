package vn.mep.masterdata.internal.partner;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Khách hàng của tenant hiện tại. Gọi trong transaction của service. */
public interface CustomerRepository extends JpaRepository<Customer, UUID> {

    boolean existsByCodeIgnoreCase(String code);

    boolean existsByTaxCode(String taxCode);

    boolean existsByTaxCodeAndIdNot(String taxCode, UUID id);

    Page<Customer> findByStatus(PartnerStatus status, Pageable pageable);

    /** Nạp và khóa dòng (FOR UPDATE): duyệt, sửa, ngừng dùng cùng một khách hàng xếp hàng với nhau. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Customer c where c.id = :id")
    Optional<Customer> findForUpdate(UUID id);
}
