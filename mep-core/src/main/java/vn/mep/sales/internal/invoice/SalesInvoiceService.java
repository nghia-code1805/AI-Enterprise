package vn.mep.sales.internal.invoice;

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
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.contracts.integration.EInvoiceIssueRequest;
import vn.mep.contracts.integration.IntegrationJobTypes;
import vn.mep.masterdata.CustomerBillingInfo;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.LegalEntityInfo;
import vn.mep.masterdata.MasterDataApi;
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
import vn.mep.platform.kernel.IntegrationJobs;
import vn.mep.platform.kernel.OrgUnitDirectory;
import vn.mep.sales.events.SalesInvoiceIssued;
import vn.mep.sales.internal.SalesErrorCode;
import vn.mep.sales.internal.delivery.DeliveryLine;
import vn.mep.sales.internal.delivery.DeliveryLineRepository;
import vn.mep.sales.internal.order.InvoiceableOrders;

/**
 * Hóa đơn bán (thiết kế GĐ 2 mục 6.5, ADR 0048 và 0049): lập, sửa, xóa nháp, trình ({@code sales.invoice:create}), duyệt, trả về và gửi
 * lại hóa đơn điện tử ({@code :approve}), xem và tải XML ({@code :read}).
 * <ul>
 *   <li>Mỗi dòng trỏ một dòng giao hàng chưa đảo của đơn bán cùng khách hàng, cùng đơn vị với hóa đơn; số lượng (đơn vị cơ sở) không
 *       vượt phần chưa lập hóa đơn; một dòng giao hàng chỉ một lần trên một hóa đơn.</li>
 *   <li>Thành tiền dòng = thành tiền sau chiết khấu của dòng đơn × số lập / số đặt, làm tròn VND; thuế suất theo loại thuế của dòng
 *       đơn ở ngày hóa đơn (như hóa đơn mua).</li>
 *   <li>Duyệt đủ cấp: ghi số đã lập hóa đơn vào dòng giao hàng và dòng đơn, tạo việc phát hành hóa đơn điện tử cùng transaction. Chưa
 *       có bút toán: SAL-INV phát ở {@link EInvoiceIssueHandler} khi hóa đơn đã phát hành.</li>
 *   <li>Hóa đơn đã phát hành không sửa, không đảo: sai thì dùng hàng trả lại hoặc giảm giá (lát 5).</li>
 * </ul>
 */
@Service
public class SalesInvoiceService {

    static final String TOPIC = "sal.invoice";

    private final SalesInvoiceRepository invoices;
    private final DeliveryLineRepository deliveryLines;
    private final InvoiceableOrders orders;
    private final EInvoiceState einvoices;
    private final IntegrationJobs jobs;
    private final DocumentLifecycle lifecycle;
    private final MasterDataApi masterData;
    private final OrgUnitDirectory orgUnits;
    private final PlatformApi platform;
    private final EntityManager entityManager;

    SalesInvoiceService(
            SalesInvoiceRepository invoices,
            DeliveryLineRepository deliveryLines,
            InvoiceableOrders orders,
            EInvoiceState einvoices,
            IntegrationJobs jobs,
            DocumentLifecycle lifecycle,
            MasterDataApi masterData,
            OrgUnitDirectory orgUnits,
            PlatformApi platform,
            EntityManager entityManager) {
        this.invoices = invoices;
        this.deliveryLines = deliveryLines;
        this.orders = orders;
        this.einvoices = einvoices;
        this.jobs = jobs;
        this.lifecycle = lifecycle;
        this.masterData = masterData;
        this.orgUnits = orgUnits;
        this.platform = platform;
        this.entityManager = entityManager;
    }

    /** Một dòng hóa đơn: dòng giao hàng và số lượng theo đơn vị cơ sở. */
    public record LineInput(UUID deliveryLineId, BigDecimal quantity) {

        public LineInput {
            Objects.requireNonNull(deliveryLineId, "deliveryLineId");
            Objects.requireNonNull(quantity, "quantity");
        }
    }

    /** Nội dung hóa đơn khi lập hoặc sửa. */
    public record InvoiceContent(
            UUID orgUnitId, LocalDate docDate, UUID customerId, String description, List<LineInput> lines) {

        public InvoiceContent {
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(customerId, "customerId");
            Objects.requireNonNull(description, "description");
            lines = List.copyOf(lines);
        }
    }

    @PreAuthorize("hasAuthority('sales.invoice:read')")
    @Transactional(readOnly = true)
    public Page<SalesInvoice> page(
            LocalDate from,
            LocalDate to,
            @Nullable DocumentStatus status,
            @Nullable EInvoiceStatus einvoiceStatus,
            Pageable pageable) {
        if (from.isAfter(to)) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("from", "Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.")));
        }
        return invoices.search(from, to, status, einvoiceStatus, pageable);
    }

    @PreAuthorize("hasAuthority('sales.invoice:read')")
    @Transactional(readOnly = true)
    public SalesInvoice get(UUID id) {
        return loaded(find(id));
    }

    /** Dòng giao hàng của khách hàng còn chưa lập hóa đơn hết (để chọn khi lập hóa đơn). */
    @PreAuthorize("hasAuthority('sales.invoice:read')")
    @Transactional(readOnly = true)
    public Page<DeliveryLine> openDeliveryLines(UUID customerId, Pageable pageable) {
        return deliveryLines.findOpenByCustomer(customerId, pageable);
    }

    /** Tệp XML của hóa đơn điện tử đã phát hành, đúng từng byte. */
    @PreAuthorize("hasAuthority('sales.invoice:read')")
    @Transactional(readOnly = true)
    public byte[] einvoiceXml(UUID id) {
        find(id);
        return einvoices
                .document(id)
                .orElseThrow(() ->
                        new BusinessException(CommonErrorCode.NOT_FOUND, "Hóa đơn chưa có tệp hóa đơn điện tử " + id));
    }

    /** @throws BusinessException {@code INVOICE_INVALID}, {@code INVOICE_QUANTITY_EXCEEDED} */
    @PreAuthorize("hasAuthority('sales.invoice:create')")
    @Transactional
    public SalesInvoice create(InvoiceContent content) {
        SalesInvoice.Header header = header(content);
        SalesInvoice saved = invoices.saveAndFlush(new SalesInvoice(header, lines(content, Map.of())));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /** @throws BusinessException {@code INVOICE_INVALID}, {@code INVOICE_QUANTITY_EXCEEDED}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('sales.invoice:create')")
    @Transactional
    public SalesInvoice update(UUID id, long expectedVersion, InvoiceContent content) {
        SalesInvoice invoice = invoices.findForLineEdit(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(invoice, expectedVersion + 1);
        requireDraft(invoice);
        invoice.changeHeader(header(content));
        invoice.replaceLines(lines(content, Map.of()));
        SalesInvoice saved = invoices.saveAndFlush(invoice);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('sales.invoice:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        SalesInvoice invoice = find(id);
        ETags.requireVersion(invoice, expectedVersion);
        requireDraft(invoice);
        invoices.delete(invoice);
        invoices.flush();
        platform.notifyChange(TOPIC, id);
    }

    /**
     * Trình: kiểm lại và tính lại các dòng, và kiểm người bán đã có mã số thuế.
     *
     * @throws BusinessException {@code INVOICE_INVALID}, {@code INVOICE_QUANTITY_EXCEEDED}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('sales.invoice:create')")
    @Transactional
    public SalesInvoice submit(UUID id, @Nullable String comment) {
        SalesInvoice invoice = invoices.findForLineEdit(id).orElseThrow(() -> notFound(id));
        loaded(invoice);
        requireDraft(invoice);
        InvoiceContent content = contentOf(invoice);
        invoice.changeHeader(header(content));
        invoice.replaceLines(lines(content, Map.of()));
        seller(invoice.getOrgUnitId());
        lifecycle.submit(invoice, comment);
        SalesInvoice saved = invoices.saveAndFlush(invoice);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Duyệt một cấp. Duyệt đủ cấp thì ghi số đã lập hóa đơn và gửi phát hành hóa đơn điện tử; hóa đơn ở lại {@code APPROVED} cho tới
     * khi phát hành xong và hạch toán.
     *
     * @throws BusinessException {@code CONFLICT}, {@code INVOICE_INVALID}, {@code INVOICE_QUANTITY_EXCEEDED}, lỗi của khung chứng từ
     */
    @PreAuthorize("hasAuthority('sales.invoice:approve')")
    @Transactional
    public SalesInvoice approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        SalesInvoice invoice = find(id);
        ETags.requireVersion(invoice, expectedVersion);
        loaded(invoice);
        Map<UUID, DeliveryLine> locked = lockDeliveries(invoice);
        lines(contentOf(invoice), locked);
        DocumentStatus status = lifecycle.approve(invoice, comment, exceptionReason);
        SalesInvoice saved = invoices.saveAndFlush(invoice);
        if (status == DocumentStatus.APPROVED) {
            for (SalesInvoiceLine line : saved.sortedLines()) {
                Objects.requireNonNull(locked.get(line.getDeliveryLineId()), "delivery")
                        .invoice(line.getQuantity());
                orders.addInvoiced(line.getSalesOrderLineId(), line.getQuantity());
            }
            deliveryLines.flush();
            UUID job = jobs.create(
                    IntegrationJobTypes.EINVOICE_ISSUE, SalesInvoiceIssued.DOCUMENT_TYPE, id, payload(saved));
            einvoices.pending(id, job);
            entityManager.refresh(saved);
        }
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('sales.invoice:approve')")
    @Transactional
    public SalesInvoice returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        SalesInvoice invoice = find(id);
        ETags.requireVersion(invoice, expectedVersion);
        lifecycle.returnToDraft(invoice, comment);
        SalesInvoice saved = invoices.saveAndFlush(invoice);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Gửi lại hóa đơn điện tử phát hành lỗi, với thông tin người mua, người bán hiện tại. Khóa việc trước rồi mới khóa hóa đơn, cùng
     * thứ tự với job áp kết quả.
     *
     * @throws BusinessException {@code CONFLICT}, {@code EINVOICE_INVALID_STATE}, {@code INVOICE_INVALID}
     */
    @PreAuthorize("hasAuthority('sales.invoice:approve')")
    @Transactional
    public SalesInvoice reissue(UUID id, long expectedVersion) {
        SalesInvoice invoice = find(id);
        ETags.requireVersion(invoice, expectedVersion);
        requireFailed(invoice);
        UUID job = jobs.resend(Objects.requireNonNull(invoice.getEinvoiceJobId(), "einvoiceJobId"), payload(invoice));
        // Nạp lại dưới khóa bằng truy vấn mới (Hibernate không refresh kèm khóa được khi các dòng đã nạp).
        entityManager.detach(invoice);
        invoice = invoices.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(invoice, expectedVersion);
        requireFailed(invoice);
        einvoices.pending(id, job);
        entityManager.refresh(invoice);
        platform.notifyChange(TOPIC, id);
        return loaded(invoice);
    }

    @PreAuthorize("hasAuthority('sales.invoice:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(find(id));
    }

    /** Khóa các đơn bán của hóa đơn (theo id) rồi các dòng giao hàng (theo id): cùng thứ tự với giao hàng và đảo phiếu xuất. */
    private Map<UUID, DeliveryLine> lockDeliveries(SalesInvoice invoice) {
        Set<UUID> deliveryIds = new HashSet<>();
        for (SalesInvoiceLine line : invoice.sortedLines()) {
            deliveryIds.add(line.getDeliveryLineId());
        }
        // Đọc id đơn mà không nạp dòng giao hàng: dòng nạp trước khi khóa sẽ cũ nếu hóa đơn khác vừa ghi xong.
        orders.lock(deliveryLines.salesOrderIdsOf(deliveryIds));
        Map<UUID, DeliveryLine> locked = new HashMap<>();
        for (DeliveryLine delivery : deliveryLines.lockAll(deliveryIds)) {
            locked.put(delivery.requireId(), delivery);
        }
        return locked;
    }

    /**
     * Kiểm và dựng các dòng. {@code locked} là dòng giao hàng đã khóa (lúc duyệt); trống thì đọc thường.
     *
     * @throws BusinessException {@code INVOICE_INVALID}, {@code INVOICE_QUANTITY_EXCEEDED}
     */
    private List<SalesInvoiceLine.Content> lines(InvoiceContent content, Map<UUID, DeliveryLine> locked) {
        List<FieldViolation> violations = new ArrayList<>();
        List<FieldViolation> exceeded = new ArrayList<>();
        if (content.lines().isEmpty()) {
            violations.add(new FieldViolation("lines", "Hóa đơn bán cần ít nhất một dòng."));
        }
        Map<UUID, DeliveryLine> deliveries = locked;
        if (deliveries.isEmpty()) {
            deliveries = new HashMap<>();
            for (DeliveryLine delivery : deliveryLines.findAllById(
                    content.lines().stream().map(LineInput::deliveryLineId).toList())) {
                deliveries.put(delivery.requireId(), delivery);
            }
        }
        Map<UUID, InvoiceableOrders.OrderLine> orderLines = orders.lines(deliveries.values().stream()
                .map(DeliveryLine::getSalesOrderLineId)
                .distinct()
                .toList());
        Set<UUID> seen = new HashSet<>();
        List<SalesInvoiceLine.Content> lines = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (int i = 0; i < content.lines().size(); i++) {
            LineInput input = content.lines().get(i);
            String path = "lines[" + i + "].";
            int before = violations.size();
            if (!seen.add(input.deliveryLineId())) {
                violations.add(new FieldViolation(path + "deliveryLineId", "Dòng giao hàng đã có ở dòng khác."));
            }
            if (input.quantity().signum() <= 0
                    || input.quantity().stripTrailingZeros().scale() > Amounts.QUANTITY_SCALE) {
                violations.add(new FieldViolation(path + "quantity", "Số lượng lớn hơn 0, tối đa bốn chữ số lẻ."));
            }
            DeliveryLine delivery = deliveries.get(input.deliveryLineId());
            if (delivery == null) {
                violations.add(new FieldViolation(path + "deliveryLineId", "Không có dòng giao hàng này."));
                continue;
            }
            if (delivery.isReversed()) {
                violations.add(new FieldViolation(path + "deliveryLineId", "Phiếu xuất của dòng này đã bị đảo."));
            }
            InvoiceableOrders.OrderLine order =
                    Objects.requireNonNull(orderLines.get(delivery.getSalesOrderLineId()), "orderLine");
            if (!order.customerId().equals(content.customerId())) {
                violations.add(new FieldViolation(
                        path + "deliveryLineId", "Dòng giao hàng thuộc đơn bán của khách hàng khác."));
            }
            if (!order.orgUnitId().equals(content.orgUnitId())) {
                violations.add(new FieldViolation(
                        path + "deliveryLineId",
                        "Dòng giao hàng thuộc đơn bán của đơn vị khác với đơn vị của hóa đơn."));
            }
            if (violations.size() > before) {
                continue;
            }
            if (input.quantity().compareTo(delivery.remainingQuantity()) > 0) {
                exceeded.add(new FieldViolation(
                        path + "quantity",
                        "Chỉ còn "
                                + delivery.remainingQuantity()
                                        .stripTrailingZeros()
                                        .toPlainString() + " (đơn vị cơ sở) chưa lập hóa đơn."));
                continue;
            }
            BigDecimal amount =
                    Amounts.divide(order.amount().multiply(input.quantity()), order.baseQuantity(), Amounts.VND_SCALE);
            BigDecimal rate = masterData.vatRate(order.vatCategory(), content.docDate());
            BigDecimal vat = Amounts.vndPercentOf(amount, rate);
            total = total.add(amount).add(vat);
            lines.add(new SalesInvoiceLine.Content(
                    delivery.requireId(),
                    delivery.getSalesOrderLineId(),
                    delivery.getItemId(),
                    input.quantity(),
                    Amounts.divide(order.amount(), order.baseQuantity(), Amounts.UNIT_PRICE_SCALE),
                    amount,
                    order.vatCategory(),
                    rate,
                    vat));
        }
        if (violations.isEmpty() && exceeded.isEmpty() && total.signum() == 0) {
            violations.add(new FieldViolation("lines", "Tổng thanh toán của hóa đơn phải lớn hơn 0."));
        }
        if (!violations.isEmpty()) {
            throw invalid(violations);
        }
        if (!exceeded.isEmpty()) {
            throw new BusinessException(
                    SalesErrorCode.INVOICE_QUANTITY_EXCEEDED,
                    "Số lập hóa đơn vượt phần đã giao chưa lập hóa đơn.",
                    exceeded);
        }
        return lines;
    }

    /** Kiểm phần đầu (đơn vị, khách hàng) và lấy số ngày được nợ. */
    private SalesInvoice.Header header(InvoiceContent content) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!orgUnits.existsActive(content.orgUnitId())) {
            violations.add(new FieldViolation("orgUnitId", "Đơn vị đã ngừng dùng hoặc không có trong doanh nghiệp."));
        }
        if (!masterData.customerUsable(content.customerId())) {
            violations.add(
                    new FieldViolation("customerId", "Khách hàng chưa được duyệt, đã ngừng dùng hoặc không có."));
        }
        if (!violations.isEmpty()) {
            throw invalid(violations);
        }
        int termDays = customer(content.customerId()).paymentTermDays();
        return new SalesInvoice.Header(
                content.orgUnitId(), content.docDate(), content.customerId(), termDays, content.description());
    }

    /** Nội dung gửi phát hành: tự đủ, gateway không đọc ngược dữ liệu của lõi. */
    private EInvoiceIssueRequest payload(SalesInvoice invoice) {
        LegalEntityInfo seller = seller(invoice.getOrgUnitId());
        CustomerBillingInfo buyer = customer(invoice.getCustomerId());
        List<EInvoiceIssueRequest.Line> lines = new ArrayList<>();
        for (SalesInvoiceLine line : invoice.sortedLines()) {
            ItemInfo item = masterData
                    .item(line.getItemId())
                    .orElseThrow(() -> new IllegalStateException("Không có mặt hàng " + line.getItemId()));
            lines.add(new EInvoiceIssueRequest.Line(
                    line.getLineNo(),
                    item.code(),
                    item.name(),
                    masterData.uomName(item.baseUomId()).orElse(""),
                    line.getQuantity(),
                    line.getUnitPrice(),
                    line.getAmount(),
                    line.getVatCategory().name(),
                    line.getVatRate(),
                    line.getVatAmount()));
        }
        return new EInvoiceIssueRequest(
                invoice.requireId(),
                Objects.requireNonNull(invoice.getDocNo(), "docNo"),
                invoice.getDocDate(),
                new EInvoiceIssueRequest.Party(seller.name(), seller.taxCode(), null),
                new EInvoiceIssueRequest.Party(buyer.name(), buyer.taxCode(), buyer.address()),
                lines,
                invoice.getAmount(),
                invoice.getVatAmount(),
                invoice.getTotalAmount());
    }

    /** Pháp nhân bán hàng; hóa đơn GTGT bắt buộc có mã số thuế người bán. */
    private LegalEntityInfo seller(UUID orgUnitId) {
        LegalEntityInfo seller = masterData
                .legalEntityOf(orgUnitId)
                .orElseThrow(() -> new IllegalStateException("Không có đơn vị " + orgUnitId));
        if (seller.taxCode() == null) {
            throw invalid(List.of(new FieldViolation(
                    "orgUnitId",
                    "Pháp nhân " + seller.name() + " chưa có mã số thuế; khai mã số thuế ở cây tổ chức trước.")));
        }
        return seller;
    }

    private CustomerBillingInfo customer(UUID customerId) {
        return masterData
                .customerBilling(customerId)
                .orElseThrow(() -> new IllegalStateException("Không có khách hàng " + customerId));
    }

    private static InvoiceContent contentOf(SalesInvoice invoice) {
        return new InvoiceContent(
                invoice.getOrgUnitId(),
                invoice.getDocDate(),
                invoice.getCustomerId(),
                invoice.getDescription(),
                invoice.sortedLines().stream()
                        .map(line -> new LineInput(line.getDeliveryLineId(), line.getQuantity()))
                        .toList());
    }

    private static void requireDraft(SalesInvoice invoice) {
        if (invoice.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ sửa, xóa được hóa đơn bán còn nháp.");
        }
    }

    private static void requireFailed(SalesInvoice invoice) {
        if (invoice.getEinvoiceStatus() != EInvoiceStatus.FAILED) {
            throw new BusinessException(
                    SalesErrorCode.EINVOICE_INVALID_STATE, "Chỉ gửi lại được hóa đơn điện tử phát hành lỗi.");
        }
    }

    private SalesInvoice find(UUID id) {
        return invoices.findById(id).orElseThrow(() -> notFound(id));
    }

    private static SalesInvoice loaded(SalesInvoice invoice) {
        invoice.sortedLines();
        return invoice;
    }

    private static BusinessException invalid(List<FieldViolation> violations) {
        return new BusinessException(SalesErrorCode.INVOICE_INVALID, "Hóa đơn bán không hợp lệ.", violations);
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy hóa đơn bán " + id);
    }
}
