package vn.mep.maintenance.internal.downtime;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.maintenance.internal.MaintenanceErrorCode;
import vn.mep.maintenance.internal.UsageStatus;
import vn.mep.maintenance.internal.equipment.Equipment;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.FieldViolation;

/** Luật và lần ghi chung của lần dừng máy, cho văn phòng ({@link DowntimeService}) và cho trạm. Không kiểm quyền: người gọi đã kiểm và đã giữ khóa. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class DowntimeLedger {

    static final String TOPIC = "mnt.downtime";

    /** Thay cho "chưa kết thúc" và "không lọc ngày cuối" trong câu truy vấn. */
    static final Instant FAR_FUTURE = Instant.parse("9999-12-31T00:00:00Z");

    private static final BigDecimal SECONDS_PER_HOUR = BigDecimal.valueOf(3600);
    private static final DateTimeFormatter MOMENT = DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy");

    private final DowntimeRepository downtimes;
    private final PlatformApi platform;
    private final Clock clock;

    DowntimeLedger(DowntimeRepository downtimes, PlatformApi platform, Clock clock) {
        this.downtimes = downtimes;
        this.platform = platform;
        this.clock = clock;
    }

    /** Số giờ đồng hồ, làm tròn cùng cách với giờ mất: 10 phút là 0,1667 ở cả hai phía. */
    static BigDecimal clockHours(Instant from, Instant to) {
        return Amounts.divide(
                BigDecimal.valueOf(Duration.between(from, to).toSeconds()), SECONDS_PER_HOUR, Amounts.QUANTITY_SCALE);
    }

    /** @throws BusinessException {@code DOWNTIME_INVALID}, {@code DOWNTIME_OVERLAP} */
    void requireValid(Equipment machine, Downtime.Content content, UUID id) {
        List<FieldViolation> violations = violations(machine, content);
        if (!violations.isEmpty()) {
            throw invalid(violations);
        }
        Instant end = content.endedAt();
        downtimes
                .overlapping(machine.requireId(), id, content.startedAt(), end == null ? FAR_FUTURE : end, Limit.of(1))
                .stream()
                .findFirst()
                .ifPresent(other -> {
                    throw new BusinessException(
                            MaintenanceErrorCode.DOWNTIME_OVERLAP,
                            "Thiết bị " + machine.getCode() + " đã có lần dừng từ " + moment(other.getStartedAt())
                                    + (other.getEndedAt() == null
                                            ? " chưa kết thúc."
                                            : " đến " + moment(other.getEndedAt()) + "."));
                });
    }

    private List<FieldViolation> violations(Equipment machine, Downtime.Content content) {
        List<FieldViolation> violations = new ArrayList<>();
        Instant now = clock.instant();
        Instant start = content.startedAt();
        Instant end = content.endedAt();
        BigDecimal lost = content.lostHours();
        if (start.isAfter(now)) {
            violations.add(new FieldViolation("startedAt", "Giờ bắt đầu chưa tới."));
        }
        if (end == null) {
            if (lost != null) {
                violations.add(new FieldViolation("lostHours", "Chỉ nhập giờ mất khi máy đã chạy lại."));
            }
            if (machine.getStatus() != UsageStatus.ACTIVE) {
                violations.add(
                        new FieldViolation("endedAt", "Thiết bị đã ngừng dùng nên lần dừng phải có giờ kết thúc."));
            }
        } else if (!end.isAfter(start)) {
            violations.add(new FieldViolation("endedAt", "Giờ kết thúc phải sau giờ bắt đầu."));
        } else {
            if (end.isAfter(now)) {
                violations.add(new FieldViolation("endedAt", "Giờ kết thúc chưa tới."));
            }
            if (lost == null) {
                violations.add(new FieldViolation("lostHours", "Phải nhập giờ mất sản xuất, có thể là 0."));
            } else if (lost.compareTo(clockHours(start, end)) > 0) {
                violations.add(new FieldViolation("lostHours", "Giờ mất không được quá số giờ đồng hồ của lần dừng."));
            }
        }
        Instant expected = content.expectedEndAt();
        if (expected != null && !expected.isAfter(start)) {
            violations.add(new FieldViolation("expectedEndAt", "Giờ dự kiến chạy lại phải sau giờ bắt đầu dừng."));
        }
        if (content.reason() == DowntimeReason.OTHER && content.note() == null) {
            violations.add(new FieldViolation("note", "Lý do khác thì phải ghi chú."));
        }
        return violations;
    }

    static BusinessException invalid(List<FieldViolation> violations) {
        return new BusinessException(
                MaintenanceErrorCode.DOWNTIME_INVALID, "Lần dừng máy có " + violations.size() + " lỗi.", violations);
    }

    Downtime save(Downtime changed) {
        Downtime saved = downtimes.saveAndFlush(changed);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private String moment(Instant at) {
        return MOMENT.format(at.atZone(clock.getZone()));
    }
}
