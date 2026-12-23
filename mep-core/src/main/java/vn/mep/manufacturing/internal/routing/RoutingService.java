package vn.mep.manufacturing.internal.routing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.manufacturing.internal.ManufacturingLocks;
import vn.mep.manufacturing.internal.ProducedItems;
import vn.mep.manufacturing.internal.VersionStatus;
import vn.mep.manufacturing.internal.workcenter.WorkCenter;
import vn.mep.manufacturing.internal.workcenter.WorkCenterRepository;
import vn.mep.manufacturing.internal.workcenter.WorkCenterStatus;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Quy trình công đoạn (thiết kế GĐ 3 mục 4), cùng vòng đời với BOM: xem ({@code manufacturing.routing:read}), lập và chép phiên bản
 * ({@code :create}), sửa, xóa bản nháp, đưa vào dùng, ngừng dùng ({@code :update}).
 */
@Service
public class RoutingService {

    static final String TOPIC = "mfg.routing";

    private final RoutingRepository routings;
    private final WorkCenterRepository workCenters;
    private final MasterDataApi masterData;
    private final ManufacturingLocks locks;
    private final PlatformApi platform;

    RoutingService(
            RoutingRepository routings,
            WorkCenterRepository workCenters,
            MasterDataApi masterData,
            ManufacturingLocks locks,
            PlatformApi platform) {
        this.routings = routings;
        this.workCenters = workCenters;
        this.masterData = masterData;
        this.locks = locks;
        this.platform = platform;
    }

    /** Một công đoạn khi lập hoặc sửa, theo thứ tự làm; giờ và đơn giá cho một sản phẩm, trống là 0. */
    public record OperationInput(
            String name,
            UUID workCenterId,
            @Nullable BigDecimal machineHours,
            @Nullable BigDecimal laborHours,
            @Nullable BigDecimal pieceRate) {}

    /** Nội dung một phiên bản khi lập hoặc sửa. */
    public record Content(LocalDate effectiveFrom, List<OperationInput> operations) {

        public Content {
            operations = List.copyOf(operations);
        }
    }

    @PreAuthorize("hasAuthority('manufacturing.routing:read')")
    @Transactional(readOnly = true)
    public Page<Routing> page(@Nullable UUID itemId, @Nullable VersionStatus status, Pageable pageable) {
        if (itemId != null) {
            return status == null
                    ? routings.findByItemId(itemId, pageable)
                    : routings.findByItemIdAndStatus(itemId, status, pageable);
        }
        return status == null ? routings.findAll(pageable) : routings.findByStatus(status, pageable);
    }

    @PreAuthorize("hasAuthority('manufacturing.routing:read')")
    @Transactional(readOnly = true)
    public Routing get(UUID id) {
        return loaded(routings.findById(id).orElseThrow(() -> notFound(id)));
    }

    /** Phiên bản hiệu lực của mặt hàng ở {@code onDate}. @throws BusinessException {@code NOT_FOUND} khi chưa có */
    @PreAuthorize("hasAuthority('manufacturing.routing:read')")
    @Transactional(readOnly = true)
    public Routing effective(UUID itemId, LocalDate onDate) {
        return loaded(findEffective(itemId, onDate)
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND,
                        "Mặt hàng chưa có quy trình công đoạn hiệu lực ở ngày " + onDate + ".")));
    }

    /** Như {@link #effective} nhưng không kiểm quyền: cho lệnh sản xuất, người gọi đã kiểm quyền của mình. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Routing> findEffective(UUID itemId, LocalDate onDate) {
        return routings.findFirstByItemIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                itemId, VersionStatus.ACTIVE, onDate);
    }

    /** @throws BusinessException {@code ROUTING_INVALID} */
    @PreAuthorize("hasAuthority('manufacturing.routing:create')")
    @Transactional
    public Routing create(UUID itemId, Content content) {
        return insert(itemId, content.effectiveFrom(), checked(itemId, content));
    }

    /** Chép một phiên bản (mọi trạng thái) thành bản nháp mới, hiệu lực từ {@code effectiveFrom}. */
    @PreAuthorize("hasAuthority('manufacturing.routing:create')")
    @Transactional
    public Routing copy(UUID id, LocalDate effectiveFrom) {
        Routing source = routings.findById(id).orElseThrow(() -> notFound(id));
        return insert(
                source.getItemId(),
                effectiveFrom,
                source.sortedOperations().stream()
                        .map(op -> new RoutingOp.Content(
                                op.getName(),
                                op.getWorkCenterId(),
                                op.getMachineHours(),
                                op.getLaborHours(),
                                op.getPieceRate()))
                        .toList());
    }

    /** @throws BusinessException {@code ROUTING_INVALID}, {@code VERSION_INVALID_STATE}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('manufacturing.routing:update')")
    @Transactional
    public Routing update(UUID id, long expectedVersion, Content content) {
        Routing routing = routings.findForLineEdit(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(routing, expectedVersion + 1);
        routing.requireDraft();
        routing.change(content.effectiveFrom(), checked(routing.getItemId(), content));
        return saved(routing);
    }

    /** Xóa bản nháp. @throws BusinessException {@code VERSION_INVALID_STATE}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('manufacturing.routing:update')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        Routing routing = routings.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(routing, expectedVersion);
        routing.requireDraft();
        routings.delete(routing);
        routings.flush();
        platform.notifyChange(TOPIC, id);
    }

    /**
     * Đưa bản nháp vào dùng: kiểm lại mặt hàng, nơi làm và ngày hiệu lực không trùng.
     *
     * @throws BusinessException {@code ROUTING_INVALID}, {@code EFFECTIVE_DATE_TAKEN}, {@code VERSION_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('manufacturing.routing:update')")
    @Transactional
    public Routing activate(UUID id, long expectedVersion) {
        locks.lock(TOPIC);
        Routing routing = routings.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(routing, expectedVersion);
        routing.requireDraft();
        checked(
                routing.getItemId(),
                new Content(
                        routing.getEffectiveFrom(),
                        routing.sortedOperations().stream()
                                .map(op -> new OperationInput(
                                        op.getName(),
                                        op.getWorkCenterId(),
                                        op.getMachineHours(),
                                        op.getLaborHours(),
                                        op.getPieceRate()))
                                .toList()));
        if (routings.existsByItemIdAndStatusAndEffectiveFrom(
                routing.getItemId(), VersionStatus.ACTIVE, routing.getEffectiveFrom())) {
            throw new BusinessException(
                    ManufacturingErrorCode.EFFECTIVE_DATE_TAKEN,
                    "Mặt hàng đã có quy trình đang dùng hiệu lực từ " + routing.getEffectiveFrom() + ".");
        }
        routing.activate();
        return saved(routing);
    }

    /** Ngừng dùng: phiên bản trước đó (nếu có) hiệu lực trở lại. Không dùng lại được, chép thành phiên bản mới. */
    @PreAuthorize("hasAuthority('manufacturing.routing:update')")
    @Transactional
    public Routing deactivate(UUID id, long expectedVersion) {
        Routing routing = routings.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(routing, expectedVersion);
        routing.deactivate();
        return saved(routing);
    }

    private Routing insert(UUID itemId, LocalDate effectiveFrom, List<RoutingOp.Content> operations) {
        locks.lock(TOPIC);
        return saved(new Routing(itemId, routings.lastVersionNo(itemId) + 1, effectiveFrom, operations));
    }

    private Routing saved(Routing routing) {
        Routing saved = routings.saveAndFlush(routing);
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    private List<RoutingOp.Content> checked(UUID itemId, Content content) {
        List<FieldViolation> violations = new ArrayList<>();
        ProducedItems.check(masterData, itemId, violations);
        if (content.operations().isEmpty()) {
            violations.add(new FieldViolation("operations", "Quy trình cần ít nhất một công đoạn."));
        }
        List<RoutingOp.Content> operations = new ArrayList<>();
        for (int i = 0; i < content.operations().size(); i++) {
            OperationInput op = content.operations().get(i);
            String path = "operations[" + i + "].";
            String name = op.name().strip();
            if (name.isEmpty() || name.length() > 200) {
                violations.add(new FieldViolation(path + "name", "Tên công đoạn từ 1 đến 200 ký tự."));
            }
            WorkCenter workCenter = workCenters.findForShare(op.workCenterId()).orElse(null);
            if (workCenter == null) {
                violations.add(new FieldViolation(path + "workCenterId", "Không có trung tâm công việc này."));
            } else if (workCenter.getStatus() != WorkCenterStatus.ACTIVE) {
                violations.add(new FieldViolation(
                        path + "workCenterId", "Trung tâm công việc " + workCenter.getCode() + " đã ngừng dùng."));
            }
            operations.add(new RoutingOp.Content(
                    name,
                    op.workCenterId(),
                    amount(path + "machineHours", op.machineHours(), violations),
                    amount(path + "laborHours", op.laborHours(), violations),
                    amount(path + "pieceRate", op.pieceRate(), violations)));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    ManufacturingErrorCode.ROUTING_INVALID, "Quy trình công đoạn không hợp lệ.", violations);
        }
        return operations;
    }

    private static BigDecimal amount(String field, @Nullable BigDecimal value, List<FieldViolation> violations) {
        if (value == null) {
            return Amounts.quantity(BigDecimal.ZERO);
        }
        if (value.signum() < 0 || value.stripTrailingZeros().scale() > Amounts.QUANTITY_SCALE) {
            violations.add(new FieldViolation(field, "Số không âm, tối đa bốn chữ số lẻ."));
        }
        return Amounts.quantity(value);
    }

    private static Routing loaded(Routing routing) {
        routing.sortedOperations();
        return routing;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy quy trình công đoạn " + id);
    }
}
