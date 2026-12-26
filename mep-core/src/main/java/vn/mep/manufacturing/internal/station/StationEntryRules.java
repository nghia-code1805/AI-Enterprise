package vn.mep.manufacturing.internal.station;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.manufacturing.MachineAvailability;
import vn.mep.manufacturing.MachineAvailability.Machine;
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.manufacturing.internal.ManufacturingLocks;
import vn.mep.manufacturing.internal.order.OperationOutput;
import vn.mep.manufacturing.internal.workcenter.CenterCalendar.WorkedShift;
import vn.mep.manufacturing.internal.workcenter.CenterCalendars;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.FieldViolation;

/** Điều kiện chung của một dòng việc, do công nhân bấm hay quản đốc bổ sung. Không kiểm quyền: người gọi đã kiểm. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class StationEntryRules {

    private final JdbcClient jdbc;
    private final OperationOutput output;
    private final CenterCalendars calendars;
    private final MachineAvailability availability;
    private final ManufacturingLocks locks;
    private final Clock clock;

    StationEntryRules(
            JdbcClient jdbc,
            OperationOutput output,
            CenterCalendars calendars,
            MachineAvailability availability,
            ManufacturingLocks locks,
            Clock clock) {
        this.jdbc = jdbc;
        this.output = output;
        this.calendars = calendars;
        this.availability = availability;
        this.locks = locks;
        this.clock = clock;
    }

    /** Việc của một người ghi lần lượt: công nhân mở phiên được ở hai trạm, quản đốc sửa được cùng lúc. Lấy trước khóa của lệnh. */
    void lockWorker(UUID employeeId) {
        locks.lock(StationWorkService.TOPIC + "/" + employeeId);
    }

    /** Trung tâm công việc làm công đoạn này; rỗng khi không có công đoạn. */
    Optional<UUID> centerOf(UUID operationId) {
        return jdbc.sql("select work_center_id from mfg.production_order_operation where id = :id")
                .param("id", operationId)
                .query(UUID.class)
                .optional();
    }

    /**
     * Công đoạn của một lệnh đang mở; giữ khóa đầu lệnh tới hết transaction để lệnh không bị đóng giữa chừng.
     *
     * @throws BusinessException {@code STATION_ENTRY_INVALID}, {@code ORDER_NOT_OPEN}
     */
    OperationOutput.Operation openOperation(UUID operationId) {
        UUID orderId = jdbc.sql("select production_order_id from mfg.production_order_operation where id = :id")
                .param("id", operationId)
                .query(UUID.class)
                .optional()
                .orElseThrow(() -> invalid("operationId", "Không có công đoạn này trên lệnh nào."));
        // Lần đóng lệnh đang chạy phải xong trước rồi mới đọc trạng thái.
        output.lock(Set.of(orderId));
        OperationOutput.Operation operation =
                output.operations(Set.of(operationId)).get(operationId);
        if (operation == null || !operation.open()) {
            throw new BusinessException(
                    ManufacturingErrorCode.ORDER_NOT_OPEN, "Lệnh sản xuất chưa duyệt hoặc đã đóng.");
        }
        return operation;
    }

    /** Máy đã chọn; trống khi trung tâm chưa khai máy. @throws BusinessException {@code STATION_ENTRY_INVALID} */
    @Nullable
    Machine machine(UUID centerId, @Nullable UUID equipmentId) {
        List<Machine> machines = availability.machines(Set.of(centerId));
        if (equipmentId == null) {
            if (!machines.isEmpty()) {
                throw invalid("equipmentId", "Hãy chọn máy.");
            }
            return null;
        }
        return machines.stream()
                .filter(machine -> machine.id().equals(equipmentId))
                .findFirst()
                .orElseThrow(() -> invalid("equipmentId", "Máy không thuộc trung tâm này hoặc đã ngừng dùng."));
    }

    /** Ngày và ca của việc bắt đầu lúc {@code at}. @throws BusinessException {@code STATION_ENTRY_INVALID} */
    WorkedShift shiftAt(UUID centerId, Instant at) {
        LocalDateTime local = LocalDateTime.ofInstant(at, clock.getZone());
        return calendars
                .of(
                        centerId,
                        local.toLocalDate().minusDays(1),
                        local.toLocalDate().plusDays(1))
                .flatMap(calendar -> calendar.shiftAt(local))
                .orElseThrow(() -> invalid(
                        "operationId", "Không xác định được ca làm việc; hãy khai năng lực của trung tâm công việc."));
    }

    static BusinessException invalid(String field, String message) {
        return invalid(List.of(new FieldViolation(field, message)));
    }

    static BusinessException invalid(List<FieldViolation> violations) {
        return new BusinessException(ManufacturingErrorCode.STATION_ENTRY_INVALID, "Chưa ghi được việc.", violations);
    }
}
