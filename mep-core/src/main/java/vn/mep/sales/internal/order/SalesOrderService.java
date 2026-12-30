package vn.mep.sales.internal.order;

import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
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
import vn.mep.inventory.InventoryApi;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DataScopes;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.OrgUnitDirectory;
import vn.mep.platform.kernel.TextSearch;
import vn.mep.sales.internal.SalesErrorCode;
import vn.mep.sales.internal.SalesFilters;
import vn.mep.sales.internal.SalesLocks;
import vn.mep.sales.internal.pricelist.SalesLinePricing;
import vn.mep.sales.internal.quotation.Quotation;
import vn.mep.sales.internal.quotation.QuotationLine;
import vn.mep.sales.internal.quotation.QuotationRepository;
import vn.mep.sales.internal.setting.SalesSettingService;

/**
 * Đơn bán (thiết kế GĐ 2 mục 6.2, 6.3): lập, sửa, xóa nháp, lập từ báo giá, trình ({@code sales.order:create}), duyệt và trả về
 * ({@code :approve}), đóng phần còn lại ({@code :cancel}), xem ({@code :read}).
 * <ul>
 *   <li>Khách hàng đang dùng, kho xuất đang dùng (kho thường hoặc kho hàng gửi bán), đơn vị đang dùng; dòng tính bằng
 *       {@link SalesLinePricing}.</li>
 *   <li><b>Trình</b> (dưới khóa {@code SalesLocks.customer}): tính mức dùng hạn mức công nợ ({@link CreditCheck}, ADR 0047) và
 *       so chiết khấu từng dòng với mức tối đa của cài đặt; vượt thì đặt {@link ExceptionReason}, đơn đi luồng
 *       {@code SALES_ORDER_EXCEPTION} (bắt buộc có luồng cấu hình). Phản hồi kèm các mặt hàng thiếu so với số có thể bán, không
 *       chặn (D-5).</li>
 *   <li><b>Duyệt cấp cuối</b> (khóa khách hàng rồi đơn): tính lại mức dùng; đơn không mang lý do hạn mức mà nay vượt thì
 *       {@code 409 MEP-SAL-CREDIT-LIMIT-EXCEEDED}. Rồi giữ hàng ({@code InventoryApi.reserve}, giữ phần có) và ghi số đang giữ.</li>
 *   <li><b>Đóng</b>: nhả giữ hàng, đơn không nhận phiếu xuất mới (D-15).</li>
 * </ul>
 * Xem và ghi theo phạm vi đơn vị của quyền (ADR 0074); hạn mức công nợ và tồn vẫn tính trên cả doanh nghiệp.
 */
@Service
public class SalesOrderService {

    static final String TOPIC = "sal.sales_order";

    /** Quyền lập đơn; mẫu nhập đơn đang dở đầu kỳ xét phạm vi của nó cho từng dòng. */
    static final String CREATE = "sales.order:create";

    private static final String READ = "sales.order:read";
    private static final String APPROVE = "sales.order:approve";
    private static final String CANCEL = "sales.order:cancel";

    private final SalesOrderRepository orders;
    private final QuotationRepository quotations;
    private final DocumentLifecycle lifecycle;
    private final SalesLinePricing pricing;
    private final SalesSettingService settings;
    private final CreditCheck credit;
    private final OrderLineCounters counters;
    private final SalesLocks locks;
    private final InventoryApi inventory;
    private final MasterDataApi masterData;
    private final OrgUnitDirectory orgUnits;
    private final PlatformApi platform;
    private final DataScopes scopes;
    private final Clock clock;

    SalesOrderService(
            SalesOrderRepository orders,
            QuotationRepository quotations,
            DocumentLifecycle lifecycle,
            SalesLinePricing pricing,
            SalesSettingService settings,
            CreditCheck credit,
            OrderLineCounters counters,
            SalesLocks locks,
            InventoryApi inventory,
            MasterDataApi masterData,
            OrgUnitDirectory orgUnits,
            PlatformApi platform,
            DataScopes scopes,
            Clock clock) {
        this.orders = orders;
        this.quotations = quotations;
        this.lifecycle = lifecycle;
        this.pricing = pricing;
        this.settings = settings;
        this.credit = credit;
        this.counters = counters;
        this.locks = locks;
        this.inventory = inventory;
        this.masterData = masterData;
        this.orgUnits = orgUnits;
        this.platform = platform;
        this.scopes = scopes;
        this.clock = clock;
    }

    /** Nội dung đơn khi lập hoặc sửa. */
    public record OrderContent(
            UUID orgUnitId,
            LocalDate docDate,
            UUID customerId,
            UUID warehouseId,
            @Nullable LocalDate deliveryDate,
            String description,
            List<SalesLinePricing.LineInput> lines) {

        public OrderContent {
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(customerId, "customerId");
            Objects.requireNonNull(warehouseId, "warehouseId");
            Objects.requireNonNull(description, "description");
            lines = List.copyOf(lines);
        }
    }

    /** Lập đơn từ báo giá đã duyệt: khách hàng, đơn vị, dòng (đơn giá, chiết khấu) chép từ báo giá. */
    public record FromQuotationInput(
            UUID quotationId,
            LocalDate docDate,
            UUID warehouseId,
            @Nullable LocalDate deliveryDate,
            @Nullable String description) {

        public FromQuotationInput {
            Objects.requireNonNull(quotationId, "quotationId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(warehouseId, "warehouseId");
        }
    }

    /** Một mặt hàng thiếu so với số có thể bán ở kho xuất lúc trình (đơn vị cơ sở). */
    public record Shortage(UUID itemId, BigDecimal required, BigDecimal available) {}

    /** Số theo dõi của một dòng (đơn vị cơ sở). */
    public record LineCounters(BigDecimal reserved, BigDecimal delivered, BigDecimal invoiced) {}

    /** Kết quả trình: đơn và các mặt hàng thiếu (cảnh báo, không chặn). */
    public record Submitted(SalesOrder order, List<Shortage> shortages) {}

    /**
     * Điều kiện của danh sách; trống là không lọc.
     *
     * @param awaitingDelivery chỉ đơn đã duyệt, chưa đóng, còn dòng chưa giao đủ
     */
    public record Filter(
            @Nullable String q,
            @Nullable DocumentStatus status,
            @Nullable UUID customerId,
            @Nullable UUID orgUnitId,
            @Nullable UUID warehouseId,
            @Nullable UUID quotationId,
            boolean awaitingDelivery) {}

    @PreAuthorize("hasAuthority('sales.order:read')")
    @Transactional(readOnly = true)
    public Page<SalesOrder> page(LocalDate from, LocalDate to, Filter filter, Pageable pageable) {
        Specification<SalesOrder> inRange = SalesFilters.dated(from, to);
        Page<SalesOrder> page = orders.findAll(
                inRange.and(scopes.of(READ).in("orgUnitId"))
                        .and(TextSearch.equal("status", filter.status()))
                        .and(TextSearch.equal("customerId", filter.customerId()))
                        .and(TextSearch.equal("orgUnitId", filter.orgUnitId()))
                        .and(TextSearch.equal("warehouseId", filter.warehouseId()))
                        .and(TextSearch.equal("quotationId", filter.quotationId()))
                        .and(filter.awaitingDelivery() ? awaitingDelivery() : Specification.unrestricted())
                        .and(TextSearch.of(filter.q()).in("docNo", "description", "openingRef")),
                pageable);
        showProgress(page.getContent());
        return page;
    }

    /** Đơn đã duyệt, chưa đóng, còn dòng chưa giao đủ. */
    private static Specification<SalesOrder> awaitingDelivery() {
        return (root, query, cb) -> {
            Subquery<Integer> line = Objects.requireNonNull(query).subquery(Integer.class);
            Root<SalesOrderLine> from = line.from(SalesOrderLine.class);
            line.select(cb.literal(1))
                    .where(
                            cb.equal(from.get("salesOrder"), root),
                            cb.lt(from.<BigDecimal>get("deliveredQuantity"), from.<BigDecimal>get("baseQuantity")));
            return cb.and(
                    cb.equal(root.get("status"), DocumentStatus.APPROVED),
                    cb.isNull(root.get("closedAt")),
                    cb.exists(line));
        };
    }

    private void showProgress(List<SalesOrder> shown) {
        Map<UUID, DeliveryProgress> byOrder = new HashMap<>();
        orders.delivering(shown.stream().map(SalesOrder::requireId).toList())
                .forEach(row -> byOrder.put(
                        row.getOrderId(),
                        DeliveryProgress.of(row.getDelivered().signum() > 0, row.getOpenLines() > 0)));
        shown.forEach(order -> order.showProgress(byOrder.getOrDefault(order.requireId(), DeliveryProgress.NONE)));
    }

    @PreAuthorize("hasAuthority('sales.order:read')")
    @Transactional(readOnly = true)
    public SalesOrder get(UUID id) {
        return loaded(readable(id));
    }

    /**
     * Số đang giữ, đã giao, đã lập hóa đơn của từng dòng, đọc mới (thực thể có thể giữ số cũ vì các cột này ghi bằng JDBC). Ai
     * xem hoặc thao tác được trên đơn thì đọc được (người gọi đã lấy đơn qua một hàm có xét phạm vi), để phản hồi của trình, duyệt, đóng mang số đúng.
     */
    @PreAuthorize(
            "hasAnyAuthority('sales.order:read', 'sales.order:create', 'sales.order:approve', 'sales.order:cancel')")
    @Transactional(readOnly = true)
    public Map<UUID, LineCounters> counters(SalesOrder order) {
        Map<UUID, LineCounters> byLine = new LinkedHashMap<>();
        for (OrderLineCounters.Counters line : counters.of(order.requireId())) {
            byLine.put(
                    line.lineId(),
                    new LineCounters(line.reservedQuantity(), line.deliveredQuantity(), line.invoicedQuantity()));
        }
        return byLine;
    }

    /** @throws BusinessException {@code ORDER_INVALID}, {@code REFERENCE_INVALID} */
    @PreAuthorize("hasAuthority('sales.order:create')")
    @Transactional
    public SalesOrder create(OrderContent content) {
        requireScope(CREATE, content.orgUnitId());
        List<SalesLinePricing.Computed> lines = checked(content);
        SalesOrder saved = orders.saveAndFlush(new SalesOrder(header(content), null, lines));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /**
     * Lập đơn nháp cho phần chưa giao của một đơn ở sổ cũ (mẫu nhập {@code OPENING_SALES_ORDER}, thiết kế GĐ 2 mục 9). Đơn này
     * không kiểm hạn mức công nợ vì đã thỏa thuận trước khi chuyển đổi, nên bản nháp không sửa được ({@link #update}).
     *
     * @throws BusinessException {@code ORDER_INVALID}, {@code REFERENCE_INVALID}
     */
    @PreAuthorize("hasAuthority('sales.order:create')")
    @Transactional
    public SalesOrder createOpening(OrderContent content, String openingRef) {
        requireScope(CREATE, content.orgUnitId());
        if (orders.existsByOpeningRef(openingRef)) {
            throw new BusinessException(
                    SalesErrorCode.ORDER_INVALID,
                    "Đơn bán không hợp lệ.",
                    List.of(new FieldViolation("openingRef", "Đơn " + openingRef + " của sổ cũ đã được nạp.")));
        }
        List<SalesLinePricing.Computed> lines = checked(content);
        SalesOrder saved = orders.saveAndFlush(SalesOrder.opening(header(content), openingRef, lines));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /**
     * Lập đơn nháp từ báo giá đã duyệt; mỗi báo giá một đơn, ngày đơn không sau ngày hết hiệu lực của báo giá. Đơn giá và chiết
     * khấu giữ như báo giá, thuế suất tra lại ở ngày đơn.
     *
     * @throws BusinessException {@code NOT_FOUND}, {@code QUOTATION_USED}, {@code DOCUMENT_INVALID_STATE},
     *     {@code ORDER_INVALID}, {@code REFERENCE_INVALID}
     */
    @PreAuthorize("hasAuthority('sales.order:create')")
    @Transactional
    public SalesOrder createFromQuotation(FromQuotationInput input) {
        Quotation quotation = quotations
                .findForUpdate(input.quotationId())
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Không tìm thấy báo giá " + input.quotationId()));
        requireScope(CREATE, quotation.getOrgUnitId());
        if (quotation.getStatus() != DocumentStatus.APPROVED) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ báo giá đã duyệt mới lập được đơn bán.");
        }
        if (orders.existsByQuotationId(input.quotationId())) {
            throw new BusinessException(SalesErrorCode.QUOTATION_USED, "Báo giá này đã được chuyển thành đơn bán.");
        }
        LocalDate validUntil = quotation.getValidUntil();
        if (validUntil != null && input.docDate().isAfter(validUntil)) {
            throw new BusinessException(
                    SalesErrorCode.ORDER_INVALID,
                    "Đơn bán không hợp lệ.",
                    List.of(new FieldViolation("docDate", "Báo giá đã hết hiệu lực từ sau ngày " + validUntil + ".")));
        }
        if (input.docDate().isBefore(quotation.getDocDate())) {
            throw new BusinessException(
                    SalesErrorCode.ORDER_INVALID,
                    "Đơn bán không hợp lệ.",
                    List.of(new FieldViolation("docDate", "Ngày đơn bán không trước ngày báo giá.")));
        }
        List<SalesLinePricing.LineInput> lines = new ArrayList<>();
        for (QuotationLine line : quotation.sortedLines()) {
            lines.add(new SalesLinePricing.LineInput(
                    line.getItemId(),
                    line.getUomId(),
                    line.getQuantity(),
                    line.getUnitPrice(),
                    line.getDiscountPercent()));
        }
        String description = SalesLinePricing.blankToNull(input.description());
        OrderContent content = new OrderContent(
                quotation.getOrgUnitId(),
                input.docDate(),
                quotation.getCustomerId(),
                input.warehouseId(),
                input.deliveryDate(),
                description == null ? quotation.getDescription() : description,
                lines);
        List<SalesLinePricing.Computed> checkedLines = checked(content);
        SalesOrder saved = orders.saveAndFlush(new SalesOrder(header(content), quotation.requireId(), checkedLines));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /** @throws BusinessException {@code ORDER_INVALID}, {@code REFERENCE_INVALID}, {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE} */
    @PreAuthorize("hasAuthority('sales.order:create')")
    @Transactional
    public SalesOrder update(UUID id, long expectedVersion, OrderContent content) {
        SalesOrder order = orders.findForLineEdit(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, order.getOrgUnitId());
        ETags.requireVersion(order, expectedVersion + 1);
        requireDraft(order);
        requireScope(CREATE, content.orgUnitId());
        if (order.isOpening()) {
            // Đơn đầu kỳ được miễn kiểm hạn mức: cho sửa thì ai lập được đơn cũng bán vượt hạn mức qua nó.
            throw new BusinessException(
                    SalesErrorCode.ORDER_INVALID,
                    "Đơn bán đang dở đầu kỳ không sửa được: xóa bản nháp rồi nhập lại từ tệp.");
        }
        if (order.getQuotationId() != null && !order.getCustomerId().equals(content.customerId())) {
            throw new BusinessException(
                    SalesErrorCode.ORDER_INVALID,
                    "Đơn bán không hợp lệ.",
                    List.of(new FieldViolation("customerId", "Đơn lập từ báo giá giữ khách hàng của báo giá.")));
        }
        List<SalesLinePricing.Computed> lines = checked(content);
        order.changeHeader(header(content));
        order.replaceLines(lines);
        SalesOrder saved = orders.saveAndFlush(order);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('sales.order:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        SalesOrder order = writable(id, CREATE);
        ETags.requireVersion(order, expectedVersion);
        requireDraft(order);
        orders.delete(order);
        orders.flush();
        platform.notifyChange(TOPIC, id);
    }

    /**
     * Trình: dưới khóa khách hàng, kiểm lại tham chiếu, tính mức dùng hạn mức và chiết khấu, đặt lý do ngoại lệ (nếu có) rồi
     * trình; phản hồi kèm mặt hàng thiếu.
     *
     * @throws BusinessException {@code REFERENCE_INVALID}, {@code DOCUMENT_INVALID_STATE}, {@code APPROVAL_FLOW_MISSING}
     */
    @PreAuthorize("hasAuthority('sales.order:create')")
    @Transactional
    public Submitted submit(UUID id, @Nullable String comment) {
        SalesOrder order = loaded(writable(id, CREATE));
        locks.customer(order.getCustomerId());
        requireUsable(order.getOrgUnitId(), order.getCustomerId(), order.getWarehouseId());
        CreditCheck.Result result =
                order.isOpening() ? null : credit.evaluate(order.getCustomerId(), id, order.getTotalAmount());
        boolean exceeded = result != null && result.exceeded();
        BigDecimal maxDiscount = settings.maxDiscountPercent();
        boolean discount = order.sortedLines().stream()
                .anyMatch(line -> line.getDiscountPercent().compareTo(maxDiscount) > 0);
        ExceptionReason reason = exceeded || discount ? ExceptionReason.of(exceeded, discount) : null;
        order.recordSubmitCheck(
                reason, result == null ? null : result.limit(), result == null ? null : result.exposure());
        lifecycle.submit(order, comment);
        SalesOrder saved = orders.saveAndFlush(order);
        platform.notifyChange(TOPIC, id);
        return new Submitted(loaded(saved), shortages(saved));
    }

    /**
     * Duyệt một cấp. Cấp cuối: tính lại mức dùng hạn mức dưới khóa khách hàng; đơn không mang lý do hạn mức mà nay vượt thì từ
     * chối; rồi giữ hàng phần chưa giao của từng dòng (giữ phần có).
     *
     * @throws BusinessException {@code CREDIT_LIMIT_EXCEEDED}, {@code REFERENCE_INVALID}, lỗi của khung chứng từ
     */
    @PreAuthorize("hasAuthority('sales.order:approve')")
    @Transactional
    public SalesOrder approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        SalesOrder order = writable(id, APPROVE);
        ETags.requireVersion(order, expectedVersion);
        locks.customer(order.getCustomerId());
        loaded(order);
        requireUsable(order.getOrgUnitId(), order.getCustomerId(), order.getWarehouseId());
        lifecycle.approve(order, comment, exceptionReason);
        if (order.getStatus() == DocumentStatus.APPROVED) {
            if (!order.isOpening()) {
                requireWithinLimit(order);
            }
            reserve(order);
        }
        SalesOrder saved = orders.saveAndFlush(order);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('sales.order:approve')")
    @Transactional
    public SalesOrder returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        SalesOrder order = writable(id, APPROVE);
        ETags.requireVersion(order, expectedVersion);
        lifecycle.returnToDraft(order, comment);
        SalesOrder saved = orders.saveAndFlush(order);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Đóng đơn đã duyệt: phần chưa giao không giao nữa, nhả giữ hàng (D-15). Lý do 10–500 ký tự. Khóa đơn {@code FOR UPDATE}
     * nên phiếu xuất đang duyệt cùng lúc xếp hàng và thấy đơn đã đóng.
     *
     * @throws BusinessException {@code VALIDATION}, {@code CONFLICT}, {@code ORDER_NOT_OPEN}
     */
    @PreAuthorize("hasAuthority('sales.order:cancel')")
    @Transactional
    public SalesOrder close(UUID id, long expectedVersion, @Nullable String reason) {
        String stripped = reason == null ? "" : reason.strip();
        if (stripped.length() < 10 || stripped.length() > 500) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Lý do đóng đơn bán không hợp lệ.",
                    List.of(new FieldViolation("reason", "Lý do từ 10 đến 500 ký tự.")));
        }
        SalesOrder order = orders.findForUpdate(id).orElseThrow(() -> notFound(id));
        requireScope(CANCEL, order.getOrgUnitId());
        ETags.requireVersion(order, expectedVersion);
        if (order.getStatus() != DocumentStatus.APPROVED || order.isClosed()) {
            throw new BusinessException(SalesErrorCode.ORDER_NOT_OPEN, "Chỉ đóng được đơn bán đã duyệt và chưa đóng.");
        }
        inventory.releaseReservation(SalesOrder.DOCUMENT_TYPE, id);
        counters.clearReserved(id);
        order.close(clock.instant(), CurrentUser.require().userId(), stripped);
        SalesOrder saved = orders.saveAndFlush(order);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('sales.order:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(readable(id));
    }

    private void requireWithinLimit(SalesOrder order) {
        CreditCheck.Result result = credit.evaluate(order.getCustomerId(), order.requireId(), order.getTotalAmount());
        ExceptionReason reason = order.getExceptionReason();
        if (result.exceeded() && (reason == null || !reason.coversCredit())) {
            throw new BusinessException(
                    SalesErrorCode.CREDIT_LIMIT_EXCEEDED,
                    "Mức dùng hạn mức công nợ của khách hàng nay là "
                            + result.exposure().toPlainString()
                            + " đồng, vượt hạn mức " + result.limit().toPlainString()
                            + " đồng: trả đơn về nháp rồi trình lại để đi luồng duyệt vượt hạn mức.");
        }
    }

    private void reserve(SalesOrder order) {
        List<InventoryApi.ReserveLine> lines = new ArrayList<>();
        for (SalesOrderLine line : order.sortedLines()) {
            lines.add(new InventoryApi.ReserveLine(
                    line.requireId(), line.getItemId(), order.getWarehouseId(), line.getBaseQuantity()));
        }
        for (InventoryApi.Reserved reserved : inventory.reserve(SalesOrder.DOCUMENT_TYPE, order.requireId(), lines)) {
            counters.setReserved(reserved.sourceLineId(), reserved.quantity());
        }
    }

    private List<Shortage> shortages(SalesOrder order) {
        Map<UUID, BigDecimal> required = new LinkedHashMap<>();
        for (SalesOrderLine line : order.sortedLines()) {
            required.merge(line.getItemId(), line.getBaseQuantity(), BigDecimal::add);
        }
        List<Shortage> shortages = new ArrayList<>();
        for (Map.Entry<UUID, BigDecimal> entry : required.entrySet()) {
            BigDecimal available = Amounts.quantity(inventory.atp(entry.getKey(), order.getWarehouseId()));
            if (available.compareTo(entry.getValue()) < 0) {
                shortages.add(new Shortage(entry.getKey(), Amounts.quantity(entry.getValue()), available));
            }
        }
        return List.copyOf(shortages);
    }

    private List<SalesLinePricing.Computed> checked(OrderContent content) {
        List<FieldViolation> violations = new ArrayList<>();
        if (content.lines().isEmpty()) {
            violations.add(new FieldViolation("lines", "Đơn bán cần ít nhất một dòng."));
        }
        if (content.deliveryDate() != null && content.deliveryDate().isBefore(content.docDate())) {
            violations.add(new FieldViolation("deliveryDate", "Ngày giao dự kiến không trước ngày đơn."));
        }
        List<SalesLinePricing.Computed> lines =
                pricing.compute(content.customerId(), content.docDate(), content.lines(), violations);
        if (!violations.isEmpty()) {
            throw new BusinessException(SalesErrorCode.ORDER_INVALID, "Đơn bán không hợp lệ.", violations);
        }
        requireUsable(content.orgUnitId(), content.customerId(), content.warehouseId());
        return lines;
    }

    private void requireUsable(UUID orgUnitId, UUID customerId, UUID warehouseId) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!orgUnits.existsActive(orgUnitId)) {
            violations.add(new FieldViolation("orgUnitId", "Đơn vị đã ngừng dùng hoặc không có trong doanh nghiệp."));
        }
        if (!masterData.customerUsable(customerId)) {
            violations.add(
                    new FieldViolation("customerId", "Khách hàng chưa được duyệt, đã ngừng dùng hoặc không có."));
        }
        WarehouseInfo warehouse = masterData.warehouse(warehouseId).orElse(null);
        if (warehouse == null || !warehouse.active()) {
            violations.add(new FieldViolation("warehouseId", "Kho xuất đã ngừng dùng hoặc không có."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    SalesErrorCode.REFERENCE_INVALID, "Đơn bán có tham chiếu không dùng được.", violations);
        }
    }

    private static SalesOrder.Header header(OrderContent content) {
        return new SalesOrder.Header(
                content.orgUnitId(),
                content.docDate(),
                content.customerId(),
                content.warehouseId(),
                content.deliveryDate(),
                content.description());
    }

    private static void requireDraft(SalesOrder order) {
        if (order.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ sửa, xóa được đơn bán còn nháp.");
        }
    }

    /** Để xem: ngoài phạm vi của quyền xem thì như không có (ADR 0074). */
    private SalesOrder readable(UUID id) {
        return orders.findById(id)
                .filter(order -> scopes.of(READ).contains(order.getOrgUnitId()))
                .orElseThrow(() -> notFound(id));
    }

    /** Để ghi: ngoài phạm vi của {@code permission} thì 403. */
    private SalesOrder writable(UUID id, String permission) {
        SalesOrder order = orders.findById(id).orElseThrow(() -> notFound(id));
        requireScope(permission, order.getOrgUnitId());
        return order;
    }

    private void requireScope(String permission, UUID orgUnitId) {
        scopes.requireWriteScope(permission, orgUnitId, "đơn bán");
    }

    private static SalesOrder loaded(SalesOrder order) {
        order.sortedLines();
        return order;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy đơn bán " + id);
    }
}
