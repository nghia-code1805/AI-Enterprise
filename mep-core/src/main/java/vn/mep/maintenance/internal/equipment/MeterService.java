package vn.mep.maintenance.internal.equipment;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.maintenance.internal.MaintenanceErrorCode;
import vn.mep.maintenance.internal.MaintenanceLock;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.FieldViolation;

/** Chỉ số giờ máy của thiết bị (thiết kế GĐ 5 lát 4 mục 4). */
@Service
public class MeterService {

    private final MeterReadingRepository readings;
    private final EquipmentRepository equipment;
    private final MaintenanceLock lock;
    private final MasterDataApi masterData;
    private final PlatformApi platform;
    private final Clock clock;

    MeterService(
            MeterReadingRepository readings,
            EquipmentRepository equipment,
            MaintenanceLock lock,
            MasterDataApi masterData,
            PlatformApi platform,
            Clock clock) {
        this.readings = readings;
        this.equipment = equipment;
        this.lock = lock;
        this.masterData = masterData;
        this.platform = platform;
        this.clock = clock;
    }

    @PreAuthorize("hasAuthority('maintenance.equipment:read')")
    @Transactional(readOnly = true)
    public Page<MeterReading> page(UUID equipmentId, Pageable pageable) {
        return readings.page(find(equipmentId).requireId(), pageable);
    }

    /**
     * Ghi chỉ số.
     *
     * @param replacedFinal chỉ số cuối của đồng hồ cũ khi thay đồng hồ; {@code reading} khi đó là chỉ số đầu của đồng hồ mới
     * @throws BusinessException {@code METER_READING_INVALID}, {@code FORBIDDEN}
     */
    @PreAuthorize("hasAuthority('maintenance.equipment:update')")
    @Transactional
    public MeterReading add(
            UUID equipmentId, LocalDate readOn, BigDecimal reading, @Nullable BigDecimal replacedFinal) {
        lock.acquire();
        Equipment machine = find(equipmentId);
        masterData.requireWriteScope(
                "maintenance.equipment:update", machine.getOrgUnitId(), "thiết bị " + machine.getCode());
        MeterReading saved = record(machine, readOn, reading, replacedFinal, null);
        platform.notifyChange(EquipmentService.TOPIC, equipmentId);
        return saved;
    }

    /** Loại chỉ số gõ sai: chỉ dòng sau cùng, không gắn với phiếu bảo trì, chưa kế hoạch nào lấy làm mốc. */
    @PreAuthorize("hasAuthority('maintenance.equipment:update')")
    @Transactional
    public MeterReading markVoided(UUID equipmentId, UUID readingId, String reason) {
        lock.acquire();
        Equipment machine = find(equipmentId);
        masterData.requireWriteScope(
                "maintenance.equipment:update", machine.getOrgUnitId(), "thiết bị " + machine.getCode());
        MeterReading reading = readings.findById(readingId)
                .filter(row -> row.getEquipmentId().equals(equipmentId))
                .orElseThrow(
                        () -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy chỉ số " + readingId));
        MeterReading latest = latest(equipmentId, LocalDate.now(clock)).orElse(null);
        if (latest == null || !latest.requireId().equals(readingId)) {
            throw invalid("readingId", "Chỉ loại được chỉ số sau cùng còn hiệu lực.");
        }
        if (reading.getMaintenanceOrderId() != null || readings.usedByPlan(equipmentId, reading.getReadOn())) {
            throw invalid("readingId", "Chỉ số này là mốc của một lần bảo trì nên không loại được.");
        }
        reading.markVoided(CurrentUser.require().userId(), clock.instant(), reason);
        MeterReading saved = readings.saveAndFlush(reading);
        platform.notifyChange(EquipmentService.TOPIC, equipmentId);
        return saved;
    }

    /** Ghi chỉ số lúc hoàn thành phiếu bảo trì; người gọi đã kiểm quyền và giữ khóa. */
    @Transactional(propagation = Propagation.MANDATORY)
    public MeterReading recordForOrder(Equipment machine, LocalDate readOn, BigDecimal reading, UUID orderId) {
        return record(machine, readOn, reading, null, orderId);
    }

    /** Giờ cộng dồn ở cuối ngày {@code day}: của chỉ số gần nhất tới ngày đó; trống khi chưa có chỉ số nào. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<BigDecimal> totalHours(UUID equipmentId, LocalDate day) {
        return latest(equipmentId, day).map(MeterReading::getTotalHours);
    }

    /** Có chỉ số đọc đúng ngày {@code day}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean readOn(UUID equipmentId, LocalDate day) {
        return latest(equipmentId, day)
                .filter(row -> row.getReadOn().equals(day))
                .isPresent();
    }

    private MeterReading record(
            Equipment machine,
            LocalDate readOn,
            BigDecimal reading,
            @Nullable BigDecimal replacedFinal,
            @Nullable UUID orderId) {
        UUID id = machine.requireId();
        if (readOn.isAfter(LocalDate.now(clock))) {
            throw invalid("readOn", "Ngày đọc không được ở tương lai.");
        }
        MeterReading previous = latest(id, readOn).orElse(null);
        MeterReading next =
                readings.after(id, readOn, Limit.of(1)).stream().findFirst().orElse(null);
        if (previous == null) {
            if (next != null) {
                throw invalid("readOn", "Trước chỉ số đầu tiên (" + next.getReadOn() + ") của thiết bị.");
            }
            if (replacedFinal != null) {
                throw invalid("replacedFinal", "Thiết bị chưa có chỉ số nào nên chưa ghi thay đồng hồ được.");
            }
            return readings.saveAndFlush(new MeterReading(
                    id, readOn, Amounts.quantity(reading), null, Amounts.quantity(BigDecimal.ZERO), orderId));
        }
        if (replacedFinal != null && next != null) {
            throw invalid("readOn", "Đã có chỉ số sau ngày này nên không ghi thay đồng hồ vào giữa được.");
        }
        BigDecimal end = replacedFinal == null ? reading : replacedFinal;
        String field = replacedFinal == null ? "reading" : "replacedFinal";
        if (end.compareTo(previous.getReading()) < 0) {
            throw invalid(
                    field,
                    "Nhỏ hơn chỉ số trước đó (" + plain(previous.getReading())
                            + "). Thay đồng hồ thì ghi kèm chỉ số cuối của đồng hồ cũ.");
        }
        if (next != null) {
            BigDecimal nextReplaced = next.getReplacedFinal();
            BigDecimal ceiling = nextReplaced == null ? next.getReading() : nextReplaced;
            if (end.compareTo(ceiling) > 0) {
                throw invalid(field, "Lớn hơn chỉ số ngày " + next.getReadOn() + " (" + plain(ceiling) + ").");
            }
        }
        BigDecimal total = previous.getTotalHours().add(end).subtract(previous.getReading());
        return readings.saveAndFlush(new MeterReading(
                id,
                readOn,
                Amounts.quantity(reading),
                replacedFinal == null ? null : Amounts.quantity(replacedFinal),
                Amounts.quantity(total),
                orderId));
    }

    private Optional<MeterReading> latest(UUID equipmentId, LocalDate day) {
        return readings.upTo(equipmentId, day, Limit.of(1)).stream().findFirst();
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private static BusinessException invalid(String field, String message) {
        return new BusinessException(
                MaintenanceErrorCode.METER_READING_INVALID,
                "Chỉ số giờ máy không hợp lệ.",
                List.of(new FieldViolation(field, message)));
    }

    private Equipment find(UUID id) {
        return equipment
                .findById(id)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy thiết bị " + id));
    }
}
