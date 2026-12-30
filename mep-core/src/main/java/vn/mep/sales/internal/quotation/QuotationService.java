package vn.mep.sales.internal.quotation;

import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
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
import vn.mep.sales.internal.SalesErrorCode;
import vn.mep.sales.internal.SalesFilters;
import vn.mep.sales.internal.order.SalesOrder;
import vn.mep.sales.internal.pricelist.SalesLinePricing;

/**
 * Báo giá (thiết kế GĐ 2 mục 6.2): lập, sửa, xóa nháp, trình ({@code sales.quote:create}), duyệt và trả về
 * ({@code sales.quote:approve}, luồng của loại {@code QUOTATION} theo tổng sau thuế; không có luồng nào khớp thì một cấp), xem
 * ({@code sales.quote:read}). Khách hàng đang dùng, đơn vị đang dùng; dòng tính bằng {@link SalesLinePricing} (giá trống thì lấy
 * bảng giá). Báo giá dừng ở {@code APPROVED}, không bút toán; lập đơn bán từ báo giá ở service đơn bán. Báo giá không kiểm mức
 * chiết khấu tối đa: đơn bán lập từ nó mới kiểm, và vượt thì đơn đi luồng ngoại lệ. Xem và ghi theo phạm vi đơn vị của quyền
 * (ADR 0074).
 */
@Service
public class QuotationService {

    static final String TOPIC = "sal.quotation";

    private static final String READ = "sales.quote:read";
    private static final String CREATE = "sales.quote:create";
    private static final String APPROVE = "sales.quote:approve";

    private final QuotationRepository quotations;
    private final DocumentLifecycle lifecycle;
    private final SalesLinePricing pricing;
    private final MasterDataApi masterData;
    private final OrgUnitDirectory orgUnits;
    private final PlatformApi platform;
    private final DataScopes scopes;

    QuotationService(
            QuotationRepository quotations,
            DocumentLifecycle lifecycle,
            SalesLinePricing pricing,
            MasterDataApi masterData,
            OrgUnitDirectory orgUnits,
            PlatformApi platform,
            DataScopes scopes) {
        this.quotations = quotations;
        this.lifecycle = lifecycle;
        this.pricing = pricing;
        this.masterData = masterData;
        this.orgUnits = orgUnits;
        this.platform = platform;
        this.scopes = scopes;
    }

    /** Nội dung báo giá khi lập hoặc sửa. */
    public record QuotationContent(
            UUID orgUnitId,
            LocalDate docDate,
            UUID customerId,
            @Nullable LocalDate validUntil,
            String description,
            List<SalesLinePricing.LineInput> lines) {

        public QuotationContent {
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(customerId, "customerId");
            Objects.requireNonNull(description, "description");
            lines = List.copyOf(lines);
        }
    }

    /**
     * Điều kiện của danh sách; trống là không lọc.
     *
     * @param awaitingOrder chỉ báo giá đã duyệt mà chưa thành đơn bán, kể cả báo giá đã hết hiệu lực
     */
    public record Filter(
            @Nullable String q,
            @Nullable DocumentStatus status,
            @Nullable UUID customerId,
            @Nullable UUID orgUnitId,
            boolean awaitingOrder) {}

    @PreAuthorize("hasAuthority('sales.quote:read')")
    @Transactional(readOnly = true)
    public Page<Quotation> page(LocalDate from, LocalDate to, Filter filter, Pageable pageable) {
        Specification<Quotation> inRange = SalesFilters.dated(from, to);
        Page<Quotation> page = quotations.findAll(
                inRange.and(scopes.of(READ).in("orgUnitId"))
                        .and(TextSearch.equal("status", filter.status()))
                        .and(TextSearch.equal("customerId", filter.customerId()))
                        .and(TextSearch.equal("orgUnitId", filter.orgUnitId()))
                        .and(filter.awaitingOrder() ? awaitingOrder() : Specification.unrestricted())
                        .and(TextSearch.of(filter.q()).in("docNo", "description")),
                pageable);
        showOrders(page.getContent());
        return page;
    }

    /** Báo giá đã duyệt mà chưa có đơn bán nào. */
    private static Specification<Quotation> awaitingOrder() {
        return (root, query, cb) -> {
            Subquery<Integer> order = Objects.requireNonNull(query).subquery(Integer.class);
            Root<SalesOrder> from = order.from(SalesOrder.class);
            order.select(cb.literal(1)).where(cb.equal(from.get("quotationId"), root.get("id")));
            return cb.and(cb.equal(root.get("status"), DocumentStatus.APPROVED), cb.not(cb.exists(order)));
        };
    }

    private void showOrders(List<Quotation> shown) {
        Map<UUID, UUID> orderIds = new HashMap<>();
        quotations
                .findOrders(shown.stream().map(Quotation::requireId).toList())
                .forEach(link -> orderIds.put(link.getQuotationId(), link.getOrderId()));
        shown.forEach(quotation -> quotation.showSalesOrder(orderIds.get(quotation.requireId())));
    }

    @PreAuthorize("hasAuthority('sales.quote:read')")
    @Transactional(readOnly = true)
    public Quotation get(UUID id) {
        return shown(readable(id));
    }

    /** @throws BusinessException {@code QUOTATION_INVALID}, {@code REFERENCE_INVALID} */
    @PreAuthorize("hasAuthority('sales.quote:create')")
    @Transactional
    public Quotation create(QuotationContent content) {
        requireScope(CREATE, content.orgUnitId());
        List<SalesLinePricing.Computed> lines = checked(content);
        Quotation saved = quotations.saveAndFlush(new Quotation(header(content), lines));
        platform.notifyChange(TOPIC, saved.requireId());
        return shown(saved);
    }

    /** @throws BusinessException {@code QUOTATION_INVALID}, {@code REFERENCE_INVALID}, {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE} */
    @PreAuthorize("hasAuthority('sales.quote:create')")
    @Transactional
    public Quotation update(UUID id, long expectedVersion, QuotationContent content) {
        Quotation quotation = quotations.findForLineEdit(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, quotation.getOrgUnitId());
        ETags.requireVersion(quotation, expectedVersion + 1);
        requireDraft(quotation);
        requireScope(CREATE, content.orgUnitId());
        List<SalesLinePricing.Computed> lines = checked(content);
        quotation.changeHeader(header(content));
        quotation.replaceLines(lines);
        Quotation saved = quotations.saveAndFlush(quotation);
        platform.notifyChange(TOPIC, id);
        return shown(saved);
    }

    @PreAuthorize("hasAuthority('sales.quote:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        Quotation quotation = writable(id, CREATE);
        ETags.requireVersion(quotation, expectedVersion);
        requireDraft(quotation);
        quotations.delete(quotation);
        quotations.flush();
        platform.notifyChange(TOPIC, id);
    }

    /** Trình: kiểm lại khách hàng và đơn vị còn dùng được. */
    @PreAuthorize("hasAuthority('sales.quote:create')")
    @Transactional
    public Quotation submit(UUID id, @Nullable String comment) {
        Quotation quotation = loaded(writable(id, CREATE));
        requireUsable(quotation.getOrgUnitId(), quotation.getCustomerId());
        lifecycle.submit(quotation, comment);
        Quotation saved = quotations.saveAndFlush(quotation);
        platform.notifyChange(TOPIC, id);
        return shown(saved);
    }

    @PreAuthorize("hasAuthority('sales.quote:approve')")
    @Transactional
    public Quotation approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        Quotation quotation = writable(id, APPROVE);
        ETags.requireVersion(quotation, expectedVersion);
        loaded(quotation);
        requireUsable(quotation.getOrgUnitId(), quotation.getCustomerId());
        lifecycle.approve(quotation, comment, exceptionReason);
        Quotation saved = quotations.saveAndFlush(quotation);
        platform.notifyChange(TOPIC, id);
        return shown(saved);
    }

    @PreAuthorize("hasAuthority('sales.quote:approve')")
    @Transactional
    public Quotation returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        Quotation quotation = writable(id, APPROVE);
        ETags.requireVersion(quotation, expectedVersion);
        lifecycle.returnToDraft(quotation, comment);
        Quotation saved = quotations.saveAndFlush(quotation);
        platform.notifyChange(TOPIC, id);
        return shown(saved);
    }

    @PreAuthorize("hasAuthority('sales.quote:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(readable(id));
    }

    private List<SalesLinePricing.Computed> checked(QuotationContent content) {
        List<FieldViolation> violations = new ArrayList<>();
        if (content.lines().isEmpty()) {
            violations.add(new FieldViolation("lines", "Báo giá cần ít nhất một dòng."));
        }
        if (content.validUntil() != null && content.validUntil().isBefore(content.docDate())) {
            violations.add(new FieldViolation("validUntil", "Ngày hết hiệu lực không trước ngày báo giá."));
        }
        List<SalesLinePricing.Computed> lines =
                pricing.compute(content.customerId(), content.docDate(), content.lines(), violations);
        if (!violations.isEmpty()) {
            throw new BusinessException(SalesErrorCode.QUOTATION_INVALID, "Báo giá không hợp lệ.", violations);
        }
        requireUsable(content.orgUnitId(), content.customerId());
        return lines;
    }

    private void requireUsable(UUID orgUnitId, UUID customerId) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!orgUnits.existsActive(orgUnitId)) {
            violations.add(new FieldViolation("orgUnitId", "Đơn vị đã ngừng dùng hoặc không có trong doanh nghiệp."));
        }
        if (!masterData.customerUsable(customerId)) {
            violations.add(
                    new FieldViolation("customerId", "Khách hàng chưa được duyệt, đã ngừng dùng hoặc không có."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    SalesErrorCode.REFERENCE_INVALID, "Báo giá có tham chiếu không dùng được.", violations);
        }
    }

    private static Quotation.Header header(QuotationContent content) {
        return new Quotation.Header(
                content.orgUnitId(),
                content.docDate(),
                content.customerId(),
                content.validUntil(),
                content.description());
    }

    private static void requireDraft(Quotation quotation) {
        if (quotation.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ sửa, xóa được báo giá còn nháp.");
        }
    }

    /** Để xem: ngoài phạm vi của quyền xem thì như không có (ADR 0074). */
    private Quotation readable(UUID id) {
        return quotations
                .findById(id)
                .filter(quotation -> scopes.of(READ).contains(quotation.getOrgUnitId()))
                .orElseThrow(() -> notFound(id));
    }

    /** Để ghi: ngoài phạm vi của {@code permission} thì 403. */
    private Quotation writable(UUID id, String permission) {
        Quotation quotation = quotations.findById(id).orElseThrow(() -> notFound(id));
        requireScope(permission, quotation.getOrgUnitId());
        return quotation;
    }

    private void requireScope(String permission, UUID orgUnitId) {
        scopes.requireWriteScope(permission, orgUnitId, "báo giá");
    }

    /** Nạp đủ phần màn hình cần: các dòng và đơn bán lập từ báo giá. */
    private Quotation shown(Quotation quotation) {
        showOrders(List.of(quotation));
        return loaded(quotation);
    }

    private static Quotation loaded(Quotation quotation) {
        quotation.sortedLines();
        return quotation;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy báo giá " + id);
    }
}
