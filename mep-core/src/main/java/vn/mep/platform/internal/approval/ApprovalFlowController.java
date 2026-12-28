package vn.mep.platform.internal.approval;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.internal.approval.ApprovalFlowService.FlowDetail;
import vn.mep.platform.internal.approval.FlowCoverage.FlowProblem;
import vn.mep.platform.internal.document.ApprovalFlowTypes.ApprovalFlowType;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Quản lý luồng duyệt và hạn mức duyệt ({@code /api/approval-flows}; mục 10.4, ADR 0022). Controller chỉ chuyển lời gọi sang
 * {@link ApprovalFlowService} (quyền kiểm ở service) và không nhận tenant từ request. Sửa cần {@code If-Match} là
 * {@code ETag} của lần đọc trước (ADR 0014); {@code POST} cần {@code Idempotency-Key}.
 */
@RestController
@Profile("api")
@RequestMapping("/api/approval-flows")
public class ApprovalFlowController {

    private final ApprovalFlowService service;

    ApprovalFlowController(ApprovalFlowService service) {
        this.service = service;
    }

    /** Danh sách luồng duyệt, có thể lọc theo loại chứng từ. */
    @GetMapping
    public PageResult<FlowSummary> flows(
            @RequestParam(name = "docType", required = false) @Nullable String docType,
            @SortableBy(
                            value = {"docType", "name", "priority", "createdAt"},
                            defaultSort = "docType,asc")
                    PageQuery pageQuery) {
        Page<ApprovalFlow> page = service.page(docType, pageQuery.toPageable());
        Map<UUID, Integer> counts = service.levelCounts(
                page.getContent().stream().map(ApprovalFlow::requireId).toList());
        return PageResult.of(page)
                .map(flow -> new FlowSummary(
                        flow.requireId(),
                        flow.getDocType(),
                        flow.getName(),
                        flow.getMinAmount(),
                        flow.getMaxAmount(),
                        flow.getPriority(),
                        flow.isActive(),
                        counts.getOrDefault(flow.requireId(), 0),
                        version(flow)));
    }

    /** Mọi loại lập được luồng: có chia được theo ngưỡng tiền không, có bắt buộc phải có luồng không. */
    @GetMapping("/types")
    public List<ApprovalFlowType> types() {
        return service.listTypes();
    }

    /** Các loại mà cấu hình hiện tại làm chứng từ bị kẹt hoặc được duyệt lỏng; danh sách rỗng là không có gì phải xem. */
    @GetMapping("/coverage")
    public List<FlowTypeWarnings> coverage() {
        return service.coverage().stream()
                .map(each -> new FlowTypeWarnings(
                        each.type().type(),
                        each.type().required(),
                        each.findings().stream()
                                .map(finding -> new FlowWarning(
                                        finding.problem(),
                                        finding.flowId(),
                                        finding.levelNo(),
                                        finding.roleId(),
                                        finding.from(),
                                        finding.to()))
                                .toList()))
                .toList();
    }

    @PostMapping
    public ResponseEntity<FlowView> create(@Valid @RequestBody CreateFlowRequest request) {
        FlowDetail created = service.create(
                request.docType(),
                request.name(),
                request.minAmount(),
                request.maxAmount(),
                request.priority(),
                request.active(),
                request.roleIds());
        return ResponseEntity.created(
                        URI.create("/api/approval-flows/" + created.flow().requireId()))
                .eTag(ETags.of(created.flow()))
                .body(view(created));
    }

    @GetMapping("/{id}")
    public ResponseEntity<FlowView> flow(@PathVariable UUID id) {
        FlowDetail detail = service.get(id);
        return ResponseEntity.ok().eTag(ETags.of(detail.flow())).body(view(detail));
    }

    /** Thay tên, khoảng giá trị, độ ưu tiên, trạng thái và danh sách cấp (loại chứng từ không đổi). */
    @PutMapping("/{id}")
    public ResponseEntity<FlowView> update(
            @PathVariable UUID id,
            @RequestHeader(name = "If-Match", required = false) @Nullable String ifMatch,
            @Valid @RequestBody UpdateFlowRequest request) {
        FlowDetail updated = service.update(
                id,
                ETags.parseIfMatch(ifMatch),
                request.name(),
                request.minAmount(),
                request.maxAmount(),
                request.priority(),
                request.active(),
                request.roleIds());
        return ResponseEntity.ok().eTag(ETags.of(updated.flow())).body(view(updated));
    }

    private static long version(ApprovalFlow flow) {
        return Objects.requireNonNull(flow.getVersion(), "version");
    }

    private static FlowView view(FlowDetail detail) {
        ApprovalFlow flow = detail.flow();
        return new FlowView(
                flow.requireId(),
                flow.getDocType(),
                flow.getName(),
                flow.getMinAmount(),
                flow.getMaxAmount(),
                flow.getPriority(),
                flow.isActive(),
                detail.roleIds(),
                version(flow));
    }

    /** Cảnh báo của một loại luồng; {@code required}: thiếu luồng khớp thì không trình được, không phải duyệt một cấp. */
    public record FlowTypeWarnings(String docType, boolean required, List<FlowWarning> warnings) {}

    /**
     * Một cảnh báo.
     *
     * @param from đầu khoảng giá trị bị hở (tính cả giá trị này)
     * @param to cuối khoảng bị hở (không tính giá trị này); trống là không có cận trên
     */
    public record FlowWarning(
            FlowProblem problem,
            @Nullable UUID flowId,
            @Nullable Integer levelNo,
            @Nullable UUID roleId,
            @Nullable BigDecimal from,
            @Nullable BigDecimal to) {}

    /** Dòng của danh sách luồng. */
    public record FlowSummary(
            UUID id,
            String docType,
            String name,
            @Nullable BigDecimal minAmount,
            @Nullable BigDecimal maxAmount,
            int priority,
            boolean active,
            int levelCount,
            long version) {}

    /** Luồng kèm vai trò của từng cấp theo thứ tự (phần tử đầu là cấp 1). */
    public record FlowView(
            UUID id,
            String docType,
            String name,
            @Nullable BigDecimal minAmount,
            @Nullable BigDecimal maxAmount,
            int priority,
            boolean active,
            List<UUID> roleIds,
            long version) {}

    /** Body tạo luồng. */
    public record CreateFlowRequest(
            @NotBlank @Size(max = 30) String docType,
            @NotBlank @Size(max = 100) String name,
            @Nullable BigDecimal minAmount,
            @Nullable BigDecimal maxAmount,
            @Min(0) int priority,
            boolean active,

            @NotEmpty @Size(max = ApprovalFlowService.MAX_LEVELS)
            List<@NotNull UUID> roleIds) {}

    /** Body thay luồng (loại chứng từ không đổi). */
    public record UpdateFlowRequest(
            @NotBlank @Size(max = 100) String name,
            @Nullable BigDecimal minAmount,
            @Nullable BigDecimal maxAmount,
            @Min(0) int priority,
            boolean active,

            @NotEmpty @Size(max = ApprovalFlowService.MAX_LEVELS)
            List<@NotNull UUID> roleIds) {}
}
