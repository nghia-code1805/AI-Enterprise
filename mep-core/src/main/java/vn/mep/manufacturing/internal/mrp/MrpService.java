package vn.mep.manufacturing.internal.mrp;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.manufacturing.internal.ManufacturingLocks;
import vn.mep.manufacturing.internal.order.ProductionOrder;
import vn.mep.manufacturing.internal.order.ProductionOrderService;
import vn.mep.manufacturing.internal.planning.ProcurementType;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.purchasing.PurchasingApi;

/**
 * Yêu cầu chạy MRP, xem kết quả và chuyển đổi đề xuất (ADR 0053). Việc tính ở {@link MrpRunner}, chạy ở core-worker. Chuyển đổi sinh chứng từ
 * nháp nên người chuyển đổi còn cần quyền lập đề nghị mua và lập lệnh sản xuất.
 */
@Service
public class MrpService {

    static final String TOPIC = "mfg.mrp_run";

    /**
     * Khóa của bộ đề xuất: lần chạy và lần chuyển đổi xếp hàng nhau, nếu không lần chạy đọc dữ liệu trước khi lần chuyển đổi commit sẽ đề
     * xuất lại đúng số vừa chuyển đổi.
     */
    static final String SUGGESTIONS_LOCK = "mfg.mrp_suggestion";

    /** Loại chứng từ ghi trên đề xuất mua đã chuyển đổi. */
    static final String REQUISITION = "REQUISITION";

    /** Lần chạy chưa xong sau chừng này coi như hỏng: yêu cầu mới thay nó, để một sự cố không khóa MRP mãi. */
    private static final Duration STALE_AFTER = Duration.ofMinutes(15);

    private static final int MAX_DAYS = 731;

    private final MrpRunRepository runs;
    private final MrpSuggestionRepository suggestions;
    private final ProductionOrderService orders;
    private final PurchasingApi purchasing;
    private final MasterDataApi masterData;
    private final ManufacturingLocks locks;
    private final PlatformApi platform;
    private final JdbcClient jdbc;
    private final Clock clock;

    MrpService(
            MrpRunRepository runs,
            MrpSuggestionRepository suggestions,
            ProductionOrderService orders,
            PurchasingApi purchasing,
            MasterDataApi masterData,
            ManufacturingLocks locks,
            PlatformApi platform,
            JdbcClient jdbc,
            Clock clock) {
        this.runs = runs;
        this.suggestions = suggestions;
        this.orders = orders;
        this.purchasing = purchasing;
        this.masterData = masterData;
        this.locks = locks;
        this.platform = platform;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Một vấn đề của lần chạy. */
    public record RunIssue(UUID itemId, String message) {}

    /** Phần đầu của đề nghị mua gom mọi đề xuất mua. */
    public record PurchaseTarget(UUID orgUnitId, @Nullable String description) {}

    /** Phân xưởng và kho của các lệnh sinh từ đề xuất tự làm. */
    public record ProductionTarget(UUID orgUnitId, UUID materialWarehouseId, UUID receiptWarehouseId) {}

    /** Đề xuất cần chuyển đổi; {@code purchase} bắt buộc khi có đề xuất mua, {@code production} khi có đề xuất làm. */
    public record Conversion(
            Set<UUID> suggestionIds,
            LocalDate docDate,
            @Nullable PurchaseTarget purchase,
            @Nullable ProductionTarget production) {}

    /** Chứng từ nháp đã sinh. */
    public record Converted(@Nullable UUID requisitionId, List<UUID> productionOrderIds) {}

    /**
     * Yêu cầu chạy MRP từ hôm nay tới {@code to} (tối đa hai năm).
     *
     * @throws BusinessException {@code PLAN_INVALID}, {@code MRP_RUNNING}
     */
    @PreAuthorize("hasAuthority('manufacturing.plan:create')")
    @Transactional
    public MrpRun request(LocalDate to) {
        LocalDate from = LocalDate.now(clock);
        if (to.isBefore(from) || to.isAfter(from.plusDays(MAX_DAYS))) {
            throw invalid(List.of(new FieldViolation("to", "Ngày cuối từ hôm nay tới hai năm sau.")));
        }
        locks.lock(TOPIC);
        Instant now = clock.instant();
        MrpRun open = runs.findFirstByStatus(MrpRunStatus.REQUESTED).orElse(null);
        if (open != null) {
            Instant requestedAt = Objects.requireNonNull(open.getCreatedAt(), "createdAt");
            if (requestedAt.plus(STALE_AFTER).isAfter(now)) {
                throw new BusinessException(
                        ManufacturingErrorCode.MRP_RUNNING, "Lần chạy MRP trước chưa xong, chờ nó xong rồi chạy lại.");
            }
            open.finish(MrpRunStatus.FAILED, now);
            runs.saveAndFlush(open);
            platform.notifyChange(TOPIC, open.requireId());
        }
        MrpRun run = runs.saveAndFlush(new MrpRun(from, to));
        platform.publish(MrpRequested.EVENT_TYPE, TOPIC, run.requireId(), new MrpRequested(run.requireId()));
        platform.notifyChange(TOPIC, run.requireId());
        return run;
    }

    @PreAuthorize("hasAuthority('manufacturing.plan:read')")
    @Transactional(readOnly = true)
    public Page<MrpRun> page(Pageable pageable) {
        return runs.findAll(pageable);
    }

    @PreAuthorize("hasAuthority('manufacturing.plan:read')")
    @Transactional(readOnly = true)
    public MrpRun get(UUID id) {
        return runs.findById(id)
                .orElseThrow(
                        () -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy lần chạy MRP " + id));
    }

    @PreAuthorize("hasAuthority('manufacturing.plan:read')")
    @Transactional(readOnly = true)
    public List<RunIssue> issues(UUID runId) {
        return jdbc.sql("select item_id, message from mfg.mrp_issue where mrp_run_id = :run order by line_no")
                .param("run", runId)
                .query((rs, row) -> new RunIssue(rs.getObject("item_id", UUID.class), rs.getString("message")))
                .list();
    }

    @PreAuthorize("hasAuthority('manufacturing.plan:read')")
    @Transactional(readOnly = true)
    public Page<MrpSuggestion> suggestions(SuggestionStatus status, @Nullable ProcurementType kind, Pageable pageable) {
        return kind == null
                ? suggestions.findByStatus(status, pageable)
                : suggestions.findByStatusAndKind(status, kind, pageable);
    }

    /**
     * Chuyển đổi: mọi đề xuất mua thành một đề nghị mua nháp, mỗi đề xuất làm thành một lệnh sản xuất nháp. Cả lần chuyển đổi cùng thành
     * hoặc cùng không.
     *
     * @throws BusinessException {@code PLAN_INVALID}, {@code SUGGESTION_NOT_OPEN}, lỗi của đề nghị mua và lệnh sản xuất
     */
    @PreAuthorize("hasAuthority('manufacturing.plan:update')")
    @Transactional
    public Converted convert(Conversion conversion) {
        locks.lock(SUGGESTIONS_LOCK);
        List<MrpSuggestion> selected = suggestions.findAllById(conversion.suggestionIds());
        if (selected.size() < conversion.suggestionIds().size()
                || selected.stream().anyMatch(line -> line.getStatus() != SuggestionStatus.OPEN)) {
            throw new BusinessException(
                    ManufacturingErrorCode.SUGGESTION_NOT_OPEN,
                    "Có đề xuất đã chuyển đổi hoặc đã bị lần chạy MRP sau thay: tải lại danh sách.");
        }
        List<MrpSuggestion> buys = ofKind(selected, ProcurementType.BUY);
        List<MrpSuggestion> makes = ofKind(selected, ProcurementType.MAKE);
        PurchaseTarget purchase = conversion.purchase();
        ProductionTarget production = conversion.production();
        List<FieldViolation> violations = new ArrayList<>();
        if (!buys.isEmpty() && purchase == null) {
            violations.add(new FieldViolation("purchase", "Có đề xuất mua: cần bộ phận đề nghị mua."));
        }
        if (!makes.isEmpty() && production == null) {
            violations.add(new FieldViolation("production", "Có đề xuất làm: cần phân xưởng và kho."));
        }
        if (!violations.isEmpty()) {
            throw invalid(violations);
        }
        UUID requisitionId = buys.isEmpty() || purchase == null ? null : buy(buys, purchase, conversion.docDate());
        List<UUID> orderIds = new ArrayList<>();
        if (production != null) {
            makes.forEach(line -> orderIds.add(make(line, production, conversion.docDate())));
        }
        suggestions.saveAllAndFlush(selected);
        selected.stream().map(MrpSuggestion::getMrpRunId).distinct().forEach(id -> platform.notifyChange(TOPIC, id));
        return new Converted(requisitionId, List.copyOf(orderIds));
    }

    private UUID buy(List<MrpSuggestion> lines, PurchaseTarget target, LocalDate docDate) {
        String description = target.description();
        UUID id = purchasing.createRequisition(
                target.orgUnitId(),
                docDate,
                description == null || description.isBlank() ? "Đề nghị mua theo MRP" : description.strip(),
                lines.stream()
                        .map(line -> new PurchasingApi.RequisitionLineDraft(
                                line.getItemId(),
                                masterData
                                        .item(line.getItemId())
                                        .map(ItemInfo::baseUomId)
                                        .orElseThrow(),
                                line.getQuantity(),
                                line.getNeedDate(),
                                "Đặt mua trước ngày " + line.getStartDate()))
                        .toList());
        lines.forEach(line -> line.convertedTo(REQUISITION, id));
        return id;
    }

    /** Ngày bắt đầu đã qua thì lệnh bắt đầu ở ngày chứng từ. */
    private UUID make(MrpSuggestion line, ProductionTarget target, LocalDate docDate) {
        LocalDate start = later(line.getStartDate(), docDate);
        UUID id = orders.create(new ProductionOrderService.OrderContent(
                        target.orgUnitId(),
                        docDate,
                        line.getItemId(),
                        line.getQuantity(),
                        target.materialWarehouseId(),
                        target.receiptWarehouseId(),
                        start,
                        later(line.getNeedDate(), start),
                        "Theo MRP, cần ngày " + line.getNeedDate(),
                        null,
                        null))
                .requireId();
        line.convertedTo(ProductionOrder.DOCUMENT_TYPE, id);
        return id;
    }

    private static LocalDate later(LocalDate a, LocalDate b) {
        return a.isBefore(b) ? b : a;
    }

    private static List<MrpSuggestion> ofKind(List<MrpSuggestion> lines, ProcurementType kind) {
        return lines.stream().filter(line -> line.getKind() == kind).toList();
    }

    private static BusinessException invalid(List<FieldViolation> violations) {
        return new BusinessException(ManufacturingErrorCode.PLAN_INVALID, "Yêu cầu MRP không hợp lệ.", violations);
    }
}
