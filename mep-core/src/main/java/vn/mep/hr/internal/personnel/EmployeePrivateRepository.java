package vn.mep.hr.internal.personnel;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Dữ liệu cá nhân của nhân viên trong tenant hiện tại. Gọi trong transaction của service. */
interface EmployeePrivateRepository extends JpaRepository<EmployeePrivate, UUID> {

    @Query("select p from EmployeePrivate p where p.employeeId = :employeeId")
    Optional<EmployeePrivate> ofEmployee(@Param("employeeId") UUID employeeId);
}
