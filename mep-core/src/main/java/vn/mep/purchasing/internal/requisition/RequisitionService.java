package vn.mep.purchasing.internal.requisition;

import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DataScopes;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.OrgUnitDirectory;
import vn.mep.platform.kernel.TextSearch;
import vn.mep.purchasing.internal.ItemLines;
import vn.mep.purchasing.internal.PurchaseFilters;
import vn.mep.purchasing.internal.PurchasingErrorCode;
import vn.mep.purchasing.internal.order.PurchaseOrder;

/**
 * Đề nghị mua (thiết kế GĐ 2 mục 5.1): lập, sửa, xóa nháp, trình ({@code purchasing.requisition:create}), duyệt và trả về
 * ({@code :approve}), xem ({@code :read}). Duyệt đủ cấp thì dừng ở {@code APPROVED}: không sự kiện, không bút toán.
 */
@Service
public class RequisitionService {

    static final String TOPIC = "pur.requisition";

    private static final String READ = "purchasing.requisition:read";
    private static final String CREATE = "purchasing.requisition:create";
    private static final String APPROVE = "purchasing.requisition:approve";

    private final RequisitionRepository requisitions;
    private final DocumentLifecycle lifecycle;
    private final MasterDataApi masterData;
    private final OrgUnitDirectory orgUnits;
    private final DataScopes scopes;
    private final PlatformApi platform;

    RequisitionService(
            RequisitionRepository requisitions,
            DocumentLifecycle lifecycle,
            MasterDataApi masterData,
            OrgUnitDirectory orgUnits,
            DataScopes scopes,
            PlatformApi platform) {
        this.requisitions = requisitions;
        this.lifecycle = lifecycle;
        this.masterData = masterData;
        this.orgUnits = orgUnits;
        this.scopes = scopes;
        this.platform = platform;
    }

    /**
     * Điều kiện của danh sách; trống là không lọc.
     *
     * @param awaitingOrder chỉ đề nghị đã duyệt mà chưa thành đơn mua
     */
    public record Filter(
            @Nullable String q,
            @Nullable DocumentStatus status,
            @Nullable UUID orgUnitId,
            boolean awaitingOrder) {}

    /** Một dòng đề nghị. */
    public record LineInput(
            UUID itemId,
            UUID uomId,
            BigDecimal quantity,
            @Nullable LocalDate needDate,
            @Nullable String note) {

        public LineInput {
            Objects.requireNonNull(itemId, "itemId");
            Objects.requireNonNull(uomId, "uomId");
            Objects.requireNonNull(quantity, "quantity");
        }
    }

    /** Nội dung đề nghị khi lập hoặc sửa. */
    public record RequisitionContent(UUID orgUnitId, LocalDate docDate, String description, List<LineInput> lines) {

        public RequisitionContent {
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(description, "description");
            lines = List.copyOf(lines);
        }
    }

    @PreAuthorize("hasAuthority('purchasing.requisition:read')")
    @Transactional(readOnly = true)
    public Page<Requisition> page(LocalDate from, LocalDate to, Filter filter, Pageable pageable) {
        Specification<Requisition> inRange = PurchaseFilters.dated(from, to);
        Page<Requisition> page = requisitions.findAll(
                inRange.and(scopes.of(READ).in("orgUnitId"))
                        .and(TextSearch.equal("status", filter.status()))
                        .and(TextSearch.equal("orgUnitId", filter.orgUnitId()))
                        .and(filter.awaitingOrder() ? awaitingOrder() : Specification.unrestricted())
                        .and(TextSearch.of(filter.q()).in("docNo", "description")),
                pageable);
        showOrders(page.getContent());
        return page;
    }

    /** Đề nghị đã duyệt mà chưa có đơn mua nào. */
    private static Specification<Requisition> awaitingOrder() {
        return (root, query, cb) -> {
            Subquery<Integer> order = Objects.requireNonNull(query).subquery(Integer.class);
            Root<PurchaseOrder> from = order.from(PurchaseOrder.class);
            order.select(cb.literal(1)).where(cb.equal(from.get("requisitionId"), root.get("id")));
            return cb.and(cb.equal(root.get("status"), DocumentStatus.APPROVED), cb.not(cb.exists(order)));
        };
    }

    private void showOrders(List<Requisition> shown) {
        Map<UUID, UUID> orderIds = new HashMap<>();
        requisitions
                .findOrders(shown.stream().map(Requisition::requireId).toList())
                .forEach(link -> orderIds.put(link.getRequisitionId(), link.getOrderId()));
        shown.forEach(requisition -> requisition.showPurchaseOrder(orderIds.get(requisition.requireId())));
    }

    @PreAuthorize("hasAuthority('purchasing.requisition:read')")
    @Transactional(readOnly = true)
    public Requisition get(UUID id) {
        return loaded(readable(id));
    }

    /** @throws BusinessException {@code REQUISITION_INVALID} */
    @PreAuthorize("hasAuthority('purchasing.requisition:create')")
    @Transactional
    public Requisition create(RequisitionContent content) {
        requireScope(CREATE, content.orgUnitId());
        List<RequisitionLine.Content> lines = checked(content);
        Requisition saved = requisitions.saveAndFlush(
                new Requisition(content.orgUnitId(), content.docDate(), content.description(), lines));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /** @throws BusinessException {@code REQUISITION_INVALID}, {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE} */
    @PreAuthorize("hasAuthority('purchasing.requisition:create')")
    @Transactional
    public Requisition update(UUID id, long expectedVersion, RequisitionContent content) {
        Requisition requisition = requisitions.findForLineEdit(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, requisition.getOrgUnitId());
        ETags.requireVersion(requisition, expectedVersion + 1);
        requireDraft(requisition);
        requireScope(CREATE, content.orgUnitId());
        List<RequisitionLine.Content> lines = checked(content);
        requisition.change(content.orgUnitId(), content.docDate(), content.description());
        requisition.replaceLines(lines);
        Requisition saved = requisitions.saveAndFlush(requisition);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('purchasing.requisition:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        Requisition requisition = writable(id, CREATE);
        ETags.requireVersion(requisition, expectedVersion);
        requireDraft(requisition);
        requisitions.delete(requisition);
        requisitions.flush();
        platform.notifyChange(TOPIC, id);
    }

    @PreAuthorize("hasAuthority('purchasing.requisition:create')")
    @Transactional
    public Requisition submit(UUID id, @Nullable String comment) {
        Requisition requisition = loaded(writable(id, CREATE));
        recheck(requisition);
        lifecycle.submit(requisition, comment);
        Requisition saved = requisitions.saveAndFlush(requisition);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('purchasing.requisition:approve')")
    @Transactional
    public Requisition approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        Requisition requisition = writable(id, APPROVE);
        ETags.requireVersion(requisition, expectedVersion);
        lifecycle.approve(loaded(requisition), comment, exceptionReason);
        Requisition saved = requisitions.saveAndFlush(requisition);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('purchasing.requisition:approve')")
    @Transactional
    public Requisition returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        Requisition requisition = writable(id, APPROVE);
        ETags.requireVersion(requisition, expectedVersion);
        lifecycle.returnToDraft(requisition, comment);
        Requisition saved = requisitions.saveAndFlush(requisition);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('purchasing.requisition:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(readable(id));
    }

    private List<RequisitionLine.Content> checked(RequisitionContent content) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!orgUnits.existsActive(content.orgUnitId())) {
            violations.add(new FieldViolation("orgUnitId", "Bộ phận đã ngừng dùng hoặc không có trong doanh nghiệp."));
        }
        if (content.lines().isEmpty()) {
            violations.add(new FieldViolation("lines", "Đề nghị mua cần ít nhất một dòng."));
        }
        List<RequisitionLine.Content> lines = new ArrayList<>();
        for (int i = 0; i < content.lines().size(); i++) {
            LineInput line = content.lines().get(i);
            ItemLines.check(masterData, "lines[" + i + "].", line.itemId(), line.uomId(), line.quantity(), violations);
            lines.add(new RequisitionLine.Content(
                    line.itemId(), line.uomId(), line.quantity(), line.needDate(), ItemLines.blankToNull(line.note())));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    PurchasingErrorCode.REQUISITION_INVALID, "Đề nghị mua không hợp lệ.", violations);
        }
        return lines;
    }

    /** Kiểm lại lúc trình: bộ phận và mặt hàng còn dùng được. */
    private void recheck(Requisition requisition) {
        checked(new RequisitionContent(
                requisition.getOrgUnitId(),
                requisition.getDocDate(),
                requisition.getDescription(),
                requisition.sortedLines().stream()
                        .map(line -> new LineInput(
                                line.getItemId(),
                                line.getUomId(),
                                line.getQuantity(),
                                line.getNeedDate(),
                                line.getNote()))
                        .toList()));
    }

    private static void requireDraft(Requisition requisition) {
        if (requisition.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ sửa, xóa được đề nghị mua còn nháp.");
        }
    }

    /** Để xem: ngoài phạm vi của quyền xem thì như không có (ADR 0074). */
    private Requisition readable(UUID id) {
        return requisitions
                .findById(id)
                .filter(requisition -> scopes.of(READ).contains(requisition.getOrgUnitId()))
                .orElseThrow(() -> notFound(id));
    }

    /** Để ghi: ngoài phạm vi của {@code permission} thì 403. */
    private Requisition writable(UUID id, String permission) {
        Requisition requisition = requisitions.findById(id).orElseThrow(() -> notFound(id));
        requireScope(permission, requisition.getOrgUnitId());
        return requisition;
    }

    private void requireScope(String permission, UUID orgUnitId) {
        scopes.requireWriteScope(permission, orgUnitId, "đề nghị mua");
    }

    private Requisition loaded(Requisition requisition) {
        requisition.sortedLines();
        showOrders(List.of(requisition));
        return requisition;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy đề nghị mua " + id);
    }
}
