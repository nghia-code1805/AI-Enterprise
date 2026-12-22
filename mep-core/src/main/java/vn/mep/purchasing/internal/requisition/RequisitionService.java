package vn.mep.purchasing.internal.requisition;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.OrgUnitDirectory;
import vn.mep.purchasing.internal.ItemLines;
import vn.mep.purchasing.internal.PurchasingErrorCode;

/**
 * Đề nghị mua (thiết kế GĐ 2 mục 5.1): lập, sửa, xóa nháp, trình ({@code purchasing.requisition:create}), duyệt và trả về
 * ({@code :approve}), xem ({@code :read}). Duyệt đủ cấp thì dừng ở {@code APPROVED}: không sự kiện, không bút toán.
 */
@Service
public class RequisitionService {

    static final String TOPIC = "pur.requisition";

    private final RequisitionRepository requisitions;
    private final DocumentLifecycle lifecycle;
    private final MasterDataApi masterData;
    private final OrgUnitDirectory orgUnits;
    private final PlatformApi platform;

    RequisitionService(
            RequisitionRepository requisitions,
            DocumentLifecycle lifecycle,
            MasterDataApi masterData,
            OrgUnitDirectory orgUnits,
            PlatformApi platform) {
        this.requisitions = requisitions;
        this.lifecycle = lifecycle;
        this.masterData = masterData;
        this.orgUnits = orgUnits;
        this.platform = platform;
    }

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
    public Page<Requisition> page(LocalDate from, LocalDate to, @Nullable DocumentStatus status, Pageable pageable) {
        if (from.isAfter(to)) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("from", "Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.")));
        }
        return status == null
                ? requisitions.findByDocDateBetween(from, to, pageable)
                : requisitions.findByDocDateBetweenAndStatus(from, to, status, pageable);
    }

    @PreAuthorize("hasAuthority('purchasing.requisition:read')")
    @Transactional(readOnly = true)
    public Requisition get(UUID id) {
        return loaded(find(id));
    }

    /** @throws BusinessException {@code REQUISITION_INVALID} */
    @PreAuthorize("hasAuthority('purchasing.requisition:create')")
    @Transactional
    public Requisition create(RequisitionContent content) {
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
        ETags.requireVersion(requisition, expectedVersion + 1);
        requireDraft(requisition);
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
        Requisition requisition = find(id);
        ETags.requireVersion(requisition, expectedVersion);
        requireDraft(requisition);
        requisitions.delete(requisition);
        requisitions.flush();
        platform.notifyChange(TOPIC, id);
    }

    @PreAuthorize("hasAuthority('purchasing.requisition:create')")
    @Transactional
    public Requisition submit(UUID id, @Nullable String comment) {
        Requisition requisition = loaded(find(id));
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
        Requisition requisition = find(id);
        ETags.requireVersion(requisition, expectedVersion);
        lifecycle.approve(loaded(requisition), comment, exceptionReason);
        Requisition saved = requisitions.saveAndFlush(requisition);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('purchasing.requisition:approve')")
    @Transactional
    public Requisition returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        Requisition requisition = find(id);
        ETags.requireVersion(requisition, expectedVersion);
        lifecycle.returnToDraft(requisition, comment);
        Requisition saved = requisitions.saveAndFlush(requisition);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('purchasing.requisition:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(find(id));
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

    private Requisition find(UUID id) {
        return requisitions.findById(id).orElseThrow(() -> notFound(id));
    }

    private static Requisition loaded(Requisition requisition) {
        requisition.sortedLines();
        return requisition;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy đề nghị mua " + id);
    }
}
