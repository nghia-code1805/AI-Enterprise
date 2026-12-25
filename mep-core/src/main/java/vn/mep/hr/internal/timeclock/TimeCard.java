package vn.mep.hr.internal.timeclock;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Thẻ chấm công của một nhân viên trong một khoảng ngày, ánh xạ {@code hr.time_card}. Đổi người thì đóng thẻ rồi gán dòng mới. */
@Entity
@Table(schema = "hr", name = "time_card")
@AuditTrail
public class TimeCard extends TenantEntity {

    @Column(name = "card_no", nullable = false, updatable = false, length = 50)
    private String cardNo;

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId;

    @Column(name = "valid_from", nullable = false)
    private LocalDate validFrom;

    @Column(name = "valid_to")
    private @Nullable LocalDate validTo;

    /** Dành cho JPA. */
    protected TimeCard() {
        this.cardNo = "";
        this.employeeId = new UUID(0L, 0L);
        this.validFrom = LocalDate.EPOCH;
    }

    TimeCard(String cardNo, UUID employeeId, LocalDate validFrom, @Nullable LocalDate validTo) {
        this.cardNo = cardNo;
        this.employeeId = employeeId;
        this.validFrom = validFrom;
        this.validTo = validTo;
    }

    void change(LocalDate from, @Nullable LocalDate to) {
        this.validFrom = from;
        this.validTo = to;
    }

    /** Thẻ còn dùng ở {@code date}. */
    boolean covers(LocalDate date) {
        return !date.isBefore(validFrom) && (validTo == null || !date.isAfter(validTo));
    }

    public String getCardNo() {
        return cardNo;
    }

    public UUID getEmployeeId() {
        return employeeId;
    }

    public LocalDate getValidFrom() {
        return validFrom;
    }

    public @Nullable LocalDate getValidTo() {
        return validTo;
    }
}
