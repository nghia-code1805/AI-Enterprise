package vn.mep.hr.internal.pin;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** PIN của tenant hiện tại. Gọi trong transaction của service. */
interface EmployeePinRepository extends JpaRepository<EmployeePin, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from EmployeePin p where p.employeeId = :employeeId")
    Optional<EmployeePin> findForUpdate(@Param("employeeId") UUID employeeId);
}
