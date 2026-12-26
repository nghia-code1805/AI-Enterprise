package vn.mep.manufacturing.internal.station;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.WorkerIdentity;
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CurrentUser;

/** Trạm của tài khoản đang đăng nhập và phiên của công nhân ở đó. Không kiểm quyền: service gọi đã kiểm. */
@Component
class StationSessions {

    private final StationRepository stations;
    private final StationSessionRepository sessions;
    private final Clock clock;

    StationSessions(StationRepository stations, StationSessionRepository sessions, Clock clock) {
        this.stations = stations;
        this.sessions = sessions;
        this.clock = clock;
    }

    /** Phiên còn mở và trạm của nó. */
    record Active(Station station, StationSession session) {}

    /** @throws BusinessException {@code STATION_NOT_ASSIGNED} khi tài khoản không gắn với trạm nào đang dùng */
    @Transactional(readOnly = true)
    Station current() {
        return stations.findByUserIdAndStatus(CurrentUser.require().userId(), StationStatus.ACTIVE)
                .orElseThrow(() -> new BusinessException(
                        ManufacturingErrorCode.STATION_NOT_ASSIGNED,
                        "Tài khoản này không gắn với trạm xưởng nào đang dùng."));
    }

    /**
     * Mở phiên {@code id} cho công nhân; phiên trước của trạm đóng. Gửi lại đúng id của phiên còn mở của chính người đó thì trả phiên đó.
     *
     * @throws BusinessException {@code STATION_SESSION_ENDED} khi id đã dùng cho phiên khác
     */
    @Transactional
    StationSession open(UUID id, WorkerIdentity worker) {
        UUID stationId = current().requireId();
        // Hai người nhận diện cùng lúc ở một trạm thì xếp hàng ở đây.
        stations.findForUpdate(stationId);
        Instant now = clock.instant();
        UUID employeeId = worker.employee().id();
        if (sessions.existsById(id)) {
            StationSession again = sessions.findForUpdate(id, stationId)
                    .filter(session ->
                            session.openAt(now) && session.getEmployeeId().equals(employeeId))
                    .orElseThrow(StationSessions::ended);
            again.touch(now);
            return sessions.saveAndFlush(again);
        }
        closeOpen(stationId);
        return sessions.saveAndFlush(new StationSession(id, stationId, employeeId, worker.pinChangeRequired(), now));
    }

    /**
     * Phiên còn mở để ghi việc, giữ khóa dòng và tính lại ba phút.
     *
     * @throws BusinessException {@code STATION_SESSION_ENDED}, {@code STATION_PIN_CHANGE_REQUIRED}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    Active requireWorking(UUID id) {
        Active active = requireOpen(id);
        if (active.session().isPinChangeRequired()) {
            throw new BusinessException(
                    ManufacturingErrorCode.STATION_PIN_CHANGE_REQUIRED, "Hãy đổi PIN được cấp trước khi ghi việc.");
        }
        return active;
    }

    /** Như {@link #requireWorking} nhưng nhận cả phiên chưa đổi PIN. */
    @Transactional(propagation = Propagation.MANDATORY)
    Active requireOpen(UUID id) {
        Station station = current();
        Instant now = clock.instant();
        StationSession session = sessions.findForUpdate(id, station.requireId())
                .filter(found -> found.openAt(now))
                .orElseThrow(StationSessions::ended);
        session.touch(now);
        return new Active(station, session);
    }

    /** Phiên còn mở, chỉ để xem: không tính lại ba phút, vì màn hình tự hỏi định kỳ thì phiên không bao giờ hết. */
    @Transactional(readOnly = true)
    Active view(UUID id) {
        Station station = current();
        Instant now = clock.instant();
        return sessions.findById(id)
                .filter(session -> session.getStationId().equals(station.requireId()) && session.openAt(now))
                .map(session -> new Active(station, session))
                .orElseThrow(StationSessions::ended);
    }

    /** Đổi PIN của công nhân trong phiên {@code id} bằng {@code change}, rồi cho phiên ghi việc. */
    @Transactional
    void changePin(UUID id, Consumer<UUID> change) {
        StationSession session = requireOpen(id).session();
        change.accept(session.getEmployeeId());
        session.pinChanged();
    }

    /** Đóng phiên {@code id} của trạm đang đăng nhập; đã đóng hoặc không có thì thôi. */
    @Transactional(propagation = Propagation.MANDATORY)
    void end(UUID id) {
        Instant now = clock.instant();
        sessions.findForUpdate(id, current().requireId())
                .filter(session -> session.openAt(now))
                .ifPresent(session -> session.close(now));
    }

    /** Đóng phiên đang mở của trạm, nếu có. */
    @Transactional(propagation = Propagation.MANDATORY)
    void closeOpen(UUID stationId) {
        Instant now = clock.instant();
        sessions.openForUpdate(stationId).forEach(session -> session.close(now));
        // Ghi ngay để chỉ mục "một phiên đang mở" thấy phiên cũ đã đóng trước khi thêm phiên mới.
        sessions.flush();
    }

    private static BusinessException ended() {
        return new BusinessException(
                ManufacturingErrorCode.STATION_SESSION_ENDED, "Phiên đã hết. Hãy quẹt thẻ và nhập PIN lại.");
    }
}
