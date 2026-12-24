package vn.mep.hr.internal.personnel;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Người phụ thuộc của tenant hiện tại. Gọi trong transaction của service. */
interface DependentRepository extends JpaRepository<Dependent, UUID> {

    @Query("select d from Dependent d where d.employeeId = :employeeId order by d.fromMonth, d.fullName, d.id")
    List<Dependent> ofEmployee(@Param("employeeId") UUID employeeId);

    /**
     * Dòng khác {@code self} của cùng một người (trùng mã số thuế hoặc số giấy tờ; số định danh có thể nằm ở một trong hai trường) có
     * tháng giảm trừ giao với khoảng đã cho. Trường không khai truyền chuỗi rỗng.
     */
    @Query("""
            select d from Dependent d
            where d.id <> :self
                and (lower(d.taxCode) in (lower(:taxCode), lower(:idNo)) or lower(d.idNo) in (lower(:taxCode), lower(:idNo)))
                and d.fromMonth <= :to and (d.toMonth is null or d.toMonth >= :from)
            """)
    List<Dependent> overlapping(
            @Param("self") UUID self,
            @Param("taxCode") String taxCode,
            @Param("idNo") String idNo,
            @Param("from") LocalDate from,
            @Param("to") LocalDate to);
}
