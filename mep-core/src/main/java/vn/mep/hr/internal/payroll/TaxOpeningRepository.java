package vn.mep.hr.internal.payroll;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Số lũy kế đầu kỳ của tenant hiện tại. Gọi trong transaction của service. */
interface TaxOpeningRepository extends JpaRepository<TaxOpening, UUID> {

    Optional<TaxOpening> findByEmployeeIdAndTaxYear(UUID employeeId, int taxYear);
}
