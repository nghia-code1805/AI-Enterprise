package vn.mep.hr.internal.personnel;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Tài khoản nhận lương của tenant hiện tại. Gọi trong transaction của service. */
interface EmployeeBankAccountRepository extends JpaRepository<EmployeeBankAccount, UUID> {

    @Query("select a from EmployeeBankAccount a where a.employeeId = :employeeId order by a.createdAt desc, a.id desc")
    List<EmployeeBankAccount> ofEmployee(@Param("employeeId") UUID employeeId);

    @Query("""
            select a from EmployeeBankAccount a
            where a.employeeId = :employeeId and a.status = vn.mep.hr.internal.personnel.EmployeeStatus.ACTIVE
            """)
    Optional<EmployeeBankAccount> inUse(@Param("employeeId") UUID employeeId);
}
