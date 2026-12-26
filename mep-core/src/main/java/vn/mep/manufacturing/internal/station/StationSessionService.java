package vn.mep.manufacturing.internal.station;

import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.EmployeeInfo;
import vn.mep.hr.HrApi;
import vn.mep.hr.WorkerIdentity;
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.platform.kernel.BusinessException;

/** Nhận diện công nhân ở trạm (thiết kế GĐ 5 lát 7 mục 4), quyền {@code manufacturing.station-work:create} của tài khoản trạm. */
@Service
@PreAuthorize("hasAuthority('manufacturing.station-work:create')")
public class StationSessionService {

    private final StationSessions sessions;
    private final HrApi hr;

    StationSessionService(StationSessions sessions, HrApi hr) {
        this.sessions = sessions;
        this.hr = hr;
    }

    /** Công nhân vừa nhận diện và phiên của họ. */
    public record SignedIn(StationSession session, EmployeeInfo employee) {}

    /**
     * Không mở transaction bao ngoài: số lần sai PIN phải còn lại khi yêu cầu bị từ chối, và lúc băm PIN không giữ thêm kết nối nào.
     *
     * @throws BusinessException {@code STATION_NOT_ASSIGNED}, {@code STATION_SIGN_IN_FAILED}, {@code STATION_SESSION_ENDED}
     */
    public SignedIn signIn(UUID sessionId, String cardNo, String pin) {
        sessions.current();
        WorkerIdentity worker = hr.identifyWorker(cardNo, pin).orElseThrow(StationSessionService::signInFailed);
        return new SignedIn(sessions.open(sessionId, worker), worker.employee());
    }

    /**
     * Hỏi lại PIN đang dùng: người khác bấm vào phiên bỏ quên không chiếm được PIN của chủ phiên. Không mở transaction bao ngoài, như
     * {@link #signIn}.
     *
     * @throws BusinessException {@code STATION_SESSION_ENDED}, {@code STATION_SIGN_IN_FAILED}, {@code MEP-HR-PIN-INVALID}
     */
    public void changePin(UUID sessionId, String currentPin, String newPin) {
        UUID employeeId = sessions.view(sessionId).session().getEmployeeId();
        if (!hr.verifyWorkerPin(employeeId, currentPin)) {
            throw signInFailed();
        }
        sessions.changePin(sessionId, employee -> hr.changeWorkerPin(employee, newPin));
    }

    private static BusinessException signInFailed() {
        return new BusinessException(
                ManufacturingErrorCode.STATION_SIGN_IN_FAILED,
                "Thẻ hoặc PIN không đúng, hoặc đang bị khóa sau nhiều lần sai. Thử lại sau 15 phút hoặc hỏi nhân sự.");
    }

    /** Công nhân bấm thoát; phiên đã hết thì không có gì để đóng. */
    @Transactional
    public void signOut(UUID sessionId) {
        sessions.end(sessionId);
    }
}
