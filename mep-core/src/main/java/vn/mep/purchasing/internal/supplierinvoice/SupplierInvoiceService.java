package vn.mep.purchasing.internal.supplierinvoice;

import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.InventoryApi;
import vn.mep.inventory.events.GroupAmounts;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.VatCategory;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.OrgUnitDirectory;
import vn.mep.purchasing.events.FixedAssetPurchased;
import vn.mep.purchasing.events.ServiceInvoiceRecorded;
import vn.mep.purchasing.events.SupplierInvoiceRecorded;
import vn.mep.purchasing.internal.ItemLines;
import vn.mep.purchasing.internal.PurchasingErrorCode;
import vn.mep.purchasing.internal.order.PurchaseOrder;
import vn.mep.purchasing.internal.order.PurchaseOrderLine;
import vn.mep.purchasing.internal.order.PurchaseOrderRepository;
import vn.mep.purchasing.internal.receipt.GoodsReceiptLine;
import vn.mep.purchasing.internal.receipt.GoodsReceiptLineRepository;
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
 *       transaction. Bút toán và {@code POSTED} do bộ hạch toán. Chưa có phiếu đảo: sai thì phiếu kế toán điều chỉnh.</li>
 * </ul>
 * Hóa đơn dịch vụ ({@code SERVICE}) và tài sản cố định ({@code ASSET}) đi cùng vòng đời nhưng không đụng kho: dòng kiểm ở
 * {@link DirectInvoiceLines}, mỗi lần duyệt kiểm lại tham chiếu và thuế suất, duyệt đủ cấp phát PUR-SVC hoặc FA-ACQ.
 */
@Service
public class SupplierInvoiceService {

    static final String TOPIC = "pur.supplier_invoice";

    private final SupplierInvoiceRepository invoices;
    private final GoodsReceiptLineRepository receiptLines;
    private final PurchaseOrderRepository orders;
    private final PurchasingSettingService settings;
    private final DocumentLifecycle lifecycle;
    private final MasterDataApi masterData;
    private final InventoryApi inventory;
    private final DirectInvoiceLines directLines;
    private final OrgUnitDirectory orgUnits;
    private final PlatformApi platform;
    private final JdbcClient jdbc;
    private final EntityManager entityManager;

    SupplierInvoiceService(
            SupplierInvoiceRepository invoices,
            GoodsReceiptLineRepository receiptLines,
            PurchaseOrderRepository orders,
            PurchasingSettingService settings,
            DocumentLifecycle lifecycle,
            MasterDataApi masterData,
            InventoryApi inventory,
            DirectInvoiceLines directLines,
            OrgUnitDirectory orgUnits,
            PlatformApi platform,
            JdbcClient jdbc,
            EntityManager entityManager) {
        this.invoices = invoices;
        this.receiptLines = receiptLines;
        this.orders = orders;
        this.settings = settings;
        this.lifecycle = lifecycle;
        this.masterData = masterData;
        this.inventory = inventory;
        this.directLines = directLines;
        this.orgUnits = orgUnits;
        this.platform = platform;
        this.jdbc = jdbc;
        this.entityManager = entityManager;
    }

    /** Một dòng hóa đơn: dòng nhận hàng, số lượng theo đơn vị cơ sở và đơn giá trước thuế theo đơn vị cơ sở. */
    public record LineInput(UUID receiptLineId, BigDecimal quantity, BigDecimal unitPrice) {

        public LineInput {
            Objects.requireNonNull(receiptLineId, "receiptLineId");
            Objects.requireNonNull(quantity, "quantity");
            Objects.requireNonNull(unitPrice, "unitPrice");
        }
    }

    /** Một dòng dịch vụ: chi phí vào tài khoản nào, đơn vị nào chịu, tiền trước thuế. */
    public record ServiceInput(
            String description,
            String expenseAccount,
            UUID expenseOrgUnitId,
            BigDecimal amount,
            VatCategory vatCategory) {

        public ServiceInput {
            Objects.requireNonNull(description, "description");
            Objects.requireNonNull(expenseAccount, "expenseAccount");
            Objects.requireNonNull(expenseOrgUnitId, "expenseOrgUnitId");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(vatCategory, "vatCategory");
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
    public Page<SupplierInvoice> page(
            LocalDate from, LocalDate to, @Nullable DocumentStatus status, Pageable pageable) {
        if (from.isAfter(to)) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("from", "Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.")));
        }
        return status == null
                ? invoices.findByDocDateBetween(from, to, pageable)
                : invoices.findByDocDateBetweenAndStatus(from, to, status, pageable);
    }

    @PreAuthorize("hasAuthority('purchasing.supplier-invoice:read')")
    @Transactional(readOnly = true)
    public SupplierInvoice get(UUID id) {
        return loaded(find(id));
    }

    /** Dòng nhận hàng của nhà cung cấp còn chưa lập hóa đơn hết (để chọn khi lập hóa đơn). */
    @PreAuthorize("hasAuthority('purchasing.supplier-invoice:read')")
    @Transactional(readOnly = true)
    public Page<GoodsReceiptLine> openReceiptLines(UUID supplierId, Pageable pageable) {
        return receiptLines.findOpenBySupplier(supplierId, pageable);
    }

    /** @throws BusinessException {@code INVOICE_INVALID}, {@code INVOICE_QUANTITY_EXCEEDED} */
    @PreAuthorize("hasAuthority('purchasing.supplier-invoice:create')")
    @Transactional
    public SupplierInvoice create(InvoiceContent content) {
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
        ETags.requireVersion(invoice, expectedVersion + 1);
        requireDraft(invoice);
        if (content.kind() != invoice.getKind()) {
            throw new BusinessException(
                    PurchasingErrorCode.INVOICE_INVALID,
                    "Hóa đơn mua không hợp lệ.",
                    List.of(new FieldViolation("kind", "Không đổi được loại hóa đơn; xóa bản nháp rồi lập lại.")));
        }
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
        SupplierInvoice invoice = find(id);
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
        loaded(invoice);
        requireDraft(invoice);
        InvoiceContent content = contentOf(invoice);
        header(content, id);
        SupplierInvoice.Details details = details(content, Map.of());
        invoice.replaceDetails(details);
        invoice.decidePriceVariance(hasPriceVariance(details.goods(), settings.priceTolerancePercent()));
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
        SupplierInvoice invoice = find(id);
        ETags.requireVersion(invoice, expectedVersion);
        loaded(invoice);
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
                                + " đã đổi vì hóa đơn khác của cùng dòng nhận hàng vừa được ghi. Trả hóa đơn về nháp rồi"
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
                case SERVICE -> platform.publish(ServiceInvoiceRecorded.EVENT_TYPE, TOPIC, id, serviceEvent(saved));
                case ASSET -> platform.publish(FixedAssetPurchased.EVENT_TYPE, TOPIC, id, assetEvent(saved));
            }
        }
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('purchasing.supplier-invoice:approve')")
    @Transactional
    public SupplierInvoice returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        SupplierInvoice invoice = find(id);
        ETags.requireVersion(invoice, expectedVersion);
        lifecycle.returnToDraft(invoice, comment);
        SupplierInvoice saved = invoices.saveAndFlush(invoice);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('purchasing.supplier-invoice:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(find(id));
    }

    /**
     * Ghi phần đã lập hóa đơn, điều chỉnh giá trị tồn và dựng sự kiện PUR-INV. Gọi sau khi duyệt đủ cấp, dưới khóa của đơn mua
     * và dòng nhận hàng.
     */
    private SupplierInvoiceRecorded record(SupplierInvoice invoice, Map<UUID, GoodsReceiptLine> locked) {
        List<InventoryApi.CostAdjustment> adjustments = new ArrayList<>();
        for (SupplierInvoiceLine line : invoice.sortedLines()) {
            GoodsReceiptLine receipt = Objects.requireNonNull(locked.get(line.getReceiptLineId()), "receipt");
            receipt.invoice(line.getQuantity(), line.getProvisionalAmount());
            BigDecimal delta = line.getAmount().subtract(line.getProvisionalAmount());
            if (delta.signum() != 0) {
                adjustments.add(new InventoryApi.CostAdjustment(line.requireId(), line.getStockMoveLineId(), delta));
            }
        }
        receiptLines.flush();
        Map<UUID, InventoryApi.CostAdjusted> adjusted = new HashMap<>();
        if (!adjustments.isEmpty()) {
            for (InventoryApi.CostAdjusted result : inventory.adjustCost(
                    SupplierInvoiceRecorded.DOCUMENT_TYPE, invoice.requireId(), invoice.getDocDate(), adjustments)) {
                adjusted.put(result.sourceLineId(), result);
            }
        }
        Map<String, BigDecimal> stockByGroup = new HashMap<>();
        BigDecimal issued = BigDecimal.ZERO;
        for (SupplierInvoiceLine line : invoice.sortedLines()) {
            InventoryApi.CostAdjusted result = adjusted.get(line.requireId());
            BigDecimal stockPart = result == null ? BigDecimal.ZERO : result.stockAmount();
            BigDecimal issuedPart = result == null ? BigDecimal.ZERO : result.issuedAmount();
            if (result != null) {
                stockByGroup.merge(result.accountingGroup().name(), stockPart, BigDecimal::add);
                issued = issued.add(issuedPart);
            }
            jdbc.sql("""
                            update pur.supplier_invoice_line set stock_adjustment = :stock, issued_adjustment = :issued
                            where id = :id
                            """)
                    .param("stock", stockPart)
                    .param("issued", issuedPart)
                    .param("id", line.requireId())
                    .update();
        }
        Map<String, BigDecimal> increase = new HashMap<>();
        Map<String, BigDecimal> decrease = new HashMap<>();
        for (Map.Entry<String, BigDecimal> entry : stockByGroup.entrySet()) {
            if (entry.getValue().signum() > 0) {
                increase.put(entry.getKey(), entry.getValue());
            } else if (entry.getValue().signum() < 0) {
                decrease.put(entry.getKey(), entry.getValue().negate());
            }
        }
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
                GroupAmounts.of(increase),
                GroupAmounts.of(decrease),
                issued.signum() > 0 ? issued : BigDecimal.ZERO,
                issued.signum() < 0 ? issued.negate() : BigDecimal.ZERO);
    }

    private static ServiceInvoiceRecorded serviceEvent(SupplierInvoice invoice) {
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
                        .map(line -> new ServiceInvoiceRecorded.Line(
                                line.getLineNo(),
                                line.getDescription(),
                                line.getExpenseAccount(),
                                line.getExpenseOrgUnitId(),
                                line.getAmount()))
                        .toList(),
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

    /** Khóa các đơn mua của hóa đơn (theo id) rồi các dòng nhận hàng (theo id): cùng thứ tự với nhận hàng và đảo phiếu nhập. */
    private Map<UUID, GoodsReceiptLine> lockReceipts(SupplierInvoice invoice) {
        Set<UUID> receiptIds = new HashSet<>();
        for (SupplierInvoiceLine line : invoice.sortedLines()) {
            receiptIds.add(line.getReceiptLineId());
        }
        Set<UUID> orderIds = new TreeSet<>();
        for (GoodsReceiptLine receipt : receiptLines.findAllById(receiptIds)) {
            orderIds.add(receipt.getPurchaseOrderId());
        }
        for (UUID orderId : orderIds) {
            orders.findForUpdate(orderId);
        }
        Map<UUID, GoodsReceiptLine> locked = new HashMap<>();
        for (GoodsReceiptLine receipt : receiptLines.lockAll(receiptIds)) {
            entityManager.refresh(receipt);
            locked.put(receipt.requireId(), receipt);
        }
        return locked;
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
                        List.of(), directLines.services(content.serviceLines(), content.invoiceDate()), List.of());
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
        if (number.isEmpty()) {
            violations.add(new FieldViolation("invoiceNo", "Nhập số hóa đơn của nhà cung cấp."));
        } else if (Boolean.TRUE.equals(jdbc.sql("""
                        select exists (select 1 from pur.supplier_invoice
                                       where supplier_id = :supplier
                                         and lower(coalesce(invoice_series, '')) = lower(:series)
                                         and lower(invoice_no) = lower(:number)
                                         and (cast(:self as uuid) is null or id <> cast(:self as uuid)))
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
                                line.getExpenseAccount(),
                                line.getExpenseOrgUnitId(),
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

    private static SupplierInvoice loaded(SupplierInvoice invoice) {
        invoice.sortedLines();
        invoice.sortedServiceLines();
        invoice.sortedAssetLines();
        return invoice;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy hóa đơn mua " + id);
    }
}
