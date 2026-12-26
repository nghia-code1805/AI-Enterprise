package vn.mep.manufacturing.internal.station;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.manufacturing.MachineAvailability.Machine;
import vn.mep.manufacturing.MachineStops;
import vn.mep.manufacturing.internal.station.StationQueue.QueuedOperation;
import vn.mep.platform.kernel.ETags;

/**
 * Các đường của màn hình trạm ({@code /api/station}, ADR 0066). Trạm tìm theo tài khoản đang đăng nhập. Nhận diện và đổi PIN là {@code PUT}:
 * thân {@code POST} để lại mã băm SHA-256 trong bảng chống gửi trùng, dò ra PIN sáu số được ngay.
 */
@RestController
@Profile("api")
@RequestMapping("/api/station")
public class StationWorkController {

    private static final String PIN_PATTERN = "^[0-9]{6}$";

    private final StationSessionService sessions;
    private final StationWorkService work;

    StationWorkController(StationSessionService sessions, StationWorkService work) {
        this.sessions = sessions;
        this.work = work;
    }

    @GetMapping("/operations")
    public List<StationOperationView> operations() {
        return work.operations().stream().map(StationWorkController::view).toList();
    }

    @GetMapping("/machines")
    public List<StationMachineView> machines() {
        return work.machines().stream().map(StationWorkController::view).toList();
    }

    @PutMapping("/sessions/{sessionId}")
    public StationSessionView signIn(@PathVariable UUID sessionId, @Valid @RequestBody StationSignInRequest request) {
        StationSessionService.SignedIn signedIn = sessions.signIn(sessionId, request.cardNo(), request.pin());
        return new StationSessionView(
                signedIn.session().requireId(),
                signedIn.employee().code(),
                signedIn.employee().fullName(),
                signedIn.session().isPinChangeRequired(),
                signedIn.session().expiresAt());
    }

    @PutMapping("/sessions/{sessionId}/pin")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePin(@PathVariable UUID sessionId, @Valid @RequestBody StationPinRequest request) {
        sessions.changePin(sessionId, request.currentPin(), request.newPin());
    }

    @DeleteMapping("/sessions/{sessionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void signOut(@PathVariable UUID sessionId) {
        sessions.signOut(sessionId);
    }

    @GetMapping("/sessions/{sessionId}/entries")
    public List<StationEntryView> entries(@PathVariable UUID sessionId) {
        return work.own(sessionId).stream().map(StationWorkController::view).toList();
    }

    @PostMapping("/sessions/{sessionId}/entries")
    public ResponseEntity<StationEntryView> start(
            @PathVariable UUID sessionId, @Valid @RequestBody StationStartRequest request) {
        StationEntry entry = work.start(sessionId, request.operationId(), request.equipmentId());
        return ResponseEntity.status(HttpStatus.CREATED).eTag(ETags.of(entry)).body(view(entry));
    }

    @PostMapping("/sessions/{sessionId}/entries/{entryId}/finish")
    public ResponseEntity<StationRecordedView> finish(
            @PathVariable UUID sessionId,
            @PathVariable UUID entryId,
            @Valid @RequestBody StationQuantityRequest request) {
        return recorded(work.finish(sessionId, entryId, request.goodQuantity(), request.rejectedQuantity()));
    }

    @PutMapping("/sessions/{sessionId}/entries/{entryId}")
    public ResponseEntity<StationRecordedView> correct(
            @PathVariable UUID sessionId,
            @PathVariable UUID entryId,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody StationQuantityRequest request) {
        return recorded(work.correct(
                sessionId, entryId, ETags.parseIfMatch(ifMatch), request.goodQuantity(), request.rejectedQuantity()));
    }

    /** Báo máy dừng từ bây giờ; lý do {@code OTHER} thì phải ghi chú. */
    @PostMapping("/sessions/{sessionId}/machine-stops")
    public StationMachineView stop(@PathVariable UUID sessionId, @Valid @RequestBody StationStopRequest request) {
        String note = request.note();
        return view(work.stopMachine(
                sessionId,
                request.equipmentId(),
                request.reason(),
                note == null || note.isBlank() ? null : note.strip()));
    }

    /** Báo máy chạy lại; giờ mất tính theo ca của trung tâm. */
    @PostMapping("/sessions/{sessionId}/machine-stops/{equipmentId}/resume")
    public StationMachineView resume(@PathVariable UUID sessionId, @PathVariable UUID equipmentId) {
        return view(work.resumeMachine(sessionId, equipmentId));
    }

    private static ResponseEntity<StationRecordedView> recorded(StationWorkService.Recorded recorded) {
        return ResponseEntity.ok()
                .eTag(ETags.of(recorded.entry()))
                .body(new StationRecordedView(view(recorded.entry()), recorded.warnings()));
    }

    private static StationOperationView view(QueuedOperation operation) {
        return new StationOperationView(
                operation.operationId(),
                operation.orderNo(),
                operation.dueDate(),
                operation.itemCode(),
                operation.itemName(),
                operation.opNo(),
                operation.operationName(),
                operation.remaining(),
                operation.scheduledAt(),
                operation.scheduledEndAt(),
                operation.equipmentId(),
                operation.equipmentCode(),
                operation.workers().stream()
                        .map(worker -> new StationWorkerView(worker.employeeCode(), worker.fullName(), worker.since()))
                        .toList());
    }

    private static StationMachineView view(Machine machine) {
        return new StationMachineView(
                machine.id(),
                machine.code(),
                machine.stop() == null ? null : machine.stop().startedAt());
    }

    private static StationEntryView view(StationEntry entry) {
        return new StationEntryView(
                entry.requireId(),
                entry.getOperationId(),
                entry.getEquipmentId(),
                entry.getEquipmentCode(),
                entry.getStartedAt(),
                entry.getFinishedAt(),
                entry.getWorkDate(),
                entry.getShiftCode(),
                entry.getGoodQuantity(),
                entry.getRejectedQuantity(),
                entry.getChangeReason(),
                entry.isVoided(),
                Objects.requireNonNull(entry.getVersion(), "version"));
    }

    public record StationSignInRequest(
            @NotBlank @Size(max = 50) String cardNo,
            @NotNull @Pattern(regexp = PIN_PATTERN) String pin) {

        /** Không đưa PIN vào log. */
        @Override
        public String toString() {
            return "StationSignInRequest[***]";
        }
    }

    public record StationPinRequest(
            @NotNull @Pattern(regexp = PIN_PATTERN) String currentPin,
            @NotNull @Pattern(regexp = PIN_PATTERN) String newPin) {

        /** Không đưa PIN vào log. */
        @Override
        public String toString() {
            return "StationPinRequest[***]";
        }
    }

    /** {@code equipmentId} bắt buộc khi trung tâm có khai máy. */
    public record StationStartRequest(
            @NotNull UUID operationId, @Nullable UUID equipmentId) {}

    public record StationQuantityRequest(
            @NotNull @DecimalMin("0") @Digits(integer = 15, fraction = 4)
            BigDecimal goodQuantity,

            @NotNull @DecimalMin("0") @Digits(integer = 15, fraction = 4)
            BigDecimal rejectedQuantity) {}

    /** {@code pinChangeRequired}: mới chỉ đổi PIN được. {@code expiresAt}: lúc phiên hết nếu không bấm gì thêm. */
    public record StationSessionView(
            UUID id, String employeeCode, String fullName, boolean pinChangeRequired, Instant expiresAt) {}

    public record StationWorkerView(String employeeCode, String fullName, Instant since) {}

    /** {@code scheduledAt} trống khi công đoạn chưa có trên lịch xưởng; {@code equipmentId} là máy theo lịch. */
    public record StationOperationView(
            UUID operationId,
            String orderNo,
            LocalDate dueDate,
            String itemCode,
            String itemName,
            int opNo,
            String operationName,
            BigDecimal remainingQuantity,
            @Nullable Instant scheduledAt,
            @Nullable Instant scheduledEndAt,
            @Nullable UUID equipmentId,
            @Nullable String equipmentCode,
            List<StationWorkerView> workers) {}

    /** {@code stoppedSince} trống là máy đang chạy. */
    public record StationMachineView(
            UUID id, String code, @Nullable Instant stoppedSince) {}

    public record StationStopRequest(
            @NotNull UUID equipmentId,
            MachineStops.@NotNull MachineStopReason reason,
            @Nullable @Size(max = 300) String note) {}

    /** {@code finishedAt} trống là đang làm; {@code workDate} là ngày bắt đầu ca; {@code changeReason} là lý do quản đốc đã sửa, bổ sung hoặc loại. */
    public record StationEntryView(
            UUID id,
            UUID operationId,
            @Nullable UUID equipmentId,
            @Nullable String equipmentCode,
            Instant startedAt,
            @Nullable Instant finishedAt,
            LocalDate workDate,
            String shiftCode,
            BigDecimal goodQuantity,
            BigDecimal rejectedQuantity,
            @Nullable String changeReason,
            boolean voided,
            long version) {}

    /** {@code warnings}: chỗ mà phiếu báo công đoạn sẽ bị chặn nếu giữ nguyên số này. */
    public record StationRecordedView(StationEntryView entry, List<String> warnings) {}
}
