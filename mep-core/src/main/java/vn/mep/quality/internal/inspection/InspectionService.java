package vn.mep.quality.internal.inspection;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.InventoryApi;
import vn.mep.inventory.MoveType;
import vn.mep.manufacturing.ManufacturingApi;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.quality.internal.QualityErrorCode;

/**
 * Phiếu kiểm tra (ADR 0055, thiết kế GĐ 3 mục 8): lập từ dòng phiếu nhập chưa ghi sổ (IQC cho nhập mua, FQC cho nhập sản phẩm) hoặc từ công
 * đoạn của lệnh đang mở (IPQC, chỉ ghi nhận), ghi kết quả từng chỉ tiêu rồi kết luận số đạt và số không đạt. Phiếu nhập chỉ trình và duyệt
 * được khi số trên dòng khớp lần kết luận sau cùng ({@link InspectionGate}).
 */
@Service
public class InspectionService {

    static final String TOPIC = "qms.inspection";

    private final InspectionRepository inspections;
    private final InspectionPlanRepository plans;
    private final InventoryApi inventory;
    private final ManufacturingApi manufacturing;
    private final MasterDataApi masterData;
    private final PlatformApi platform;
    private final Clock clock;

    InspectionService(
            InspectionRepository inspections,
            InspectionPlanRepository plans,
            InventoryApi inventory,
            ManufacturingApi manufacturing,
            MasterDataApi masterData,
            PlatformApi platform,
            Clock clock) {
        this.inspections = inspections;
        this.plans = plans;
        this.inventory = inventory;
        this.manufacturing = manufacturing;
        this.masterData = masterData;
        this.platform = platform;
        this.clock = clock;
    }

    /** Kết quả một chỉ tiêu theo số dòng; chỉ tiêu đo gửi {@code measuredValue}, chỉ tiêu đạt/không đạt gửi {@code passed}. */
    public record ResultInput(
            int lineNo,
            @Nullable BigDecimal measuredValue,
            @Nullable Boolean passed,
            @Nullable String note) {}

    /** Nội dung phiếu khi ghi; số mẫu theo đơn vị cơ sở, số đạt và không đạt theo đơn vị của phiếu. */
    public record Content(
            LocalDate inspectedOn,
            BigDecimal sampledQuantity,
            BigDecimal acceptedQuantity,
            BigDecimal rejectedQuantity,
            @Nullable String note,
            List<ResultInput> results) {

        public Content {
            results = List.copyOf(results);
        }
    }

    @PreAuthorize("hasAuthority('quality.inspection:read')")
    @Transactional(readOnly = true)
    public Page<Inspection> page(
            @Nullable InspectionStage stage,
            @Nullable InspectionStatus status,
            @Nullable UUID stockMoveId,
            @Nullable UUID productionOrderId,
            Pageable pageable) {
        return inspections.search(stage, status, stockMoveId, productionOrderId, pageable);
    }

    @PreAuthorize("hasAuthority('quality.inspection:read')")
    @Transactional(readOnly = true)
    public Inspection get(UUID id) {
        return loaded(inspections.findById(id).orElseThrow(() -> notFound(id)));
    }

    /** Lập phiếu cho một dòng phiếu nhập. @throws BusinessException {@code INSPECTION_INVALID} */
    @PreAuthorize("hasAuthority('quality.inspection:create')")
    @Transactional
    public Inspection createForReceipt(UUID stockMoveLineId, LocalDate inspectedOn) {
        InventoryApi.MoveLine line = openLine(stockMoveLineId);
        InspectionStage stage = line.moveType() == MoveType.PURCHASE ? InspectionStage.IQC : InspectionStage.FQC;
        if (inspections.existsByStockMoveLineIdAndStatus(stockMoveLineId, InspectionStatus.DRAFT)) {
            throw invalid("stockMoveLineId", "Dòng này đã có phiếu kiểm tra đang làm dở.");
        }
        return saved(new Inspection(
                activePlan(line.itemId(), stage),
                line.uomId(),
                new Inspection.Source(line.stockMoveId(), line.id(), null, null),
                checkedDate(inspectedOn)));
    }

    /** Lập phiếu kiểm tra trong quá trình cho một công đoạn. @throws BusinessException {@code INSPECTION_INVALID} */
    @PreAuthorize("hasAuthority('quality.inspection:create')")
    @Transactional
    public Inspection createForOperation(UUID operationId, LocalDate inspectedOn) {
        ManufacturingApi.OrderOperation operation = manufacturing
                .operation(operationId)
                .filter(found -> found.order().closedOn() == null)
                .orElseThrow(() -> invalid("operationId", "Công đoạn không thuộc lệnh sản xuất đang mở."));
        UUID itemId = operation.order().itemId();
        UUID baseUom = masterData
                .item(itemId)
                .map(ItemInfo::baseUomId)
                .orElseThrow(() -> new IllegalStateException("Không có mặt hàng " + itemId + " của lệnh."));
        return saved(new Inspection(
                activePlan(itemId, InspectionStage.IPQC),
                baseUom,
                new Inspection.Source(null, null, operation.order().id(), operationId),
                checkedDate(inspectedOn)));
    }

    /** Ghi số và kết quả vào phiếu nháp. @throws BusinessException {@code INSPECTION_INVALID}, {@code INSPECTION_CONCLUDED}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('quality.inspection:update')")
    @Transactional
    public Inspection update(UUID id, long expectedVersion, Content content) {
        Inspection inspection = inspections.findForLineEdit(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(inspection, expectedVersion + 1);
        inspection.requireDraft();
        List<FieldViolation> violations = new ArrayList<>();
        checkQuantity("sampledQuantity", content.sampledQuantity(), violations);
        checkQuantity("acceptedQuantity", content.acceptedQuantity(), violations);
        checkQuantity("rejectedQuantity", content.rejectedQuantity(), violations);
        Map<Integer, InspectionResult> byLineNo = new HashMap<>();
        inspection.sortedResults().forEach(result -> byLineNo.put(result.getLineNo(), result));
        Map<InspectionResult, ResultInput> inputs = new HashMap<>();
        for (int i = 0; i < content.results().size(); i++) {
            ResultInput input = content.results().get(i);
            String path = "results[" + i + "].";
            InspectionResult result = byLineNo.remove(input.lineNo());
            if (result == null) {
                violations.add(new FieldViolation(path + "lineNo", "Không có chỉ tiêu này hoặc gửi hai lần."));
                continue;
            }
            BigDecimal measured = input.measuredValue();
            if (result.criterion().kind() == CriterionKind.MEASURE ? input.passed() != null : measured != null) {
                violations.add(new FieldViolation(
                        path + "measuredValue",
                        "Chỉ tiêu đo ghi giá trị đo, chỉ tiêu đạt/không đạt ghi đạt hay không."));
            } else if (measured != null && !fits(measured)) {
                violations.add(new FieldViolation(path + "measuredValue", "Giá trị đo tối đa bốn chữ số lẻ."));
            }
            inputs.put(result, input);
        }
        throwIfAny(violations);
        inspection.change(
                checkedDate(content.inspectedOn()),
                new Inspection.Quantities(
                        content.sampledQuantity(), content.acceptedQuantity(), content.rejectedQuantity()),
                content.note());
        inputs.forEach((result, input) -> result.record(input.measuredValue(), input.passed(), input.note()));
        // Chỉ tiêu không gửi thì thành chưa kiểm: thân PUT là toàn bộ nội dung.
        byLineNo.values().forEach(result -> result.record(null, null, null));
        return saved(inspection);
    }

    /** Xóa phiếu nháp. @throws BusinessException {@code INSPECTION_CONCLUDED}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('quality.inspection:update')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        Inspection inspection = forUpdate(id, expectedVersion);
        inspection.requireDraft();
        inspections.delete(inspection);
        inspections.flush();
        platform.notifyChange(TOPIC, id);
    }

    /**
     * Kết luận: mọi chỉ tiêu đã kiểm, đủ cỡ mẫu, số đạt cộng số không đạt đúng bằng số của dòng phiếu nhập (đạt cộng không đạt trên dòng);
     * có chỉ tiêu không đạt mà vẫn nhận cả lô thì phải ghi lý do.
     *
     * @throws BusinessException {@code INSPECTION_INVALID}, {@code INSPECTION_CONCLUDED}, {@code CONFLICT}
     */
    @PreAuthorize("hasAuthority('quality.inspection:update')")
    @Transactional
    public Inspection conclude(UUID id, long expectedVersion) {
        Inspection inspection = forUpdate(id, expectedVersion);
        inspection.requireDraft();
        List<FieldViolation> violations = new ArrayList<>();
        BigDecimal lot = inspection.totalQuantity();
        if (lot.signum() == 0) {
            violations.add(new FieldViolation("acceptedQuantity", "Chưa ghi số đạt và số không đạt."));
        }
        UUID lineId = inspection.getStockMoveLineId();
        if (lineId != null) {
            InventoryApi.MoveLine line = openLine(lineId);
            BigDecimal received = line.quantity().add(line.rejectedQuantity());
            if (!line.itemId().equals(inspection.getItemId()) || !line.uomId().equals(inspection.getUomId())) {
                violations.add(new FieldViolation(
                        "stockMoveLineId",
                        "Dòng phiếu nhập đã đổi mặt hàng hoặc đơn vị tính: lập phiếu kiểm tra khác."));
            } else if (received.compareTo(lot) != 0) {
                violations.add(new FieldViolation(
                        "acceptedQuantity",
                        "Số đạt cộng số không đạt phải bằng " + plain(received) + " của dòng phiếu nhập."));
            }
            lot = line.totalBaseQuantity();
        }
        BigDecimal minimum = inspection.getSampleSize().min(lot);
        if (inspection.getSampledQuantity().compareTo(minimum) < 0) {
            violations.add(new FieldViolation(
                    "sampledQuantity", "Số mẫu đã kiểm tối thiểu " + plain(minimum) + " (đơn vị cơ sở)."));
        } else if (inspection.getSampledQuantity().compareTo(lot) > 0) {
            violations.add(new FieldViolation(
                    "sampledQuantity", "Số mẫu đã kiểm không lớn hơn cả lô (" + plain(lot) + ", đơn vị cơ sở)."));
        }
        List<InspectionResult> results = inspection.sortedResults();
        boolean failed = false;
        for (int i = 0; i < results.size(); i++) {
            Boolean passed = results.get(i).getPassed();
            if (passed == null) {
                violations.add(new FieldViolation(
                        "results[" + i + "]",
                        "Chưa kiểm chỉ tiêu " + results.get(i).criterion().name() + "."));
            } else if (!passed) {
                failed = true;
            }
        }
        if (failed && inspection.getRejectedQuantity().signum() == 0 && inspection.getNote() == null) {
            violations.add(new FieldViolation("note", "Có chỉ tiêu không đạt mà vẫn nhận cả lô: ghi lý do."));
        }
        throwIfAny(violations);
        inspection.conclude(clock.instant(), CurrentUser.require().userId());
        return saved(inspection);
    }

    /** Khóa {@code FOR UPDATE} phiếu kiểm tra đã kết luận, cho NCR; trống khi không có hoặc còn nháp. Người gọi đã kiểm quyền của mình. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Inspection> lockConcluded(UUID id) {
        return inspections.findForUpdate(id).filter(found -> found.getStatus() == InspectionStatus.CONCLUDED);
    }

    /** Dòng nhập mua hoặc nhập sản phẩm của phiếu chưa ghi sổ, không phải phiếu đảo. */
    private InventoryApi.MoveLine openLine(UUID stockMoveLineId) {
        return inventory
                .moveLine(stockMoveLineId)
                .filter(line -> !line.reversal()
                        && (line.moveType() == MoveType.PURCHASE || line.moveType() == MoveType.PRODUCTION_RECEIPT)
                        && (line.status() == DocumentStatus.DRAFT || line.status() == DocumentStatus.PENDING_APPROVAL))
                .orElseThrow(() -> invalid(
                        "stockMoveLineId", "Không phải dòng của phiếu nhập mua hoặc nhập sản phẩm chưa ghi sổ."));
    }

    private InspectionPlan activePlan(UUID itemId, InspectionStage stage) {
        return plans.findByItemIdAndStageAndStatus(itemId, stage, PlanStatus.ACTIVE)
                .orElseThrow(() ->
                        invalid("itemId", "Mặt hàng chưa có tiêu chuẩn kiểm tra đang dùng ở khâu " + stage + "."));
    }

    private LocalDate checkedDate(LocalDate inspectedOn) {
        if (inspectedOn.isAfter(LocalDate.now(clock))) {
            throw invalid("inspectedOn", "Ngày kiểm tra không ở tương lai.");
        }
        return inspectedOn;
    }

    private Inspection forUpdate(UUID id, long expectedVersion) {
        Inspection inspection = inspections.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(inspection, expectedVersion);
        return inspection;
    }

    private Inspection saved(Inspection inspection) {
        Inspection saved = inspections.saveAndFlush(inspection);
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    private static void checkQuantity(String field, BigDecimal value, List<FieldViolation> violations) {
        if (value.signum() < 0 || !fits(value)) {
            violations.add(new FieldViolation(field, "Số lượng không âm, tối đa bốn chữ số lẻ."));
        }
    }

    private static boolean fits(BigDecimal value) {
        return value.stripTrailingZeros().scale() <= Amounts.QUANTITY_SCALE;
    }

    static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private static Inspection loaded(Inspection inspection) {
        inspection.sortedResults();
        return inspection;
    }

    private static void throwIfAny(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    QualityErrorCode.INSPECTION_INVALID, "Phiếu kiểm tra không hợp lệ.", violations);
        }
    }

    private static BusinessException invalid(String field, String message) {
        return new BusinessException(
                QualityErrorCode.INSPECTION_INVALID, message, List.of(new FieldViolation(field, message)));
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy phiếu kiểm tra " + id);
    }
}
