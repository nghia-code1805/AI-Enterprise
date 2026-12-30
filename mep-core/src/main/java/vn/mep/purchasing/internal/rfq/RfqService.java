package vn.mep.purchasing.internal.rfq;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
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
import vn.mep.purchasing.internal.PurchasingErrorCode;
import vn.mep.purchasing.internal.PurchasingLocks;
import vn.mep.purchasing.internal.order.PurchaseOrderRepository;
import vn.mep.purchasing.internal.order.PurchaseOrderService;
import vn.mep.purchasing.internal.requisition.Requisition;
import vn.mep.purchasing.internal.requisition.RequisitionRepository;

/**
 * Yêu cầu báo giá (thiết kế GĐ 2 mục 5.1, M-2, D-14): lập ({@code purchasing.rfq:create}), sửa, ghi giá, đóng, hủy ({@code :update}), xem
 * ({@code :read}).
 * <ul>
 *   <li>Dòng hỏi giá nhập tay hoặc chép từ một đề nghị mua đã duyệt; không đổi sau khi lập, để giá đã báo luôn đúng với thứ được hỏi.</li>
 *   <li>Đóng: nhà cung cấp được chọn phải báo giá đủ mọi dòng; sinh đơn mua nháp theo giá đó trong cùng transaction (người đóng cần thêm
 *       {@code purchasing.order:create}). Đơn vẫn sửa, trình, duyệt như mọi đơn mua.</li>
 *   <li>Đơn nháp đã sinh bị xóa thì đóng lại được (chọn lại nhà cung cấp); còn đơn thì {@code RFQ_NOT_OPEN}.</li>
 * </ul>
 */
@Service
public class RfqService {

    static final String TOPIC = "pur.rfq";

    private static final String READ = "purchasing.rfq:read";
    private static final String CREATE = "purchasing.rfq:create";
    private static final String UPDATE = "purchasing.rfq:update";

    private final RfqRepository rfqs;
    private final RequisitionRepository requisitions;
    private final PurchaseOrderRepository orders;
    private final PurchaseOrderService orderService;
    private final MasterDataApi masterData;
    private final OrgUnitDirectory orgUnits;
    private final PurchasingLocks locks;
    private final DataScopes scopes;
    private final PlatformApi platform;

    RfqService(
            RfqRepository rfqs,
            RequisitionRepository requisitions,
            PurchaseOrderRepository orders,
            PurchaseOrderService orderService,
            MasterDataApi masterData,
            OrgUnitDirectory orgUnits,
            PurchasingLocks locks,
            DataScopes scopes,
            PlatformApi platform) {
        this.rfqs = rfqs;
        this.requisitions = requisitions;
        this.orders = orders;
        this.orderService = orderService;
        this.masterData = masterData;
        this.orgUnits = orgUnits;
        this.locks = locks;
        this.scopes = scopes;
        this.platform = platform;
    }

    /** Một dòng hỏi giá. */
    public record LineInput(UUID itemId, UUID uomId, BigDecimal quantity) {

        public LineInput {
            Objects.requireNonNull(itemId, "itemId");
            Objects.requireNonNull(uomId, "uomId");
            Objects.requireNonNull(quantity, "quantity");
        }
    }

    /** Nội dung khi lập: có {@code requisitionId} thì dòng chép từ đề nghị mua và {@code lines} phải trống. */
    public record CreateInput(
            String code,
            UUID orgUnitId,
            String description,
            @Nullable LocalDate responseDue,
            @Nullable UUID requisitionId,
            List<LineInput> lines,
            List<UUID> supplierIds) {

        public CreateInput {
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(description, "description");
            lines = List.copyOf(lines);
            supplierIds = List.copyOf(supplierIds);
        }
    }

    /** Đơn giá trước thuế cho một dòng hỏi giá, theo đơn vị tính của dòng. */
    public record PriceInput(UUID rfqLineId, BigDecimal unitPrice) {

        public PriceInput {
            Objects.requireNonNull(rfqLineId, "rfqLineId");
            Objects.requireNonNull(unitPrice, "unitPrice");
        }
    }

    /** Chọn nhà cung cấp và thông tin của đơn mua sẽ sinh. */
    public record CloseInput(UUID supplierId, LocalDate docDate, UUID warehouseId) {

        public CloseInput {
            Objects.requireNonNull(supplierId, "supplierId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(warehouseId, "warehouseId");
        }
    }

    /** Yêu cầu báo giá và đơn mua đã sinh từ nó (nếu có). */
    public record RfqDetail(Rfq rfq, @Nullable UUID purchaseOrderId) {}

    @PreAuthorize("hasAuthority('purchasing.rfq:read')")
    @Transactional(readOnly = true)
    public Page<Rfq> page(
            @Nullable String q,
            @Nullable RfqStatus status,
            @Nullable UUID orgUnitId,
            @Nullable UUID requisitionId,
            Pageable pageable) {
        Specification<Rfq> inScope = scopes.of(READ).in("orgUnitId");
        return rfqs.findAll(
                inScope.and(TextSearch.equal("status", status))
                        .and(TextSearch.equal("orgUnitId", orgUnitId))
                        .and(TextSearch.equal("requisitionId", requisitionId))
                        .and(TextSearch.of(q).in("code", "description")),
                pageable);
    }

    @PreAuthorize("hasAuthority('purchasing.rfq:read')")
    @Transactional(readOnly = true)
    public RfqDetail get(UUID id) {
        return detail(rfqs.findById(id)
                .filter(rfq -> scopes.of(READ).contains(rfq.getOrgUnitId()))
                .orElseThrow(() -> notFound(id)));
    }

    /**
     * @throws BusinessException {@code RFQ_INVALID}, {@code RFQ_CODE_TAKEN}, {@code NOT_FOUND} (đề nghị mua), {@code REQUISITION_USED},
     *     {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('purchasing.rfq:create')")
    @Transactional
    public RfqDetail create(CreateInput input) {
        scopes.requireWriteScope(CREATE, input.orgUnitId(), "yêu cầu báo giá");
        List<FieldViolation> violations = new ArrayList<>();
        String code = input.code().strip();
        if (code.isEmpty() || code.length() > 30) {
            violations.add(new FieldViolation("code", "Mã từ 1 đến 30 ký tự."));
        }
        if (!orgUnits.existsActive(input.orgUnitId())) {
            violations.add(new FieldViolation("orgUnitId", "Đơn vị đã ngừng dùng hoặc không có trong doanh nghiệp."));
        }
        List<LineInput> source = input.lines();
        if (input.requisitionId() != null) {
            if (!source.isEmpty()) {
                violations.add(
                        new FieldViolation("lines", "Lập từ đề nghị mua thì dòng chép từ đề nghị, không gửi kèm."));
            }
            source = linesOf(Objects.requireNonNull(input.requisitionId(), "requisitionId"));
        } else if (source.isEmpty()) {
            violations.add(new FieldViolation("lines", "Yêu cầu báo giá cần ít nhất một dòng."));
        }
        List<RfqLine.Content> lines = new ArrayList<>();
        for (int i = 0; i < source.size(); i++) {
            LineInput line = source.get(i);
            if (ItemLines.check(
                            masterData, "lines[" + i + "].", line.itemId(), line.uomId(), line.quantity(), violations)
                    != null) {
                lines.add(new RfqLine.Content(line.itemId(), line.uomId(), line.quantity()));
            }
        }
        checkSuppliers(input.supplierIds(), Set.of(), violations);
        requireNone(violations);
        locks.lock(TOPIC);
        if (rfqs.existsByCodeIgnoreCase(code)) {
            throw new BusinessException(PurchasingErrorCode.RFQ_CODE_TAKEN, "Mã yêu cầu báo giá " + code + " đã có.");
        }
        Rfq saved = rfqs.saveAndFlush(new Rfq(
                code,
                input.orgUnitId(),
                input.description(),
                input.responseDue(),
                input.requisitionId(),
                lines,
                input.supplierIds()));
        platform.notifyChange(TOPIC, saved.requireId());
        return detail(saved);
    }

    /**
     * Sửa diễn giải, hạn trả lời và danh sách nhà cung cấp; nơi đã báo giá thì không bỏ khỏi danh sách được.
     *
     * @throws BusinessException {@code RFQ_INVALID}, {@code RFQ_NOT_OPEN}, {@code CONFLICT}
     */
    @PreAuthorize("hasAuthority('purchasing.rfq:update')")
    @Transactional
    public RfqDetail update(
            UUID id,
            long expectedVersion,
            String description,
            @Nullable LocalDate responseDue,
            List<UUID> supplierIds) {
        Rfq rfq = open(id, expectedVersion);
        List<FieldViolation> violations = new ArrayList<>();
        Set<UUID> existing = new HashSet<>();
        for (RfqSupplier supplier : rfq.sortedSuppliers()) {
            existing.add(supplier.getSupplierId());
            if (!supplierIds.contains(supplier.getSupplierId())
                    && !supplier.prices().isEmpty()) {
                violations.add(new FieldViolation("supplierIds", "Không bỏ được nhà cung cấp đã báo giá."));
            }
        }
        checkSuppliers(supplierIds, existing, violations);
        requireNone(violations);
        rfq.change(description, responseDue, supplierIds);
        return saved(rfq);
    }

    /**
     * Ghi (thay cả) báo giá của một nhà cung cấp; dòng không gửi là họ không báo.
     *
     * @throws BusinessException {@code RFQ_INVALID}, {@code RFQ_NOT_OPEN}, {@code CONFLICT}, {@code NOT_FOUND}
     */
    @PreAuthorize("hasAuthority('purchasing.rfq:update')")
    @Transactional
    public RfqDetail quote(
            UUID id, long expectedVersion, UUID supplierId, @Nullable String note, List<PriceInput> prices) {
        Rfq rfq = open(id, expectedVersion);
        RfqSupplier supplier = rfq.supplier(supplierId)
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Nhà cung cấp " + supplierId + " không có trong yêu cầu báo giá."));
        Set<UUID> lineIds = new HashSet<>();
        rfq.sortedLines().forEach(line -> lineIds.add(line.requireId()));
        List<FieldViolation> violations = new ArrayList<>();
        Map<UUID, BigDecimal> byLine = new HashMap<>();
        for (int i = 0; i < prices.size(); i++) {
            PriceInput price = prices.get(i);
            String path = "lines[" + i + "].";
            if (!lineIds.contains(price.rfqLineId())) {
                violations.add(new FieldViolation(path + "rfqLineId", "Không có dòng hỏi giá này."));
            } else if (byLine.put(price.rfqLineId(), price.unitPrice()) != null) {
                violations.add(new FieldViolation(path + "rfqLineId", "Dòng hỏi giá đã có ở dòng khác."));
            }
            if (price.unitPrice().signum() <= 0
                    || price.unitPrice().stripTrailingZeros().scale() > Amounts.UNIT_PRICE_SCALE) {
                violations.add(new FieldViolation(path + "unitPrice", "Đơn giá lớn hơn 0, tối đa bốn chữ số lẻ."));
            }
        }
        requireNone(violations);
        supplier.quote(ItemLines.blankToNull(note), byLine);
        return saved(rfq);
    }

    /**
     * Đóng: chọn nhà cung cấp và sinh đơn mua nháp theo giá đã báo.
     *
     * @throws BusinessException {@code RFQ_INVALID}, {@code RFQ_NOT_OPEN}, {@code REQUISITION_USED}, {@code CONFLICT}, các lỗi của đơn mua
     */
    @PreAuthorize("hasAuthority('purchasing.rfq:update')")
    @Transactional
    public RfqDetail close(UUID id, long expectedVersion, CloseInput input) {
        Rfq rfq = loadForChange(id, expectedVersion);
        if (rfq.getStatus() == RfqStatus.CANCELLED || orders.findIdByRfqId(id).isPresent()) {
            throw notOpen("Yêu cầu báo giá đã hủy hoặc đã sinh đơn mua.");
        }
        RfqSupplier supplier = rfq.supplier(input.supplierId()).orElse(null);
        Map<UUID, BigDecimal> prices = supplier == null ? Map.of() : supplier.prices();
        if (prices.size() < rfq.sortedLines().size()) {
            throw new BusinessException(
                    PurchasingErrorCode.RFQ_INVALID,
                    "Chưa chọn được nhà cung cấp này.",
                    List.of(new FieldViolation("supplierId", "Nhà cung cấp chưa báo giá đủ mọi dòng.")));
        }
        List<PurchaseOrderService.LineInput> lines = rfq.sortedLines().stream()
                .map(line -> new PurchaseOrderService.LineInput(
                        line.getItemId(),
                        line.getUomId(),
                        line.getQuantity(),
                        Objects.requireNonNull(prices.get(line.requireId()), "price"),
                        null,
                        null))
                .toList();
        rfq.close(input.supplierId());
        Rfq saved = rfqs.saveAndFlush(rfq);
        orderService.createFromRfq(
                new PurchaseOrderService.OrderContent(
                        rfq.getOrgUnitId(),
                        input.docDate(),
                        input.supplierId(),
                        input.warehouseId(),
                        rfq.getDescription(),
                        lines),
                id,
                rfq.getRequisitionId());
        platform.notifyChange(TOPIC, id);
        return detail(saved);
    }

    /** Hủy yêu cầu đang mở kèm lý do 10–500 ký tự. @throws BusinessException {@code VALIDATION}, {@code RFQ_NOT_OPEN}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('purchasing.rfq:update')")
    @Transactional
    public RfqDetail cancel(UUID id, long expectedVersion, @Nullable String reason) {
        String stripped = reason == null ? "" : reason.strip();
        if (stripped.length() < 10 || stripped.length() > 500) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Lý do hủy yêu cầu báo giá không hợp lệ.",
                    List.of(new FieldViolation("reason", "Lý do từ 10 đến 500 ký tự.")));
        }
        Rfq rfq = open(id, expectedVersion);
        rfq.cancel(stripped);
        return saved(rfq);
    }

    private List<LineInput> linesOf(UUID requisitionId) {
        Requisition requisition = requisitions
                .findById(requisitionId)
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Không tìm thấy đề nghị mua " + requisitionId));
        scopes.requireWriteScope(CREATE, requisition.getOrgUnitId(), "đề nghị mua");
        if (requisition.getStatus() != DocumentStatus.APPROVED) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ đề nghị mua đã duyệt mới hỏi giá được.");
        }
        if (orders.existsByRequisitionId(requisitionId)) {
            throw new BusinessException(
                    PurchasingErrorCode.REQUISITION_USED, "Đề nghị mua này đã được chuyển thành đơn mua.");
        }
        return requisition.sortedLines().stream()
                .map(line -> new LineInput(line.getItemId(), line.getUomId(), line.getQuantity()))
                .toList();
    }

    /** Ít nhất một nhà cung cấp, không trùng; nơi mới thêm phải dùng được. */
    private void checkSuppliers(List<UUID> supplierIds, Set<UUID> existing, List<FieldViolation> violations) {
        if (supplierIds.isEmpty()) {
            violations.add(new FieldViolation("supplierIds", "Cần ít nhất một nhà cung cấp."));
        }
        Set<UUID> seen = new HashSet<>();
        for (int i = 0; i < supplierIds.size(); i++) {
            UUID supplierId = supplierIds.get(i);
            if (!seen.add(supplierId)) {
                violations.add(new FieldViolation("supplierIds[" + i + "]", "Nhà cung cấp đã có trong danh sách."));
            } else if (!existing.contains(supplierId) && !masterData.supplierUsable(supplierId)) {
                violations.add(new FieldViolation(
                        "supplierIds[" + i + "]", "Nhà cung cấp chưa được duyệt, đã ngừng dùng hoặc không có."));
            }
        }
    }

    private Rfq loadForChange(UUID id, long expectedVersion) {
        Rfq rfq = rfqs.findForChange(id).orElseThrow(() -> notFound(id));
        scopes.requireWriteScope(UPDATE, rfq.getOrgUnitId(), "yêu cầu báo giá");
        // Khóa tăng phiên bản đã cộng một.
        ETags.requireVersion(rfq, expectedVersion + 1);
        return rfq;
    }

    private Rfq open(UUID id, long expectedVersion) {
        Rfq rfq = loadForChange(id, expectedVersion);
        if (rfq.getStatus() != RfqStatus.OPEN) {
            throw notOpen("Yêu cầu báo giá đã đóng hoặc đã hủy.");
        }
        return rfq;
    }

    private RfqDetail saved(Rfq rfq) {
        Rfq saved = rfqs.saveAndFlush(rfq);
        platform.notifyChange(TOPIC, saved.requireId());
        return detail(saved);
    }

    /** Nạp đủ dòng, nhà cung cấp và giá trong transaction. */
    private RfqDetail detail(Rfq rfq) {
        rfq.sortedLines();
        rfq.sortedSuppliers().forEach(RfqSupplier::prices);
        return new RfqDetail(rfq, orders.findIdByRfqId(rfq.requireId()).orElse(null));
    }

    private static void requireNone(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw new BusinessException(PurchasingErrorCode.RFQ_INVALID, "Yêu cầu báo giá không hợp lệ.", violations);
        }
    }

    private static BusinessException notOpen(String detail) {
        return new BusinessException(PurchasingErrorCode.RFQ_NOT_OPEN, detail);
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy yêu cầu báo giá " + id);
    }
}
