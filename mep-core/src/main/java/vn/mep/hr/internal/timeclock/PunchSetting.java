package vn.mep.hr.internal.timeclock;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Cách suy ra công từ lượt quẹt, ánh xạ {@code hr.punch_setting}: một dòng mỗi tenant, chưa có dòng thì {@link Content#DEFAULT}. */
@Entity
@Table(schema = "hr", name = "punch_setting")
@AuditTrail
public class PunchSetting extends TenantEntity {

    /**
     * Bốn số doanh nghiệp khai, đơn vị phút.
     *
     * @param graceMinutes       đi muộn, về sớm tới mức này thì coi như đúng giờ
     * @param roundingMinutes    bước làm tròn: 1, 5, 10, 15 hoặc 30
     * @param overtimeMinMinutes giờ ngoài chuẩn ít hơn mức này thì không nêu
     * @param duplicateMinutes   hai lượt gần nhau hơn mức này là quẹt lặp
     */
    public record Content(int graceMinutes, int roundingMinutes, int overtimeMinMinutes, int duplicateMinutes) {

        static final Content DEFAULT = new Content(0, 1, 30, 5);
    }

    @Column(name = "grace_minutes", nullable = false)
    private int graceMinutes;

    @Column(name = "rounding_minutes", nullable = false)
    private int roundingMinutes;

    @Column(name = "overtime_min_minutes", nullable = false)
    private int overtimeMinMinutes;

    @Column(name = "duplicate_minutes", nullable = false)
    private int duplicateMinutes;

    /** Dành cho JPA. */
    protected PunchSetting() {}

    PunchSetting(Content content) {
        change(content);
    }

    final void change(Content content) {
        this.graceMinutes = content.graceMinutes();
        this.roundingMinutes = content.roundingMinutes();
        this.overtimeMinMinutes = content.overtimeMinMinutes();
        this.duplicateMinutes = content.duplicateMinutes();
    }

    public Content content() {
        return new Content(graceMinutes, roundingMinutes, overtimeMinMinutes, duplicateMinutes);
    }
}
