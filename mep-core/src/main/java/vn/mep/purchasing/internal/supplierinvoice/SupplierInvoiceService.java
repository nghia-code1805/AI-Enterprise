package vn.mep.purchasing.internal.supplierinvoice;

import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.VatCategory;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DataScope;
import vn.mep.platform.kernel.DataScopes;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.OrgUnitDirectory;
import vn.mep.platform.kernel.ReversalRequest;
import vn.mep.platform.kernel.StepUp;
import vn.mep.platform.kernel.TextSearch;
import vn.mep.purchasing.SupplierInvoiceReversalCheck;
import vn.mep.purchasing.events.FixedAssetPurchased;
import vn.mep.purchasing.events.PurchaseRevalued;
import vn.mep.purchasing.events.ServiceInvoiceRecorded;
import vn.mep.purchasing.events.SupplierInvoiceRecorded;
import vn.mep.purchasing.events.SupplierInvoiceReversed;
import vn.mep.purchasing.internal.ItemLines;
import vn.mep.purchasing.internal.PriceAdjustments;
import vn.mep.purchasing.internal.PurchaseFilters;
import vn.mep.purchasing.internal.PurchaseReversals;
import vn.mep.purchasing.internal.PurchasingErrorCode;
import vn.mep.purchasing.internal.PurchasingLocks;
import vn.mep.purchasing.internal.ValueChange;
import vn.mep.purchasing.internal.order.PurchaseOrder;
import vn.mep.purchasing.internal.order.PurchaseOrderLine;
import vn.mep.purchasing.internal.order.PurchaseOrderRepository;
import vn.mep.purchasing.internal.order.ReceiptLocks;
import vn.mep.purchasing.internal.receipt.GoodsReceiptLine;
import vn.mep.purchasing.internal.receipt.GoodsReceiptLineRepository;
import vn.mep.purchasing.internal.receipt.ReceiptLineState;
import vn.mep.purchasing.internal.setting.PurchasingSettingService;

/**
 * Hóa đơn mua vào (thiết kế GĐ 2 mục 5.3, M-7 đối chiếu 3 chiều, ADR 0048): lập, sửa, xóa nháp, trình
 * ({@code purchasing.supplier-invoice:create}), duyệt và trả về ({@code :approve}), xem ({@code :read}).
 * <ul>
 *   <li>Mỗi dòng trỏ một dòng nhận hàng chưa đảo của đơn mua cùng nhà cung cấp, cùng đơn vị với hóa đơn; số lượng (đơn vị cơ
 *       sở) không vượt phần chưa lập hóa đơn; một dòng nhận hàng chỉ một lần trên một hóa đơn.</li>
 *   <li>Giá tạm của dòng: phần cuối của dòng nhận hàng nhận phần còn lại, phần giữa chừng chia theo tỷ lệ
 *       ({@link GoodsReceiptLine#provisionalFor}); thuế suất theo loại thuế của dòng đơn mua ở ngày hóa đơn.</li>
 *   <li>Trình: tính lại giá tạm, quyết định lệch giá (đơn giá hóa đơn lệch đơn giá tạm quá dung sai của cài đặt mua hàng) và
 *       số cấp duyệt thêm (0 hoặc 1).</li>
 *   <li>Mỗi lần duyệt: khóa đơn mua rồi dòng nhận hàng ({@code FOR UPDATE}, theo id), kiểm lại số còn lại
 *       ({@code INVOICE_QUANTITY_EXCEEDED}) và giá tạm ({@code INVOICE_STALE}). Duyệt đủ cấp: ghi phần đã lập hóa đơn vào dòng
 *       nhận hàng, gọi {@code InventoryApi.adjustCost} cho dòng có chênh lệch, ghi phần chia vào dòng và phát PUR-INV cùng
 *       transaction. Bút toán và {@code POSTED} do bộ hạch toán.</li>
 *   <li>Sai thì lập phiếu đảo ({@link #reverse}, ADR 0068): bút toán đảo là ảnh của bút toán gốc, chênh lệch giá chia lại theo số còn tồn
 *       lúc đảo; đảo xong nhập lại được đúng số hóa đơn đó.</li>
 * </ul>
 * Hóa đơn dịch vụ ({@code SERVICE}) và tài sản cố định ({@code ASSET}) đi cùng vòng đời nhưng không đụng kho: dòng kiểm ở
 * {@link DirectInvoiceLines}, mỗi lần duyệt kiểm lại tham chiếu và thuế suất, duyệt đủ cấp phát PUR-SVC hoặc FA-ACQ.
 */
@Service
public class SupplierInvoiceService {

    static final String TOPIC = "pur.supplier_invoice";

    private static final int MAX_AWAITING = 200;
    private static final String READ = "purchasing.supplier-invoice:read";
    private static final String CREATE = "purchasing.supplier-invoice:create";
    private static final String APPROVE = "purchasing.supplier-invoice:approve";

    private final SupplierInvoiceRepository invoices;
    private final GoodsReceiptLineRepository receiptLines;
    private final PurchaseOrderRepository orders;
    private final ReceiptLocks receiptLocks;
    private final PurchasingSettingService settings;
    private final DocumentLifecycle lifecycle;
    private final MasterDataApi masterData;
    private final PriceAdjustments costs;
    private final List<SupplierInvoiceReversalCheck> reversalChecks;
    private final PurchasingLocks locks;
    private final StepUp stepUp;
    private final Clock clock;
    private final DirectInvoiceLines directLines;
    private final OrgUnitDirectory orgUnits;
    private final DataScopes scopes;
    private final PlatformApi platform;
    private final JdbcClient jdbc;
    private final EntityManager entityManager;

    SupplierInvoiceService(
            SupplierInvoiceRepository invoices,
            GoodsReceiptLineRepository receiptLines,
            PurchaseOrderRepository orders,
            ReceiptLocks receiptLocks,
            PurchasingSettingService settings,
            DocumentLifecycle lifecycle,
            MasterDataApi masterData,
            PriceAdjustments costs,
            List<SupplierInvoiceReversalCheck> reversalChecks,
            PurchasingLocks locks,
            StepUp stepUp,
            Clock clock,
            DirectInvoiceLines directLines,
            OrgUnitDirectory orgUnits,
            DataScopes scopes,
            PlatformApi platform,
            JdbcClient jdbc,
            EntityManager entityManager) {
        this.invoices = invoices;
        this.receiptLines = receiptLines;
        this.orders = orders;
        this.receiptLocks = receiptLocks;
        this.settings = settings;
        this.lifecycle = lifecycle;
        this.masterData = masterData;
        this.costs = costs;
        this.reversalChecks = List.copyOf(reversalChecks);
        this.locks = locks;
        this.stepUp = stepUp;
        this.clock = clock;
        this.directLines = directLines;
        this.orgUnits = orgUnits;
        this.scopes = scopes;
        this.platform = platform;
        this.jdbc = jdbc;
        this.entityManager = entityManager;
    }

    /** Điều kiện của danh sách; trống là không lọc. {@code purchaseOrderId}: hóa đơn có hàng hoặc chi phí của đơn mua đó. */
    public record Filter(
            @Nullable String q,
            @Nullable DocumentStatus status,
            @Nullable SupplierInvoiceKind kind,
            @Nullable UUID supplierId,
            @Nullable UUID orgUnitId,
            @Nullable UUID purchaseOrderId) {}

    /** Một dòng hóa đơn: dòng nhận hàng, số lượng theo đơn vị cơ sở và đơn giá trước thuế theo đơn vị cơ sở. */
    public record LineInput(UUID receiptLineId, BigDecimal quantity, BigDecimal unitPrice) {

        public LineInput {
            Objects.requireNonNull(receiptLineId, "receiptLineId");
            Objects.requireNonNull(quantity, "quantity");
            Objects.requireNonNull(unitPrice, "unitPrice");
        }
    }

    /**
     * Một dòng dịch vụ. {@code EXPENSE}: tài khoản chi phí (627, 641, 642, 811) và đơn vị chịu chi phí. {@code LANDED_COST}: cách chia và các lần
     * nhận gánh chi phí (ADR 0068).
     *
     * @param amount tiền trước thuế (VND)
     */
    public record ServiceInput(
            String description,
            ServiceLinePurpose purpose,
            @Nullable String expenseAccount,
            @Nullable UUID expenseOrgUnitId,
            LandedCostBasis basis,
            List<AllocationInput> allocations,
            BigDecimal amount,
            VatCategory vatCategory) {

        public ServiceInput {
            Objects.requireNonNull(description, "description");
            Objects.requireNonNull(purpose, "purpose");
            Objects.requireNonNull(basis, "basis");
            allocations = List.copyOf(allocations);
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(vatCategory, "vatCategory");
        }
    }

    /** Phần của một lần nhận; {@code amount} trống ở mọi phần thì hệ thống chia. */
    public record AllocationInput(
            UUID receiptLineId, @Nullable BigDecimal amount) {

        public AllocationInput {
            Objects.requireNonNull(receiptLineId, "receiptLineId");
        }
    }

    /** Một tài sản cố định mua về: thông tin của thẻ sẽ tạo và nguyên giá trước thuế. */
    public record AssetInput(
            String assetName,
            UUID assetOrgUnitId,
            String assetAccount,
            String accumulatedAccount,
            String expenseAccount,
            int usefulLifeMonths,
            LocalDate inServiceDate,
            BigDecimal amount,
            VatCategory vatCategory) {

        public AssetInput {
            Objects.requireNonNull(assetName, "assetName");
            Objects.requireNonNull(assetOrgUnitId, "assetOrgUnitId");
            Objects.requireNonNull(assetAccount, "assetAccount");
            Objects.requireNonNull(accumulatedAccount, "accumulatedAccount");
            Objects.requireNonNull(expenseAccount, "expenseAccount");
            Objects.requireNonNull(inServiceDate, "inServiceDate");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(vatCategory, "vatCategory");
        }
    }

    /** Nội dung hóa đơn khi lập hoặc sửa; chỉ danh sách dòng của đúng {@code kind} được có phần tử. */
    public record InvoiceContent(
            SupplierInvoiceKind kind,
            UUID orgUnitId,
            LocalDate docDate,
            UUID supplierId,
            @Nullable String invoiceSeries,
            String invoiceNo,
            LocalDate invoiceDate,
            String description,
            List<LineInput> lines,
            List<ServiceInput> serviceLines,
            List<AssetInput> assetLines) {

        public InvoiceContent {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(supplierId, "supplierId");
            Objects.requireNonNull(invoiceNo, "invoiceNo");
            Objects.requireNonNull(invoiceDate, "invoiceDate");
            Objects.requireNonNull(description, "description");
            lines = List.copyOf(lines);
            serviceLines = List.copyOf(serviceLines);
            assetLines = List.copyOf(assetLines);
        }

        /** Hóa đơn hàng hóa. */
        public InvoiceContent(
                UUID orgUnitId,
                LocalDate docDate,
                UUID supplierId,
                @Nullable String invoiceSeries,
                String invoiceNo,
                LocalDate invoiceDate,
                String description,
                List<LineInput> lines) {
            this(
                    SupplierInvoiceKind.GOODS,
                    orgUnitId,
                    docDate,
                    supplierId,
                    invoiceSeries,
                    invoiceNo,
                    invoiceDate,
                    description,
                    lines,
                    List.of(),
                    List.of());
        }
    }

    @PreAuthorize("hasAuthority('purchasing.supplier-invoice:read')")
    @Transactional(readOnly = true)
    public Page<SupplierInvoice> page(LocalDate from, LocalDate to, Filter filter, Pageable pageable) {
        Specification<SupplierInvoice> inRange = PurchaseFilters.dated(from, to);
        UUID purchaseOrderId = filter.purchaseOrderId();
        Page<SupplierInvoice> page = invoices.findAll(
                inRange.and(scopes.of(READ).in("orgUnitId"))
                        .and(TextSearch.equal("status", filter.status()))
                        .and(TextSearch.equal("kind", filter.kind()))
                        .and(TextSearch.equal("supplierId", filter.supplierId()))
                        .and(TextSearch.equal("orgUnitId", filter.orgUnitId()))
                        .and(purchaseOrderId == null ? Specification.unrestricted() : ofOrder(purchaseOrderId))
                        .and(TextSearch.of(filter.q()).in("docNo", "invoiceNo", "description")),
                pageable);
        Map<UUID, UUID> reversed = new HashMap<>();
        invoices.findByReversalOfIdIn(page.map(SupplierInvoice::requireId).getContent())
                .forEach(reversal ->
                        reversed.put(Objects.requireNonNull(reversal.getReversalOfId()), reversal.requireId()));
        page.forEach(invoice -> invoice.showReversedBy(reversed.get(invoice.requireId())));
        return page;
    }

    @PreAuthorize("hasAuthority('purchasing.supplier-invoice:read')")
    @Transactional(readOnly = true)
    public SupplierInvoice get(UUID id) {
        return loaded(readable(id));
    }

    /** Hóa đơn có dòng hàng hóa của đơn mua, hoặc chia chi phí mua hàng vào lần nhận của đơn mua. */
    private static Specification<SupplierInvoice> ofOrder(UUID purchaseOrderId) {
        return (root, query, cb) -> cb.or(
                holds(SupplierInvoiceLine.class, purchaseOrderId, root, Objects.requireNonNull(query), cb),
                holds(LandedCostAllocation.class, purchaseOrderId, root, query, cb));
    }

    private static <L> Predicate holds(
            Class<L> line,
            UUID purchaseOrderId,
            Root<SupplierInvoice> root,
            CriteriaQuery<?> query,
            CriteriaBuilder cb) {
        Subquery<UUID> receipts = query.subquery(UUID.class);
        Root<GoodsReceiptLine> receipt = receipts.from(GoodsReceiptLine.class);
        receipts.select(receipt.get("id")).where(cb.equal(receipt.get("purchaseOrderId"), purchaseOrderId));
        Subquery<Integer> lines = query.subquery(Integer.class);
        Root<L> from = lines.from(line);
        lines.select(cb.literal(1))
                .where(
                        cb.equal(from.get("invoice"), root),
                        from.<UUID>get("receiptLineId").in(receipts));
        return cb.exists(lines);
    }

    /**
     * Dòng nhận hàng để chọn. Theo nhà cung cấp: ở bước {@code state}, trống thì các dòng còn chưa lập hóa đơn hết. Theo đơn mua: mọi lần nhận, để
     * chia chi phí mua hàng. Nêu đúng một trong hai.
     */
    @PreAuthorize("hasAuthority('purchasing.supplier-invoice:read')")
    @Transactional(readOnly = true)
    public Page<GoodsReceiptLine> receiptLines(
            @Nullable UUID supplierId,
            @Nullable UUID purchaseOrderId,
            @Nullable ReceiptLineState state,
            Pageable pageable) {
        DataScope scope = scopes.of(READ);
        if (purchaseOrderId != null && supplierId == null && state == null) {
            return receiptLines.findByOrder(purchaseOrderId, scope.isAll(), unitsOf(scope), pageable);
        }
        if (supplierId == null || purchaseOrderId != null) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Tham số không hợp lệ.",
                    List.of(new FieldViolation(
                            "supplierId", "Nêu nhà cung cấp (kèm bước, nếu cần) hoặc chỉ nêu đơn mua.")));
        }
        return state == null
                ? receiptLines.findOpenBySupplier(supplierId, scope.isAll(), unitsOf(scope), pageable)
                : receiptLines.findBySupplierInState(supplierId, state.name(), scope.isAll(), unitsOf(scope), pageable);
    }

    /** Đơn vị trong phạm vi, không bao giờ rỗng để vế {@code in} của truy vấn luôn hợp lệ. */
    private static Set<UUID> unitsOf(DataScope scope) {
        Set<UUID> units = new HashSet<>(Set.of(new UUID(0, 0)));
        if (!scope.isAll()) {
            units.addAll(Objects.requireNonNull(scope.units()));
        }
        return units;
    }

    /** Hàng đã nhận chờ hóa đơn, gom theo nhà cung cấp và đơn vị, chờ lâu nhất trước; lấy tối đa {@value #MAX_AWAITING} dòng. */
    public record AwaitingInvoices(List<GoodsReceiptLineRepository.AwaitingInvoice> items, boolean more) {}

    @PreAuthorize("hasAuthority('purchasing.supplier-invoice:read')")
    @Transactional(readOnly = true)
    public AwaitingInvoices awaitingInvoices() {
        DataScope scope = scopes.of(READ);
        List<GoodsReceiptLineRepository.AwaitingInvoice> found =
                receiptLines.awaitingInvoices(scope.isAll(), unitsOf(scope), Limit.of(MAX_AWAITING + 1));
        boolean more = found.size() > MAX_AWAITING;
        return new AwaitingInvoices(more ? found.subList(0, MAX_AWAITING) : found, more);
    }

    /** Loại thuế GTGT theo dòng đơn mua của các dòng nhận hàng, để màn hình lập hóa đơn hiện sẵn. */
    @PreAuthorize("hasAuthority('purchasing.supplier-invoice:read')")
    @Transactional(readOnly = true)
    public Map<UUID, VatCategory> vatCategories(Collection<GoodsReceiptLine> lines) {
        Map<UUID, VatCategory> categories = new HashMap<>();
        orders.lineTaxes(lines.stream()
                        .map(GoodsReceiptLine::getPurchaseOrderLineId)
                        .collect(Collectors.toSet()))
                .forEach(tax -> categories.put(tax.getLineId(), tax.getVatCategory()));
        return categories;
    }

    /** @throws BusinessException {@code INVOICE_INVALID}, {@code INVOICE_QUANTITY_EXCEEDED} */
    @PreAuthorize("hasAuthority('purchasing.supplier-invoice:create')")
    @Transactional
    public SupplierInvoice create(InvoiceContent content) {
        requireScope(CREATE, content.orgUnitId());
        SupplierInvoice.Header header = header(content, null);
        SupplierInvoice.Details details = details(content, Map.of());
        SupplierInvoice saved = invoices.saveAndFlush(new SupplierInvoice(content.kind(), header, details));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /** @throws BusinessException {@code INVOICE_INVALID}, {@code INVOICE_QUANTITY_EXCEEDED}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('purchasing.supplier-invoice:create')")
    @Transactional
    public SupplierInvoice update(UUID id, long expectedVersion, InvoiceContent content) {
        SupplierInvoice invoice = invoices.findForLineEdit(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, invoice.getOrgUnitId());
        ETags.requireVersion(invoice, expectedVersion + 1);
        requireDraft(invoice);
        if (invoice.getReversalOfId() != null) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE,
                    "Phiếu đảo không sửa được; xóa phiếu đảo còn nháp rồi lập lại.");
        }
        if (content.kind() != invoice.getKind()) {
            throw new BusinessException(
                    PurchasingErrorCode.INVOICE_INVALID,
                    "Hóa đơn mua không hợp lệ.",
                    List.of(new FieldViolation("kind", "Không đổi được loại hóa đơn; xóa bản nháp rồi lập lại.")));
        }
        requireScope(CREATE, content.orgUnitId());
        SupplierInvoice.Header header = header(content, id);
        SupplierInvoice.Details details = details(content, Map.of());
        invoice.changeHeader(header);
        invoice.replaceDetails(details);
        SupplierInvoice saved = invoices.saveAndFlush(invoice);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('purchasing.supplier-invoice:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        SupplierInvoice invoice = writable(id, CREATE);
        ETags.requireVersion(invoice, expectedVersion);
        requireDraft(invoice);
        invoices.delete(invoice);
        invoices.flush();
        platform.notifyChange(TOPIC, id);
    }

    /**
     * Trình: tính lại giá tạm theo số đã lập hóa đơn hiện tại, quyết định lệch giá và số cấp duyệt thêm.
     *
     * @throws BusinessException {@code INVOICE_INVALID}, {@code INVOICE_QUANTITY_EXCEEDED}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('purchasing.supplier-invoice:create')")
    @Transactional
    public SupplierInvoice submit(UUID id, @Nullable String comment) {
        SupplierInvoice invoice = invoices.findForLineEdit(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, invoice.getOrgUnitId());
        loaded(invoice);
        requireDraft(invoice);
        UUID original = invoice.getReversalOfId();
        if (original != null) {
            requireReversible(find(original));
        } else {
            InvoiceContent content = contentOf(invoice);
            header(content, id);
            SupplierInvoice.Details details = details(content, Map.of());
            invoice.replaceDetails(details);
            invoice.decidePriceVariance(hasPriceVariance(details.goods(), settings.priceTolerancePercent()));
        }
        lifecycle.submit(invoice, comment);
        SupplierInvoice saved = invoices.saveAndFlush(invoice);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Duyệt một cấp. Duyệt đủ cấp (kể cả cấp thêm khi lệch giá) thì hóa đơn hàng hóa điều chỉnh giá trị tồn và phát PUR-INV, hóa đơn
     * dịch vụ phát PUR-SVC, hóa đơn tài sản phát FA-ACQ.
     *
     * @throws BusinessException {@code CONFLICT}, {@code INVOICE_INVALID}, {@code INVOICE_QUANTITY_EXCEEDED},
     *     {@code INVOICE_STALE}, các lỗi của khung chứng từ
     */
    @PreAuthorize("hasAuthority('purchasing.supplier-invoice:approve')")
    @Transactional
    public SupplierInvoice approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        SupplierInvoice invoice = writable(id, APPROVE);
        ETags.requireVersion(invoice, expectedVersion);
        loaded(invoice);
        UUID original = invoice.getReversalOfId();
        if (original != null) {
            return approveReversal(invoice, original, comment, exceptionReason);
        }
        Map<UUID, GoodsReceiptLine> locked = lockReceipts(invoice);
        SupplierInvoice.Details details = details(contentOf(invoice), locked);
        List<SupplierInvoiceLine.Content> recomputed = details.goods();
        List<SupplierInvoiceLine> current = invoice.sortedLines();
        for (int i = 0; i < current.size(); i++) {
            if (current.get(i)
                            .getProvisionalAmount()
                            .compareTo(recomputed.get(i).provisionalAmount())
                    != 0) {
                throw new BusinessException(
                        PurchasingErrorCode.INVOICE_STALE,
                        "Giá tạm của dòng " + current.get(i).getLineNo()
                                + " đã đổi vì hóa đơn khác hoặc phiếu trả hàng của cùng lần nhận vừa được ghi. Trả hóa đơn về nháp rồi"
                                + " trình lại.");
            }
        }
        if (details.vatAmount().compareTo(invoice.getVatAmount()) != 0) {
            throw new BusinessException(
                    PurchasingErrorCode.INVOICE_STALE,
                    "Thuế suất đã đổi sau khi trình. Trả hóa đơn về nháp rồi trình lại.");
        }
        DocumentStatus status = lifecycle.approve(invoice, comment, exceptionReason);
        SupplierInvoice saved = invoices.saveAndFlush(invoice);
        if (status == DocumentStatus.APPROVED) {
            switch (saved.getKind()) {
                case GOODS -> {
                    SupplierInvoiceRecorded event = record(saved, locked);
                    entityManager.refresh(saved);
                    platform.publish(SupplierInvoiceRecorded.EVENT_TYPE, TOPIC, id, event);
                }
                case SERVICE -> {
                    ServiceInvoiceRecorded event = serviceEvent(saved, recordLandedCosts(saved, locked));
                    entityManager.refresh(saved);
                    platform.publish(ServiceInvoiceRecorded.EVENT_TYPE, TOPIC, id, event);
                }
                case ASSET -> platform.publish(FixedAssetPurchased.EVENT_TYPE, TOPIC, id, assetEvent(saved));
            }
        }
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Lập phiếu đảo nháp của hóa đơn đã ghi sổ (ADR 0068): cùng nội dung, ngày {@code docDate} (trống là hôm nay).
     *
     * @throws BusinessException {@code NOT_FOUND}, {@code VALIDATION}, {@code NOT_REVERSIBLE}, {@code ALREADY_REVERSED}
     */
    @PreAuthorize("hasAuthority('purchasing.supplier-invoice:create')")
    @Transactional
    public SupplierInvoice reverse(UUID id, @Nullable LocalDate docDate, @Nullable String reason) {
        SupplierInvoice original = invoices.findForUpdate(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, original.getOrgUnitId());
        ReversalRequest request = ReversalRequest.of(original, docDate, reason, clock);
        requireReversible(original);
        invoices.findByReversalOfId(id).ifPresent(existing -> {
            throw PurchaseReversals.alreadyReversed(original, existing.requireId());
        });
        SupplierInvoice saved = invoices.saveAndFlush(SupplierInvoice.reversalOf(
                original, request.docDate(), "Đảo hóa đơn mua " + original.getDocNo() + ": " + request.reason()));
        platform.notifyChange(TOPIC, id);
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /**
     * Duyệt một cấp của phiếu đảo, đòi đăng nhập hai lớp ở mọi cấp. Hóa đơn gốc bị khóa trước khi hỏi lại điều kiện, nên việc gắn dịch vụ vào
     * phiếu bảo trì không chen vào giữa được.
     */
    private SupplierInvoice approveReversal(
            SupplierInvoice reversal, UUID originalId, @Nullable String comment, @Nullable String exceptionReason) {
        stepUp.require();
        SupplierInvoice original = loaded(invoices.findForUpdate(originalId).orElseThrow(() -> notFound(originalId)));
        requireReversible(original);
        Map<UUID, GoodsReceiptLine> locked = lockReceipts(reversal);
        DocumentStatus status = lifecycle.approve(reversal, comment, exceptionReason);
        SupplierInvoice saved = invoices.saveAndFlush(reversal);
        UUID id = saved.requireId();
        if (status == DocumentStatus.APPROVED) {
            SupplierInvoiceReversed event = new SupplierInvoiceReversed(
                    SupplierInvoiceRecorded.DOCUMENT_TYPE,
                    id,
                    saved.getDocNo(),
                    saved.getDocDate(),
                    saved.getOrgUnitId(),
                    originalId);
            platform.publish(reversalEventType(saved.getKind()), TOPIC, id, event);
            ValueChange redistributed = recorded(original).plus(adjust(saved, locked));
            for (SupplierInvoiceLine line : saved.sortedLines()) {
                Objects.requireNonNull(locked.get(line.getReceiptLineId()), "receipt")
                        .uninvoice(line.getQuantity(), line.getProvisionalAmount());
            }
            for (LandedCostAllocation part : saved.landedCosts()) {
                receiptOf(part.getReceiptLineId(), locked)
                        .addLandedCost(part.getAmount().negate());
            }
            receiptLines.flush();
            entityManager.refresh(saved);
            if (!redistributed.isZero()) {
                platform.publish(PurchaseRevalued.EVENT_TYPE, TOPIC, id, redistributed.revaluationOf(event));
            }
            platform.notifyChange(TOPIC, originalId);
        }
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    private static String reversalEventType(SupplierInvoiceKind kind) {
        return switch (kind) {
            case GOODS -> SupplierInvoiceReversed.EVENT_TYPE_GOODS;
            case SERVICE -> SupplierInvoiceReversed.EVENT_TYPE_SERVICE;
            case ASSET -> SupplierInvoiceReversed.EVENT_TYPE_ASSET;
        };
    }

    /** Hỏi mọi module giữ dữ liệu sinh ra từ hóa đơn; nêu mọi lý do một lần. */
    private void requireReversible(SupplierInvoice original) {
        List<String> problems = PurchaseReversals.problemsOf(original);
        if (problems.isEmpty()) {
            SupplierInvoiceReversalCheck.Invoice invoice = new SupplierInvoiceReversalCheck.Invoice(
                    original.requireId(), Objects.requireNonNull(original.getDocNo(), "docNo"));
            for (SupplierInvoiceReversalCheck check : reversalChecks) {
                problems.addAll(check.problemsOf(invoice));
            }
        }
        PurchaseReversals.requireNone(problems);
    }

    @PreAuthorize("hasAuthority('purchasing.supplier-invoice:approve')")
    @Transactional
    public SupplierInvoice returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        SupplierInvoice invoice = writable(id, APPROVE);
        ETags.requireVersion(invoice, expectedVersion);
        lifecycle.returnToDraft(invoice, comment);
        SupplierInvoice saved = invoices.saveAndFlush(invoice);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('purchasing.supplier-invoice:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(readable(id));
    }

    /**
     * Ghi phần đã lập hóa đơn, điều chỉnh giá trị tồn và dựng sự kiện PUR-INV. Gọi sau khi duyệt đủ cấp, dưới khóa của đơn mua
     * và dòng nhận hàng.
     */
    private SupplierInvoiceRecorded record(SupplierInvoice invoice, Map<UUID, GoodsReceiptLine> locked) {
        for (SupplierInvoiceLine line : invoice.sortedLines()) {
            GoodsReceiptLine receipt = Objects.requireNonNull(locked.get(line.getReceiptLineId()), "receipt");
            receipt.invoice(line.getQuantity(), line.getProvisionalAmount());
        }
        receiptLines.flush();
        ValueChange change = adjust(invoice, locked);
        return new SupplierInvoiceRecorded(
                SupplierInvoiceRecorded.DOCUMENT_TYPE,
                invoice.requireId(),
                invoice.getDocNo(),
                invoice.getDocDate(),
                invoice.getOrgUnitId(),
                invoice.getSupplierId(),
                invoice.getInvoiceSeries(),
                invoice.getInvoiceNo(),
                invoice.getInvoiceDate(),
                invoice.getDueDate(),
                invoice.getProvisionalAmount(),
                invoice.getVatAmount(),
                invoice.getTotalAmount(),
                change.stockIncrease(),
                change.stockDecrease(),
                change.cogsIncrease(),
                change.cogsDecrease());
    }

    /** Chi phí mua hàng: ghi vào các lần nhận rồi chia vào tồn và 632 theo số còn tồn. */
    private ValueChange recordLandedCosts(SupplierInvoice invoice, Map<UUID, GoodsReceiptLine> locked) {
        for (LandedCostAllocation part : invoice.landedCosts()) {
            receiptOf(part.getReceiptLineId(), locked).addLandedCost(part.getAmount());
        }
        receiptLines.flush();
        return adjust(invoice, locked);
    }

    private static GoodsReceiptLine receiptOf(UUID receiptLineId, Map<UUID, GoodsReceiptLine> locked) {
        return Objects.requireNonNull(locked.get(receiptLineId), "receipt");
    }

    private static ServiceInvoiceRecorded serviceEvent(SupplierInvoice invoice, ValueChange landed) {
        return new ServiceInvoiceRecorded(
                SupplierInvoiceRecorded.DOCUMENT_TYPE,
                invoice.requireId(),
                invoice.getDocNo(),
                invoice.getDocDate(),
                invoice.getOrgUnitId(),
                invoice.getSupplierId(),
                invoice.getInvoiceSeries(),
                invoice.getInvoiceNo(),
                invoice.getInvoiceDate(),
                invoice.getDueDate(),
                invoice.sortedServiceLines().stream()
                        .filter(line -> line.getPurpose() == ServiceLinePurpose.EXPENSE)
                        .map(line -> new ServiceInvoiceRecorded.Line(
                                line.getLineNo(),
                                line.getDescription(),
                                Objects.requireNonNull(line.getExpenseAccount(), "expenseAccount"),
                                Objects.requireNonNull(line.getExpenseOrgUnitId(), "expenseOrgUnitId"),
                                line.getAmount()))
                        .toList(),
                landed.stockIncrease(),
                landed.cogsIncrease(),
                invoice.getVatAmount(),
                invoice.getTotalAmount());
    }

    private static FixedAssetPurchased assetEvent(SupplierInvoice invoice) {
        return new FixedAssetPurchased(
                SupplierInvoiceRecorded.DOCUMENT_TYPE,
                invoice.requireId(),
                invoice.getDocNo(),
                invoice.getDocDate(),
                invoice.getOrgUnitId(),
                invoice.getSupplierId(),
                invoice.getInvoiceSeries(),
                invoice.getInvoiceNo(),
                invoice.getInvoiceDate(),
                invoice.getDueDate(),
                invoice.sortedAssetLines().stream()
                        .map(line -> new FixedAssetPurchased.Line(
                                line.getLineNo(),
                                line.getAssetName(),
                                line.getAssetOrgUnitId(),
                                line.getAssetAccount(),
                                line.getAccumulatedAccount(),
                                line.getExpenseAccount(),
                                line.getUsefulLifeMonths(),
                                line.getInServiceDate(),
                                line.getAmount()))
                        .toList(),
                invoice.getVatAmount(),
                invoice.getTotalAmount());
    }

    /**
     * Chia chênh lệch giá và chi phí mua hàng vào tồn và 632; phiếu đảo thì đổi dấu. {@code receipts} đang khóa và đã gồm phần của hóa đơn (gốc).
     * Chi phí mua hàng trải trên phần hàng còn giữ: số chưa lên hóa đơn hay đã giảm công nợ không ảnh hưởng tới nó.
     */
    private ValueChange adjust(SupplierInvoice invoice, Map<UUID, GoodsReceiptLine> receipts) {
        boolean reversal = invoice.getReversalOfId() != null;
        List<PriceAdjustments.Part> goods = invoice.sortedLines().stream()
                .map(line -> new PriceAdjustments.Part(
                        line.requireId(),
                        line.getStockMoveLineId(),
                        signed(line.content().delta(), reversal),
                        receiptOf(line.getReceiptLineId(), receipts).adjustmentBase()))
                .toList();
        List<PriceAdjustments.Part> landed = invoice.landedCosts().stream()
                .map(part -> new PriceAdjustments.Part(
                        part.requireId(),
                        part.getStockMoveLineId(),
                        signed(part.getAmount(), reversal),
                        receiptOf(part.getReceiptLineId(), receipts).returnableQuantity()))
                .toList();
        return adjust(PriceAdjustments.LineTable.SUPPLIER_INVOICE, invoice, goods)
                .plus(adjust(PriceAdjustments.LineTable.LANDED_COST, invoice, landed));
    }

    private ValueChange adjust(
            PriceAdjustments.LineTable table, SupplierInvoice invoice, List<PriceAdjustments.Part> parts) {
        return costs.apply(
                table, SupplierInvoiceRecorded.DOCUMENT_TYPE, invoice.requireId(), invoice.getDocDate(), parts);
    }

    private static BigDecimal signed(BigDecimal amount, boolean reversal) {
        return reversal ? amount.negate() : amount;
    }

    private ValueChange recorded(SupplierInvoice invoice) {
        return costs.recorded(Stream.concat(
                        invoice.sortedLines().stream()
                                .map(line -> new PriceAdjustments.Recorded(
                                        line.getItemId(), line.getStockAdjustment(), line.getIssuedAdjustment())),
                        invoice.landedCosts().stream()
                                .map(part -> new PriceAdjustments.Recorded(
                                        part.getItemId(), part.getStockAdjustment(), part.getIssuedAdjustment())))
                .toList());
    }

    private Map<UUID, GoodsReceiptLine> lockReceipts(SupplierInvoice invoice) {
        return receiptLocks.lock(Stream.concat(
                        invoice.sortedLines().stream().map(SupplierInvoiceLine::getReceiptLineId),
                        invoice.landedCosts().stream().map(LandedCostAllocation::getReceiptLineId))
                .distinct()
                .toList());
    }

    /** Kiểm và dựng dòng theo loại hóa đơn; dòng của loại khác bị từ chối chứ không bỏ qua. */
    private SupplierInvoice.Details details(InvoiceContent content, Map<UUID, GoodsReceiptLine> locked) {
        List<FieldViolation> misplaced = new ArrayList<>();
        if (content.kind() != SupplierInvoiceKind.GOODS && !content.lines().isEmpty()) {
            misplaced.add(new FieldViolation("lines", "Chỉ hóa đơn hàng hóa có dòng nhận hàng."));
        }
        if (content.kind() != SupplierInvoiceKind.SERVICE
                && !content.serviceLines().isEmpty()) {
            misplaced.add(new FieldViolation("serviceLines", "Chỉ hóa đơn dịch vụ có dòng dịch vụ."));
        }
        if (content.kind() != SupplierInvoiceKind.ASSET && !content.assetLines().isEmpty()) {
            misplaced.add(new FieldViolation("assetLines", "Chỉ hóa đơn tài sản có dòng tài sản."));
        }
        if (!misplaced.isEmpty()) {
            throw new BusinessException(PurchasingErrorCode.INVOICE_INVALID, "Hóa đơn mua không hợp lệ.", misplaced);
        }
        return switch (content.kind()) {
            case GOODS -> new SupplierInvoice.Details(lines(content, locked), List.of(), List.of());
            case SERVICE ->
                new SupplierInvoice.Details(
                        List.of(),
                        directLines.services(
                                content.serviceLines(), content.orgUnitId(), content.invoiceDate(), locked),
                        List.of());
            case ASSET ->
                new SupplierInvoice.Details(
                        List.of(), List.of(), directLines.assets(content.assetLines(), content.invoiceDate()));
        };
    }

    /**
     * Kiểm và dựng các dòng nhận hàng. {@code locked} là dòng nhận hàng đã khóa (lúc duyệt); trống thì đọc thường.
     *
     * @throws BusinessException {@code INVOICE_INVALID}, {@code INVOICE_QUANTITY_EXCEEDED}
     */
    private List<SupplierInvoiceLine.Content> lines(InvoiceContent content, Map<UUID, GoodsReceiptLine> locked) {
        List<FieldViolation> violations = new ArrayList<>();
        List<FieldViolation> exceeded = new ArrayList<>();
        if (content.lines().isEmpty()) {
            violations.add(new FieldViolation("lines", "Hóa đơn mua cần ít nhất một dòng."));
        }
        Set<UUID> seen = new HashSet<>();
        Map<UUID, PurchaseOrder> orderCache = new HashMap<>();
        List<SupplierInvoiceLine.Content> lines = new ArrayList<>();
        for (int i = 0; i < content.lines().size(); i++) {
            LineInput input = content.lines().get(i);
            String path = "lines[" + i + "].";
            int before = violations.size();
            if (!seen.add(input.receiptLineId())) {
                violations.add(new FieldViolation(path + "receiptLineId", "Dòng nhận hàng đã có ở dòng khác."));
            }
            if (input.quantity().signum() <= 0
                    || input.quantity().stripTrailingZeros().scale() > Amounts.QUANTITY_SCALE) {
                violations.add(new FieldViolation(path + "quantity", "Số lượng lớn hơn 0, tối đa bốn chữ số lẻ."));
            }
            if (input.unitPrice().signum() < 0
                    || input.unitPrice().stripTrailingZeros().scale() > Amounts.UNIT_PRICE_SCALE) {
                violations.add(new FieldViolation(path + "unitPrice", "Đơn giá không âm, tối đa bốn chữ số lẻ."));
            }
            GoodsReceiptLine receipt = locked.containsKey(input.receiptLineId())
                    ? locked.get(input.receiptLineId())
                    : receiptLines.findById(input.receiptLineId()).orElse(null);
            if (receipt == null) {
                violations.add(new FieldViolation(path + "receiptLineId", "Không có dòng nhận hàng này."));
                continue;
            }
            if (receipt.isReversed()) {
                violations.add(new FieldViolation(path + "receiptLineId", "Phiếu nhập của dòng này đã bị đảo."));
            }
            if (!receipt.getOrgUnitId().equals(content.orgUnitId())) {
                violations.add(new FieldViolation(
                        path + "receiptLineId", "Dòng nhận hàng thuộc kho của đơn vị khác với đơn vị của hóa đơn."));
            }
            PurchaseOrder order = orderCache.computeIfAbsent(
                    receipt.getPurchaseOrderId(),
                    orderId -> orders.findById(orderId).orElseThrow());
            if (!order.getSupplierId().equals(content.supplierId())) {
                violations.add(new FieldViolation(
                        path + "receiptLineId", "Dòng nhận hàng thuộc đơn mua của nhà cung cấp khác."));
            }
            if (violations.size() > before) {
                continue;
            }
            if (input.quantity().compareTo(receipt.remainingQuantity()) > 0) {
                exceeded.add(new FieldViolation(
                        path + "quantity",
                        "Chỉ còn "
                                + receipt.remainingQuantity()
                                        .stripTrailingZeros()
                                        .toPlainString() + " (đơn vị cơ sở) chưa lập hóa đơn."));
                continue;
            }
            PurchaseOrderLine orderLine = order.sortedLines().stream()
                    .filter(line -> line.requireId().equals(receipt.getPurchaseOrderLineId()))
                    .findFirst()
                    .orElseThrow();
            VatCategory category = orderLine.getVatCategory();
            BigDecimal rate = masterData.vatRate(category, content.invoiceDate());
            BigDecimal amount = Amounts.lineAmount(input.quantity(), input.unitPrice());
            lines.add(new SupplierInvoiceLine.Content(
                    receipt.requireId(),
                    receipt.getStockMoveLineId(),
                    receipt.getPurchaseOrderLineId(),
                    receipt.getItemId(),
                    input.quantity(),
                    input.unitPrice(),
                    amount,
                    category,
                    rate,
                    Amounts.vndPercentOf(amount, rate),
                    receipt.provisionalFor(input.quantity())));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(PurchasingErrorCode.INVOICE_INVALID, "Hóa đơn mua không hợp lệ.", violations);
        }
        if (!exceeded.isEmpty()) {
            throw new BusinessException(
                    PurchasingErrorCode.INVOICE_QUANTITY_EXCEEDED,
                    "Số lập hóa đơn vượt phần đã nhận chưa lập hóa đơn.",
                    exceeded);
        }
        return lines;
    }

    /** Kiểm phần đầu (đơn vị, nhà cung cấp, số hóa đơn không trùng) và tính hạn thanh toán. */
    private SupplierInvoice.Header header(InvoiceContent content, @Nullable UUID selfId) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!orgUnits.existsActive(content.orgUnitId())) {
            violations.add(new FieldViolation("orgUnitId", "Đơn vị đã ngừng dùng hoặc không có trong doanh nghiệp."));
        }
        if (!masterData.supplierUsable(content.supplierId())) {
            violations.add(
                    new FieldViolation("supplierId", "Nhà cung cấp chưa được duyệt, đã ngừng dùng hoặc không có."));
        }
        String series = ItemLines.blankToNull(content.invoiceSeries());
        String number = content.invoiceNo().strip();
        // Không có chỉ mục duy nhất: số của hóa đơn đã bị đảo phải dùng lại được (ADR 0068, TK-134).
        locks.lock(TOPIC + ":" + content.supplierId());
        if (number.isEmpty()) {
            violations.add(new FieldViolation("invoiceNo", "Nhập số hóa đơn của nhà cung cấp."));
        } else if (Boolean.TRUE.equals(jdbc.sql("""
                        select exists (select 1 from pur.supplier_invoice i
                                       where i.supplier_id = :supplier
                                         and lower(coalesce(i.invoice_series, '')) = lower(:series)
                                         and lower(i.invoice_no) = lower(:number)
                                         and i.reversal_of_id is null
                                         and not exists (select 1 from pur.supplier_invoice r
                                                         where r.reversal_of_id = i.id
                                                           and r.status in ('APPROVED', 'POSTED'))
                                         and (cast(:self as uuid) is null or i.id <> cast(:self as uuid)))
                        """)
                .param("supplier", content.supplierId())
                .param("series", series == null ? "" : series)
                .param("number", number)
                .param("self", selfId)
                .query(Boolean.class)
                .single())) {
            violations.add(new FieldViolation("invoiceNo", "Hóa đơn này của nhà cung cấp đã được nhập."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(PurchasingErrorCode.INVOICE_INVALID, "Hóa đơn mua không hợp lệ.", violations);
        }
        int termDays = masterData.supplierPaymentTermDays(content.supplierId()).orElse(0);
        return new SupplierInvoice.Header(
                content.orgUnitId(),
                content.docDate(),
                content.supplierId(),
                series,
                number,
                content.invoiceDate(),
                content.invoiceDate().plusDays(termDays),
                content.description());
    }

    /**
     * Có dòng mà đơn giá hóa đơn lệch đơn giá tạm (giá tạm chia số lượng) quá dung sai: giá tạm 0 mà đơn giá dương cũng là lệch.
     */
    static boolean hasPriceVariance(List<SupplierInvoiceLine.Content> lines, BigDecimal tolerancePercent) {
        for (SupplierInvoiceLine.Content line : lines) {
            BigDecimal provisionalUnit =
                    Amounts.divide(line.provisionalAmount(), line.quantity(), Amounts.UNIT_PRICE_SCALE);
            if (provisionalUnit.signum() == 0) {
                if (line.unitPrice().signum() > 0) {
                    return true;
                }
                continue;
            }
            BigDecimal percent = Amounts.divide(
                    line.unitPrice().subtract(provisionalUnit).abs().multiply(BigDecimal.valueOf(100)),
                    provisionalUnit,
                    Amounts.UNIT_PRICE_SCALE);
            if (percent.compareTo(tolerancePercent) > 0) {
                return true;
            }
        }
        return false;
    }

    private static InvoiceContent contentOf(SupplierInvoice invoice) {
        return new InvoiceContent(
                invoice.getKind(),
                invoice.getOrgUnitId(),
                invoice.getDocDate(),
                invoice.getSupplierId(),
                invoice.getInvoiceSeries(),
                invoice.getInvoiceNo(),
                invoice.getInvoiceDate(),
                invoice.getDescription(),
                invoice.sortedLines().stream()
                        .map(line -> new LineInput(line.getReceiptLineId(), line.getQuantity(), line.getUnitPrice()))
                        .toList(),
                invoice.sortedServiceLines().stream()
                        .map(line -> new ServiceInput(
                                line.getDescription(),
                                line.getPurpose(),
                                line.getExpenseAccount(),
                                line.getExpenseOrgUnitId(),
                                line.getBasis() == null ? LandedCostBasis.VALUE : line.getBasis(),
                                line.sortedAllocations().stream()
                                        .map(part -> new AllocationInput(part.getReceiptLineId(), part.getAmount()))
                                        .toList(),
                                line.getAmount(),
                                line.getVatCategory()))
                        .toList(),
                invoice.sortedAssetLines().stream()
                        .map(line -> new AssetInput(
                                line.getAssetName(),
                                line.getAssetOrgUnitId(),
                                line.getAssetAccount(),
                                line.getAccumulatedAccount(),
                                line.getExpenseAccount(),
                                line.getUsefulLifeMonths(),
                                line.getInServiceDate(),
                                line.getAmount(),
                                line.getVatCategory()))
                        .toList());
    }

    private static void requireDraft(SupplierInvoice invoice) {
        if (invoice.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ sửa, xóa được hóa đơn mua còn nháp.");
        }
    }

    private SupplierInvoice find(UUID id) {
        return invoices.findById(id).orElseThrow(() -> notFound(id));
    }

    /** Để xem: ngoài phạm vi của quyền xem thì như không có (ADR 0074). */
    private SupplierInvoice readable(UUID id) {
        SupplierInvoice invoice = find(id);
        if (!scopes.of(READ).contains(invoice.getOrgUnitId())) {
            throw notFound(id);
        }
        return invoice;
    }

    /** Để ghi: ngoài phạm vi của {@code permission} thì 403. */
    private SupplierInvoice writable(UUID id, String permission) {
        SupplierInvoice invoice = find(id);
        requireScope(permission, invoice.getOrgUnitId());
        return invoice;
    }

    private void requireScope(String permission, UUID orgUnitId) {
        scopes.requireWriteScope(permission, orgUnitId, "hóa đơn mua");
    }

    /** Cảnh báo của bản chưa duyệt: hóa đơn tính cả hàng đã trả nhà cung cấp, sẽ cần hóa đơn điều chỉnh. */
    private static List<String> warningsOf(SupplierInvoice invoice) {
        boolean open =
                invoice.getStatus() == DocumentStatus.DRAFT || invoice.getStatus() == DocumentStatus.PENDING_APPROVAL;
        if (!open || invoice.getReversalOfId() != null || invoice.sortedLines().isEmpty()) {
            return List.of();
        }
        List<String> warnings = new ArrayList<>();
        for (SupplierInvoiceLine line : invoice.sortedLines()) {
            GoodsReceiptLine receipt = invoice.receipt(line.getReceiptLineId());
            BigDecimal payable = receipt.getInvoicedQuantity()
                    .subtract(receipt.getCreditedQuantity())
                    .add(line.getQuantity());
            if (payable.compareTo(receipt.returnableQuantity()) > 0) {
                warnings.add("Dòng " + line.getLineNo()
                        + " tính cả hàng đã trả nhà cung cấp; cần thêm hóa đơn điều chỉnh cho phần đó.");
            }
        }
        return warnings;
    }

    private SupplierInvoice loaded(SupplierInvoice invoice) {
        Set<UUID> receiptIds = new HashSet<>();
        invoice.sortedLines().forEach(line -> receiptIds.add(line.getReceiptLineId()));
        invoice.landedCosts().forEach(part -> receiptIds.add(part.getReceiptLineId()));
        Map<UUID, GoodsReceiptLine> receipts = new HashMap<>();
        receiptLines.findAllById(receiptIds).forEach(receipt -> receipts.put(receipt.requireId(), receipt));
        invoice.showReceipts(receipts);
        invoice.showWarnings(warningsOf(invoice));
        invoice.showReversedBy(invoices.findByReversalOfId(invoice.requireId())
                .map(SupplierInvoice::requireId)
                .orElse(null));
        invoice.sortedAssetLines();
        return invoice;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy hóa đơn mua " + id);
    }
}
