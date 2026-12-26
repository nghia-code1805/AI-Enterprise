package vn.mep.manufacturing.internal.station;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.manufacturing.internal.ManufacturingLocks;
import vn.mep.manufacturing.internal.workcenter.CenterCalendars;
import vn.mep.manufacturing.internal.workcenter.WorkCenter;
import vn.mep.manufacturing.internal.workcenter.WorkCenterRepository;
import vn.mep.manufacturing.internal.workcenter.WorkCenterStatus;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/** Khai trạm xưởng (XU-1), quyền {@code manufacturing.station:read|create|update}; hai quyền ghi cần đăng nhập hai lớp. */
@Service
public class StationService {

    static final String TOPIC = "mfg.station";

    private static final String CREATE = "manufacturing.station:create";
    private static final String UPDATE = "manufacturing.station:update";

    private final StationRepository stations;
    private final StationSessions sessions;
    private final WorkCenterRepository workCenters;
    private final CenterCalendars calendars;
    private final MasterDataApi masterData;
    private final ManufacturingLocks locks;
    private final PlatformApi platform;
    private final Clock clock;

    StationService(
            StationRepository stations,
            StationSessions sessions,
            WorkCenterRepository workCenters,
            CenterCalendars calendars,
            MasterDataApi masterData,
            ManufacturingLocks locks,
            PlatformApi platform,
            Clock clock) {
        this.stations = stations;
        this.sessions = sessions;
        this.workCenters = workCenters;
        this.calendars = calendars;
        this.masterData = masterData;
        this.locks = locks;
        this.platform = platform;
        this.clock = clock;
    }

    @PreAuthorize("hasAuthority('manufacturing.station:read')")
    @Transactional(readOnly = true)
    public Page<Station> page(Pageable pageable) {
        return stations.findAll(pageable);
    }

    @PreAuthorize("hasAuthority('manufacturing.station:read')")
    @Transactional(readOnly = true)
    public Station get(UUID id) {
        return stations.findById(id).orElseThrow(() -> notFound(id));
    }

    /** @throws BusinessException {@code STATION_CODE_TAKEN}, {@code STATION_INVALID}, {@code FORBIDDEN} */
    @PreAuthorize("hasAuthority('manufacturing.station:create')")
    @Transactional
    public Station create(String code, String name, UUID workCenterId, UUID userId) {
        locks.lock(TOPIC);
        if (stations.ofCode(code).isPresent()) {
            throw new BusinessException(
                    ManufacturingErrorCode.STATION_CODE_TAKEN, "Mã trạm \"" + code + "\" đã được dùng.");
        }
        Station.Values values = new Station.Values(name, workCenterId, userId, StationStatus.ACTIVE);
        requireUsable(values, null);
        requireScope(CREATE, workCenterId);
        return saved(new Station(code, values));
    }

    /**
     * Đổi trung tâm, tài khoản hay ngừng dùng thì phiên đang mở của trạm đóng ngay.
     *
     * @throws BusinessException {@code STATION_INVALID}, {@code CONFLICT}, {@code FORBIDDEN}
     */
    @PreAuthorize("hasAuthority('manufacturing.station:update')")
    @Transactional
    public Station update(UUID id, long expectedVersion, Station.Values values) {
        locks.lock(TOPIC);
        Station station = stations.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(station, expectedVersion);
        requireScope(UPDATE, station.getWorkCenterId());
        requireScope(UPDATE, values.workCenterId());
        if (values.status() == StationStatus.ACTIVE) {
            requireUsable(values, id);
        }
        boolean renamedOnly = station.getWorkCenterId().equals(values.workCenterId())
                && station.getUserId().equals(values.userId())
                && station.getStatus() == values.status();
        station.change(values);
        if (!renamedOnly) {
            sessions.closeOpen(id);
        }
        return saved(station);
    }

    /** {@code self} là trạm đang sửa, trống khi khai mới. */
    private void requireUsable(Station.Values values, @Nullable UUID self) {
        List<FieldViolation> violations = new ArrayList<>();
        LocalDate today = LocalDate.now(clock);
        WorkCenter center = workCenters.findForShare(values.workCenterId()).orElse(null);
        if (center == null || center.getStatus() != WorkCenterStatus.ACTIVE) {
            violations.add(new FieldViolation("workCenterId", "Trung tâm công việc không có hoặc đã ngừng dùng."));
        } else if (calendars.of(values.workCenterId(), today, today).isEmpty()) {
            violations.add(new FieldViolation(
                    "workCenterId",
                    "Trung tâm " + center.getCode() + " chưa khai năng lực nên chưa biết ca làm việc."));
        }
        if (!platform.userActive(values.userId())) {
            violations.add(new FieldViolation("userId", "Không có tài khoản này hoặc tài khoản đã khóa."));
        } else {
            stations.findByUserIdAndStatus(values.userId(), StationStatus.ACTIVE)
                    .filter(other -> !other.requireId().equals(self))
                    .ifPresent(other -> violations.add(
                            new FieldViolation("userId", "Tài khoản này đang gắn với trạm " + other.getCode() + ".")));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(ManufacturingErrorCode.STATION_INVALID, "Trạm xưởng không hợp lệ.", violations);
        }
    }

    private void requireScope(String permission, UUID workCenterId) {
        workCenters
                .findById(workCenterId)
                .ifPresent(center -> masterData.requireWriteScope(
                        permission, center.getOrgUnitId(), "trạm của trung tâm " + center.getCode()));
    }

    private Station saved(Station station) {
        Station saved = stations.saveAndFlush(station);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy trạm " + id);
    }
}
