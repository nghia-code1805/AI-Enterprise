package vn.mep.hr.internal.calendar;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.LocalDate;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Ngày lễ hưởng nguyên lương, ánh xạ {@code hr.holiday}; không sửa, sai thì xóa rồi thêm lại. */
@Entity
@Table(schema = "hr", name = "holiday")
@AuditTrail
public class Holiday extends TenantEntity {

    @Column(name = "holiday_date", nullable = false, updatable = false)
    private LocalDate holidayDate;

    @Column(name = "name", nullable = false, updatable = false, length = 200)
    private String name;

    /** Dành cho JPA. */
    protected Holiday() {
        this.holidayDate = LocalDate.EPOCH;
        this.name = "";
    }

    Holiday(LocalDate holidayDate, String name) {
        this.holidayDate = holidayDate;
        this.name = name;
    }

    public LocalDate getHolidayDate() {
        return holidayDate;
    }

    public String getName() {
        return name;
    }
}
