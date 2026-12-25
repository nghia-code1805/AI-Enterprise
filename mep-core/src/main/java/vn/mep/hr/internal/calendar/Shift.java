package vn.mep.hr.internal.calendar;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalTime;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Ca làm việc, ánh xạ {@code hr.shift}. Mã không đổi sau khi tạo; không xóa, ngừng dùng bằng trạng thái. */
@Entity
@Table(schema = "hr", name = "shift")
@AuditTrail
public class Shift extends TenantEntity {

    /**
     * Nội dung ca.
     *
     * @param breakStart    giờ bắt đầu nghỉ giữa ca; cần để suy ra công từ lượt quẹt thẻ (ADR 0062)
     * @param endTime       không sau {@code startTime} là ca qua nửa đêm
     * @param standardHours giờ chuẩn được tính công của ca
     * @param nightHours    phần giờ chuẩn làm ban đêm
     * @param defaultShift  ca điền sẵn vào bảng công; mỗi tenant tối đa một ca
     */
    public record Content(
            String name,
            LocalTime startTime,
            LocalTime endTime,
            int breakMinutes,
            @Nullable LocalTime breakStart,
            BigDecimal standardHours,
            BigDecimal nightHours,
            boolean defaultShift,
            ShiftStatus status) {}

    @Column(name = "code", nullable = false, updatable = false, length = 20)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name = "";

    @Column(name = "start_time", nullable = false)
    private LocalTime startTime = LocalTime.MIDNIGHT;

    @Column(name = "end_time", nullable = false)
    private LocalTime endTime = LocalTime.MIDNIGHT;

    @Column(name = "break_minutes", nullable = false)
    private int breakMinutes;

    @Column(name = "break_start")
    private @Nullable LocalTime breakStart;

    @Column(name = "standard_hours", nullable = false, precision = 19, scale = 4)
    private BigDecimal standardHours = BigDecimal.ZERO;

    @Column(name = "night_hours", nullable = false, precision = 19, scale = 4)
    private BigDecimal nightHours = BigDecimal.ZERO;

    @Column(name = "is_default", nullable = false)
    private boolean defaultShift;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private ShiftStatus status = ShiftStatus.ACTIVE;

    /** Dành cho JPA. */
    protected Shift() {
        this.code = "";
    }

    Shift(String code, Content content) {
        this.code = code;
        change(content);
    }

    final void change(Content content) {
        this.name = content.name();
        this.startTime = content.startTime();
        this.endTime = content.endTime();
        this.breakMinutes = content.breakMinutes();
        this.breakStart = content.breakStart();
        this.standardHours = Amounts.quantity(content.standardHours());
        this.nightHours = Amounts.quantity(content.nightHours());
        this.defaultShift = content.defaultShift();
        this.status = content.status();
    }

    public String getCode() {
        return code;
    }

    public Content content() {
        return new Content(
                name, startTime, endTime, breakMinutes, breakStart, standardHours, nightHours, defaultShift, status);
    }
}
