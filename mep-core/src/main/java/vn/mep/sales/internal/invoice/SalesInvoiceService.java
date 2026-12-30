package vn.mep.sales.internal.invoice;

import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.contracts.integration.EInvoiceIssueRequest;
import vn.mep.contracts.integration.EInvoiceReplaceRequest;
import vn.mep.contracts.integration.IntegrationJobTypes;
import vn.mep.masterdata.MasterDataApi;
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
import vn.mep.platform.kernel.IntegrationJobs;
import vn.mep.platform.kernel.OrgUnitDirectory;
import vn.mep.platform.kernel.StepUp;
import vn.mep.platform.kernel.TextSearch;
import vn.mep.sales.events.SalesInvoiceIssued;
import vn.mep.sales.internal.SalesErrorCode;
import vn.mep.sales.internal.SalesFilters;
import vn.mep.sales.internal.SalesReasons;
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
 *   <li>Hóa đơn đã phát hành không sửa, không đảo: sai thì dùng hàng trả lại, giảm giá, hoặc hóa đơn thay thế ({@link #replace}, luật ở
 *       {@link InvoiceReplacements}). Hóa đơn thay thế đi cùng đường trình, duyệt, phát hành nhưng không ghi số đã lập hóa đơn, vì hóa
 *       đơn cũ đã ghi phần đó.</li>
 *   <li>Bị từ chối phát hành dứt khoát thì hủy được ({@link #cancel}).</li>
 * </ul>
 */
@Service
public class SalesInvoiceService {

    static final String TOPIC = "sal.invoice";

    /** Số dòng tối đa của danh sách chờ hóa đơn. */
    static final int MAX_AWAITING = 200;

    private static final String READ = "sales.invoice:read";
    private static final String CREATE = "sales.invoice:create";
    private static final String APPROVE = "sales.invoice:approve";

    private final SalesInvoiceRepository invoices;
    private final DeliveryLineRepository deliveryLines;
    private final InvoiceableOrders orders;
    private final EInvoiceState einvoices;
    private final EInvoiceFailures failures;
    private final EInvoiceParties parties;
    private final IntegrationJobs jobs;
    private final DocumentLifecycle lifecycle;
    private final MasterDataApi masterData;
    private final OrgUnitDirectory orgUnits;
    private final PlatformApi platform;
    private final EntityManager entityManager;
    private final InvoiceReplacements replacements;
    private final IncomeLines incomeLines;
    private final StepUp stepUp;
    private final DataScopes scopes;
    private final Clock clock;

    SalesInvoiceService(
            SalesInvoiceRepository invoices,
            DeliveryLineRepository deliveryLines,
            InvoiceableOrders orders,
            EInvoiceState einvoices,
            EInvoiceFailures failures,
            EInvoiceParties parties,
            IntegrationJobs jobs,
            DocumentLifecycle lifecycle,
            MasterDataApi masterData,
            OrgUnitDirectory orgUnits,
            PlatformApi platform,
            EntityManager entityManager,
            InvoiceReplacements replacements,
            IncomeLines incomeLines,
            StepUp stepUp,
            DataScopes scopes,
            Clock clock) {
        this.invoices = invoices;
        this.deliveryLines = deliveryLines;
        this.orders = orders;
        this.einvoices = einvoices;
        this.failures = failures;
        this.parties = parties;
        this.jobs = jobs;
        this.lifecycle = lifecycle;
        this.masterData = masterData;
        this.orgUnits = orgUnits;
        this.platform = platform;
        this.entityManager = entityManager;
        this.replacements = replacements;
        this.incomeLines = incomeLines;
        this.stepUp = stepUp;
        this.scopes = scopes;
        this.clock = clock;
    }

    /** Một dòng hóa đơn: dòng giao hàng và số lượng theo đơn vị cơ sở. */
    public record LineInput(UUID deliveryLineId, BigDecimal quantity) {

        public LineInput {
            Objects.requireNonNull(deliveryLineId, "deliveryLineId");
            Objects.requireNonNull(quantity, "quantity");
        }
    }

    /** Nội dung hóa đơn khi lập hoặc sửa; chỉ danh sách dòng của {@code kind} được có phần tử. */
    public record InvoiceContent(
            InvoiceKind kind,
            UUID orgUnitId,
            LocalDate docDate,
            UUID customerId,
            String description,
            List<LineInput> lines,
            List<IncomeLines.Input> incomeLines) {

        /** Hóa đơn bán hàng. */
        public InvoiceContent(
                UUID orgUnitId, LocalDate docDate, UUID customerId, String description, List<LineInput> lines) {
            this(InvoiceKind.GOODS, orgUnitId, docDate, customerId, description, lines, List.of());
        }

        public InvoiceContent {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(customerId, "customerId");
            Objects.requireNonNull(description, "description");
            lines = List.copyOf(lines);
            incomeLines = List.copyOf(incomeLines);
        }
    }

    /** Điều kiện của danh sách; trống là không lọc. */
    public record Filter(
            @Nullable String q,
            @Nullable DocumentStatus status,
            @Nullable InvoiceKind kind,
            @Nullable EInvoiceStatus einvoiceStatus,
            @Nullable UUID customerId,
            @Nullable UUID orgUnitId,
            @Nullable UUID salesOrderId) {}

    @PreAuthorize("hasAuthority('sales.invoice:read')")
    @Transactional(readOnly = true)
    public Page<SalesInvoice> page(LocalDate from, LocalDate to, Filter filter, Pageable pageable) {
        Specification<SalesInvoice> inRange = SalesFilters.dated(from, to);
        UUID salesOrderId = filter.salesOrderId();
        Page<SalesInvoice> page = invoices.findAll(
                inRange.and(scopes.of(READ).in("orgUnitId"))
                        .and(TextSearch.equal("status", filter.status()))
                        .and(TextSearch.equal("kind", filter.kind()))
                        .and(TextSearch.equal("einvoiceStatus", filter.einvoiceStatus()))
                        .and(TextSearch.equal("customerId", filter.customerId()))
                        .and(TextSearch.equal("orgUnitId", filter.orgUnitId()))
                        .and(salesOrderId == null ? Specification.unrestricted() : ofOrder(salesOrderId))
                        .and(TextSearch.of(filter.q()).in("docNo", "einvoiceNo", "description")),
                pageable);
        showFailures(page.getContent());
        return page;
    }

    /** Hóa đơn có dòng của đơn bán, kể cả hóa đơn thay thế. */
    private static Specification<SalesInvoice> ofOrder(UUID salesOrderId) {
        return (root, query, cb) -> {
            Subquery<Integer> lines = Objects.requireNonNull(query).subquery(Integer.class);
            Root<SalesInvoiceLine> line = lines.from(SalesInvoiceLine.class);
            Root<DeliveryLine> delivery = lines.from(DeliveryLine.class);
            lines.select(cb.literal(1))
                    .where(
                            cb.equal(line.get("invoice"), root),
                            cb.equal(line.get("deliveryLineId"), delivery.get("id")),
                            cb.equal(delivery.get("salesOrderId"), salesOrderId));
            return cb.exists(lines);
        };
    }

    @PreAuthorize("hasAuthority('sales.invoice:read')")
    @Transactional(readOnly = true)
    public SalesInvoice get(UUID id) {
        return shown(readable(id));
    }

    /** Dòng giao hàng và dòng đơn bán của nó (đơn vị, đơn giá, loại thuế). */
    public record DeliveryRow(DeliveryLine line, InvoiceableOrders.OrderLine orderLine) {}

    /**
     * Dòng giao hàng chưa đảo: của một khách hàng thì chỉ dòng chưa lập hóa đơn hết (để chọn khi lập hóa đơn), của một đơn bán thì mọi
     * dòng. Nêu đúng một trong hai; {@code orgUnitId} chỉ đi cùng khách hàng. Phạm vi xét theo đơn vị của đơn bán, cũng là đơn vị của hóa
     * đơn.
     *
     * @throws BusinessException {@code INVALID_PARAMETER}
     */
    @PreAuthorize("hasAuthority('sales.invoice:read')")
    @Transactional(readOnly = true)
    public Page<DeliveryRow> deliveryLines(
            @Nullable UUID customerId, @Nullable UUID salesOrderId, @Nullable UUID orgUnitId, Pageable pageable) {
        DataScope scope = scopes.of(READ);
        Page<DeliveryLine> page;
        if (customerId != null && salesOrderId == null) {
            page = deliveryLines.findOpenByCustomer(
                    customerId, orgUnitId, scope.isAll(), SalesFilters.unitsOf(scope), pageable);
        } else if (customerId == null && salesOrderId != null && orgUnitId == null) {
            page = deliveryLines.findByOrder(salesOrderId, scope.isAll(), SalesFilters.unitsOf(scope), pageable);
        } else {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Tham số không hợp lệ.",
                    List.of(new FieldViolation(
                            "customerId", "Nêu khách hàng (kèm đơn vị, nếu cần) hoặc chỉ nêu đơn bán.")));
        }
        Map<UUID, InvoiceableOrders.OrderLine> orderLines = orders.lines(page.getContent().stream()
                .map(DeliveryLine::getSalesOrderLineId)
                .distinct()
                .toList());
        return page.map(line ->
                new DeliveryRow(line, Objects.requireNonNull(orderLines.get(line.getSalesOrderLineId()), "orderLine")));
    }

    /** Hàng đã giao chờ hóa đơn, gom theo khách hàng và đơn vị, chờ lâu nhất trước; lấy tối đa {@value #MAX_AWAITING} dòng. */
    public record AwaitingInvoices(List<DeliveryLineRepository.AwaitingInvoice> items, boolean more) {}

    @PreAuthorize("hasAuthority('sales.invoice:read')")
    @Transactional(readOnly = true)
    public AwaitingInvoices awaitingInvoices() {
        DataScope scope = scopes.of(READ);
        List<DeliveryLineRepository.AwaitingInvoice> found =
                deliveryLines.awaitingInvoices(scope.isAll(), SalesFilters.unitsOf(scope), Limit.of(MAX_AWAITING + 1));
        boolean more = found.size() > MAX_AWAITING;
        return new AwaitingInvoices(more ? found.subList(0, MAX_AWAITING) : found, more);
    }

    /** Tệp XML của hóa đơn điện tử đã phát hành, đúng từng byte. */
    @PreAuthorize("hasAuthority('sales.invoice:read')")
    @Transactional(readOnly = true)
    public byte[] einvoiceXml(UUID id) {
        readable(id);
        return einvoices
                .document(EInvoiceState.Owner.INVOICE, id)
                .orElseThrow(() ->
                        new BusinessException(CommonErrorCode.NOT_FOUND, "Hóa đơn chưa có tệp hóa đơn điện tử " + id));
    }

    /** @throws BusinessException {@code INVOICE_INVALID}, {@code INVOICE_QUANTITY_EXCEEDED} */
    @PreAuthorize("hasAuthority('sales.invoice:create')")
    @Transactional
    public SalesInvoice create(InvoiceContent content) {
        requireScope(CREATE, content.orgUnitId());
        SalesInvoice.Header header = header(content);
        SalesInvoice saved = invoices.saveAndFlush(new SalesInvoice(content.kind(), header, body(content)));
        platform.notifyChange(TOPIC, saved.requireId());
        return shown(saved);
    }

    /** @throws BusinessException {@code INVOICE_INVALID}, {@code INVOICE_QUANTITY_EXCEEDED}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('sales.invoice:create')")
    @Transactional
    public SalesInvoice update(UUID id, long expectedVersion, InvoiceContent content) {
        SalesInvoice invoice = invoices.findForLineEdit(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, invoice.getOrgUnitId());
        ETags.requireVersion(invoice, expectedVersion + 1);
        requireDraft(invoice);
        requireScope(CREATE, content.orgUnitId());
        requireKind(invoice, false);
        if (invoice.getKind() != content.kind()) {
            throw invalid(List.of(new FieldViolation("kind", "Loại hóa đơn không đổi được sau khi lập.")));
        }
        invoice.changeHeader(header(content));
        invoice.replaceLines(body(content));
        SalesInvoice saved = invoices.saveAndFlush(invoice);
        platform.notifyChange(TOPIC, id);
        return shown(saved);
    }

    @PreAuthorize("hasAuthority('sales.invoice:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        SalesInvoice invoice = writable(id, CREATE);
        ETags.requireVersion(invoice, expectedVersion);
        requireDraft(invoice);
        invoices.delete(invoice);
        invoices.flush();
        platform.notifyChange(TOPIC, id);
    }

    /**
     * Trình: kiểm lại và tính lại các dòng, và kiểm người bán đã có mã số thuế.
     *
     * @throws BusinessException {@code INVOICE_INVALID}, {@code INVOICE_QUANTITY_EXCEEDED}, {@code NOT_REPLACEABLE},
     *     {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('sales.invoice:create')")
    @Transactional
    public SalesInvoice submit(UUID id, @Nullable String comment) {
        SalesInvoice invoice = invoices.findForLineEdit(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, invoice.getOrgUnitId());
        loaded(invoice);
        requireDraft(invoice);
        UUID replaced = invoice.getReplacesId();
        if (replaced == null) {
            InvoiceContent content = contentOf(invoice);
            invoice.changeHeader(header(content));
            invoice.replaceLines(body(content));
        } else {
            SalesInvoice old = loaded(find(replaced));
            replacements.requireReplaceable(old, id);
            invoice.replaceLines(replacements.body(old, replacementContentOf(invoice)));
            replacements.requireComplete(invoice, old);
        }
        parties.seller(invoice.getOrgUnitId());
        lifecycle.submit(invoice, comment);
        SalesInvoice saved = invoices.saveAndFlush(invoice);
        platform.notifyChange(TOPIC, id);
        return shown(saved);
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
        SalesInvoice invoice = writable(id, APPROVE);
        ETags.requireVersion(invoice, expectedVersion);
        loaded(invoice);
        UUID replaced = invoice.getReplacesId();
        if (replaced != null) {
            return approveReplacement(invoice, loaded(find(replaced)), comment, exceptionReason);
        }
        // Hóa đơn thu nhập khác không có lần giao nào để khóa và cộng số.
        Map<UUID, DeliveryLine> locked = Map.of();
        if (invoice.getKind() == InvoiceKind.GOODS) {
            locked = lockDeliveries(invoice);
            lines(contentOf(invoice), locked);
        }
        DocumentStatus status = lifecycle.approve(invoice, comment, exceptionReason);
        SalesInvoice saved = invoices.saveAndFlush(invoice);
        if (status == DocumentStatus.APPROVED) {
            for (SalesInvoiceLine line : saved.sortedLines()) {
                Objects.requireNonNull(locked.get(line.getDeliveryLineId()), "delivery")
                        .invoice(line.getQuantity());
                orders.addInvoiced(line.getSalesOrderLineId(), line.getQuantity());
            }
            deliveryLines.flush();
            sendToIssue(saved);
        }
        platform.notifyChange(TOPIC, id);
        return shown(saved);
    }

    /** Duyệt một cấp của hóa đơn thay thế: đảo một chứng từ đã ghi sổ nên đòi đăng nhập hai lớp ở mọi cấp (TK-161). */
    private SalesInvoice approveReplacement(
            SalesInvoice invoice, SalesInvoice old, @Nullable String comment, @Nullable String exceptionReason) {
        stepUp.require();
        UUID id = invoice.requireId();
        replacements.requireReplaceable(old, id);
        replacements.requireComplete(invoice, old);
        DocumentStatus status = lifecycle.approve(invoice, comment, exceptionReason);
        SalesInvoice saved = invoices.saveAndFlush(invoice);
        if (status == DocumentStatus.APPROVED) {
            sendToIssue(saved);
        }
        platform.notifyChange(TOPIC, id);
        return shown(saved);
    }

    /** Tạo việc phát hành trong transaction duyệt cấp cuối và giữ bản chụp người mua. */
    private void sendToIssue(SalesInvoice invoice) {
        UUID id = invoice.requireId();
        EInvoiceIssueRequest content = issueRequest(invoice);
        String jobType = invoice.getReplacesId() == null
                ? IntegrationJobTypes.EINVOICE_ISSUE
                : IntegrationJobTypes.EINVOICE_REPLACE;
        UUID job = jobs.create(jobType, SalesInvoiceIssued.DOCUMENT_TYPE, id, payload(invoice, content));
        einvoices.pending(EInvoiceState.Owner.INVOICE, id, job, content.buyer());
        entityManager.refresh(invoice);
    }

    /**
     * Lập hóa đơn nháp thay thế hóa đơn đã phát hành có sai sót (ADR 0069): chép mọi dòng, sửa đơn giá và loại thuế theo {@code content}.
     * Khóa hóa đơn cũ, nên hóa đơn thay thế và chứng từ trả lại của cùng hóa đơn không lập được cùng lúc.
     *
     * @throws BusinessException {@code NOT_FOUND}, {@code NOT_REPLACEABLE}, {@code INVOICE_INVALID}, {@code VALIDATION}
     */
    @PreAuthorize("hasAuthority('sales.invoice:create')")
    @Transactional
    public SalesInvoice replace(UUID id, ReplacementInput input) {
        SalesInvoice old = loaded(invoices.findForUpdate(id).orElseThrow(() -> notFound(id)));
        requireScope(CREATE, old.getOrgUnitId());
        replacements.requireReplaceable(old, null);
        InvoiceReplacements.Content content = content(input);
        SalesInvoice saved = invoices.saveAndFlush(SalesInvoice.replacementOf(
                old,
                InvoiceReplacements.taxDateOf(old),
                replacementHeader(content, old),
                replacements.body(old, content)));
        platform.notifyChange(TOPIC, id);
        platform.notifyChange(TOPIC, saved.requireId());
        return shown(saved);
    }

    /** Sửa bản nháp của hóa đơn thay thế; dòng không nêu trở về như hóa đơn cũ. */
    @PreAuthorize("hasAuthority('sales.invoice:create')")
    @Transactional
    public SalesInvoice updateReplacement(UUID id, long expectedVersion, ReplacementInput input) {
        SalesInvoice invoice = invoices.findForLineEdit(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, invoice.getOrgUnitId());
        ETags.requireVersion(invoice, expectedVersion + 1);
        requireDraft(invoice);
        requireKind(invoice, true);
        SalesInvoice old = loaded(find(Objects.requireNonNull(invoice.getReplacesId(), "replacesId")));
        InvoiceReplacements.Content content = content(input);
        SalesInvoice.Body body = replacements.body(old, content);
        invoice.changeReplacement(replacementHeader(content, old));
        invoice.replaceLines(body);
        SalesInvoice saved = invoices.saveAndFlush(invoice);
        platform.notifyChange(TOPIC, id);
        return shown(saved);
    }

    /**
     * Hủy hóa đơn đã bị từ chối phát hành <b>dứt khoát</b> (ADR 0069): trả số đã lập hóa đơn về dòng giao hàng và dòng đơn bán, hóa đơn ở
     * lại {@code APPROVED} kèm dấu hủy. Khóa việc tích hợp trước, cùng thứ tự với {@link #reissue}: hai thao tác đồng thời thì một bên qua.
     *
     * @throws BusinessException {@code CONFLICT}, {@code NOT_CANCELLABLE}, {@code VALIDATION}
     */
    @PreAuthorize("hasAuthority('sales.invoice:approve')")
    @Transactional
    public SalesInvoice cancel(UUID id, long expectedVersion, @Nullable String reason) {
        String text = SalesReasons.require(reason);
        SalesInvoice invoice = loaded(writable(id, APPROVE));
        ETags.requireVersion(invoice, expectedVersion);
        EInvoiceState.requireCancellable(invoice.getEinvoiceStatus(), invoice.getCancelledAt());
        EInvoiceState.requireRejected(
                jobs.lockRejected(Objects.requireNonNull(invoice.getEinvoiceJobId(), "einvoiceJobId")));
        // Hóa đơn thay thế và hóa đơn thu nhập khác không ghi số đã lập hóa đơn nên không có gì để trả.
        boolean counted = invoice.getReplacesId() == null && invoice.getKind() == InvoiceKind.GOODS;
        Map<UUID, DeliveryLine> locked = counted ? lockDeliveries(invoice) : Map.of();
        entityManager.detach(invoice);
        invoice = loaded(invoices.findForUpdate(id).orElseThrow(() -> notFound(id)));
        ETags.requireVersion(invoice, expectedVersion);
        if (counted) {
            for (SalesInvoiceLine line : invoice.sortedLines()) {
                Objects.requireNonNull(locked.get(line.getDeliveryLineId()), "delivery")
                        .uninvoice(line.getQuantity());
                orders.addInvoiced(
                        line.getSalesOrderLineId(), line.getQuantity().negate());
            }
            deliveryLines.flush();
        }
        einvoices.cancelled(EInvoiceState.Owner.INVOICE, id, text);
        entityManager.refresh(invoice);
        platform.notifyChange(TOPIC, id);
        return shown(invoice);
    }

    @PreAuthorize("hasAuthority('sales.invoice:approve')")
    @Transactional
    public SalesInvoice returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        SalesInvoice invoice = writable(id, APPROVE);
        ETags.requireVersion(invoice, expectedVersion);
        lifecycle.returnToDraft(invoice, comment);
        SalesInvoice saved = invoices.saveAndFlush(invoice);
        platform.notifyChange(TOPIC, id);
        return shown(saved);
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
        SalesInvoice invoice = writable(id, APPROVE);
        ETags.requireVersion(invoice, expectedVersion);
        requireFailed(invoice);
        EInvoiceIssueRequest content = issueRequest(invoice);
        UUID previous = Objects.requireNonNull(invoice.getEinvoiceJobId(), "einvoiceJobId");
        UUID job = jobs.resend(previous, payload(invoice, content));
        UUID replaced = invoice.getReplacesId();
        if (replaced != null && !job.equals(previous)) {
            // Việc mới mang thông tin người mua hiện tại, nên kiểm lại như lúc duyệt.
            SalesInvoice old = loaded(find(replaced));
            replacements.requireReplaceable(old, id);
            replacements.requireComplete(loaded(invoice), old);
        }
        // Nạp lại dưới khóa bằng truy vấn mới (Hibernate không refresh kèm khóa được khi các dòng đã nạp).
        entityManager.detach(invoice);
        invoice = invoices.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(invoice, expectedVersion);
        requireFailed(invoice);
        // Gửi lại đúng việc cũ là gửi nội dung cũ, nên bản chụp người mua giữ nguyên.
        einvoices.pending(EInvoiceState.Owner.INVOICE, id, job, job.equals(previous) ? null : content.buyer());
        entityManager.refresh(invoice);
        platform.notifyChange(TOPIC, id);
        return shown(invoice);
    }

    @PreAuthorize("hasAuthority('sales.invoice:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(readable(id));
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

    /** Kiểm và dựng các dòng của bản nháp theo loại hóa đơn. */
    private SalesInvoice.Body body(InvoiceContent content) {
        if (content.kind() == InvoiceKind.GOODS) {
            if (!content.incomeLines().isEmpty()) {
                throw invalid(List.of(new FieldViolation("incomeLines", "Hóa đơn bán hàng không có dòng ghi tay.")));
            }
            return SalesInvoice.Body.goods(lines(content, Map.of()));
        }
        if (!content.lines().isEmpty()) {
            throw invalid(List.of(new FieldViolation("lines", "Hóa đơn thu nhập khác không có dòng giao hàng.")));
        }
        return SalesInvoice.Body.income(incomeLines.build(content.incomeLines(), content.docDate()));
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
                    order.unitPrice(),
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
        int termDays = parties.customer(content.customerId()).paymentTermDays();
        return new SalesInvoice.Header(
                content.orgUnitId(), content.docDate(), content.customerId(), termDays, content.description());
    }

    /** Nội dung của việc: hóa đơn thường là chính nội dung hóa đơn, hóa đơn thay thế kèm hóa đơn cũ và văn bản thỏa thuận. */
    private Object payload(SalesInvoice invoice, EInvoiceIssueRequest content) {
        UUID replaced = invoice.getReplacesId();
        if (replaced == null) {
            return content;
        }
        SalesInvoice old = find(replaced);
        return new EInvoiceReplaceRequest(
                content,
                old.issuedEInvoice(),
                Objects.requireNonNull(invoice.getReplacementReason(), "replacementReason"),
                invoice.getAgreementNo(),
                invoice.getAgreementDate());
    }

    /** Nội dung hóa đơn gửi phát hành: tự đủ, gateway không đọc ngược dữ liệu của lõi. */
    private EInvoiceIssueRequest issueRequest(SalesInvoice invoice) {
        List<EInvoiceIssueRequest.Line> lines = new ArrayList<>();
        for (SalesInvoiceLine line : invoice.sortedLines()) {
            EInvoiceParties.Item item = parties.item(line.getItemId());
            lines.add(new EInvoiceIssueRequest.Line(
                    line.getLineNo(),
                    item.code(),
                    item.name(),
                    item.unit(),
                    line.getQuantity(),
                    line.getUnitPrice(),
                    line.getAmount(),
                    line.getVatCategory().name(),
                    line.getVatRate(),
                    line.getVatAmount()));
        }
        for (InvoiceIncomeLine line : invoice.sortedIncomeLines()) {
            lines.add(new EInvoiceIssueRequest.Line(
                    line.getLineNo(),
                    null,
                    line.getDescription(),
                    line.getUnit(),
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
                parties.seller(invoice.getOrgUnitId()),
                parties.buyer(invoice.getCustomerId()),
                lines,
                invoice.getAmount(),
                invoice.getVatAmount(),
                invoice.getTotalAmount());
    }

    private static List<IncomeLines.Input> inputs(SalesInvoice invoice) {
        return invoice.sortedIncomeLines().stream().map(IncomeLines.Input::of).toList();
    }

    private static InvoiceContent contentOf(SalesInvoice invoice) {
        return new InvoiceContent(
                invoice.getKind(),
                invoice.getOrgUnitId(),
                invoice.getDocDate(),
                invoice.getCustomerId(),
                invoice.getDescription(),
                invoice.sortedLines().stream()
                        .map(line -> new LineInput(line.getDeliveryLineId(), line.getQuantity()))
                        .toList(),
                inputs(invoice));
    }

    /** Nội dung người lập nhập cho hóa đơn thay thế; ngày trống là hôm nay. */
    public record ReplacementInput(
            @Nullable LocalDate docDate,
            @Nullable String description,
            @Nullable String reason,
            @Nullable String agreementNo,
            @Nullable LocalDate agreementDate,
            List<InvoiceReplacements.LineChange> lines,
            @Nullable List<IncomeLines.Input> incomeLines) {

        public ReplacementInput {
            lines = List.copyOf(lines);
            incomeLines = incomeLines == null ? null : List.copyOf(incomeLines);
        }
    }

    private InvoiceReplacements.Content content(ReplacementInput input) {
        LocalDate docDate = input.docDate();
        String agreementNo = input.agreementNo();
        if ((agreementNo == null) != (input.agreementDate() == null)) {
            throw invalid(List.of(new FieldViolation(
                    "agreementDate", "Nhập cả số và ngày văn bản thỏa thuận, hoặc để trống cả hai.")));
        }
        return new InvoiceReplacements.Content(
                docDate == null ? LocalDate.now(clock) : docDate,
                input.description(),
                SalesReasons.require(input.reason()),
                agreementNo,
                input.agreementDate(),
                input.lines(),
                input.incomeLines());
    }

    private static SalesInvoice.ReplacementHeader replacementHeader(
            InvoiceReplacements.Content content, SalesInvoice old) {
        return new SalesInvoice.ReplacementHeader(
                content.docDate(),
                Objects.requireNonNullElse(content.description(), old.getDescription()),
                content.reason(),
                content.agreementNo(),
                content.agreementDate());
    }

    private static InvoiceReplacements.Content replacementContentOf(SalesInvoice invoice) {
        return new InvoiceReplacements.Content(
                invoice.getDocDate(),
                invoice.getDescription(),
                Objects.requireNonNull(invoice.getReplacementReason(), "replacementReason"),
                invoice.getAgreementNo(),
                invoice.getAgreementDate(),
                invoice.sortedLines().stream()
                        .map(line -> new InvoiceReplacements.LineChange(
                                line.getDeliveryLineId(), line.getUnitPrice(), line.getVatCategory()))
                        .toList(),
                invoice.getKind() == InvoiceKind.GOODS ? null : inputs(invoice));
    }

    /** Hóa đơn thường và hóa đơn thay thế sửa bằng hai đường khác nhau vì nội dung sửa được khác nhau. */
    private static void requireKind(SalesInvoice invoice, boolean replacement) {
        if ((invoice.getReplacesId() != null) != replacement) {
            throw invalid(List.of(new FieldViolation(
                    "lines",
                    replacement
                            ? "Đây là hóa đơn thường, không phải hóa đơn thay thế."
                            : "Hóa đơn thay thế sửa qua đường sửa hóa đơn thay thế.")));
        }
    }

    private static void requireDraft(SalesInvoice invoice) {
        if (invoice.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ sửa, xóa được hóa đơn bán còn nháp.");
        }
    }

    private static void requireFailed(SalesInvoice invoice) {
        if (invoice.getEinvoiceStatus() != EInvoiceStatus.FAILED || invoice.getCancelledAt() != null) {
            throw new BusinessException(
                    SalesErrorCode.EINVOICE_INVALID_STATE, "Chỉ gửi lại được hóa đơn điện tử phát hành lỗi, chưa hủy.");
        }
    }

    private SalesInvoice find(UUID id) {
        return invoices.findById(id).orElseThrow(() -> notFound(id));
    }

    /** Để xem: ngoài phạm vi của quyền xem thì như không có (ADR 0074). */
    private SalesInvoice readable(UUID id) {
        return invoices.findById(id)
                .filter(invoice -> scopes.of(READ).contains(invoice.getOrgUnitId()))
                .orElseThrow(() -> notFound(id));
    }

    /** Để ghi: ngoài phạm vi của {@code permission} thì 403. */
    private SalesInvoice writable(UUID id, String permission) {
        SalesInvoice invoice = find(id);
        requireScope(permission, invoice.getOrgUnitId());
        return invoice;
    }

    private void requireScope(String permission, UUID orgUnitId) {
        scopes.requireWriteScope(permission, orgUnitId, "hóa đơn bán");
    }

    /** Nạp đủ phần màn hình cần ngoài các cột của hóa đơn: lần giao của từng dòng, và vì sao phát hành lỗi. */
    private SalesInvoice shown(SalesInvoice invoice) {
        loaded(invoice);
        Set<UUID> ids = invoice.sortedLines().stream()
                .map(SalesInvoiceLine::getDeliveryLineId)
                .collect(Collectors.toSet());
        if (!ids.isEmpty()) {
            Map<UUID, DeliveryLineRepository.Origin> origins = new HashMap<>();
            deliveryLines.origins(ids).forEach(origin -> origins.put(origin.getId(), origin));
            invoice.showDeliveries(origins);
        }
        showFailures(List.of(invoice));
        return invoice;
    }

    private void showFailures(List<SalesInvoice> shown) {
        Map<UUID, EInvoiceFailure> found = failures.of(shown.stream()
                .filter(invoice -> invoice.getEinvoiceStatus() == EInvoiceStatus.FAILED)
                .map(invoice -> Objects.requireNonNull(invoice.getEinvoiceJobId(), "einvoiceJobId"))
                .toList());
        shown.forEach(invoice -> {
            UUID job = invoice.getEinvoiceJobId();
            invoice.showFailure(job == null ? null : found.get(job));
        });
    }

    private static SalesInvoice loaded(SalesInvoice invoice) {
        invoice.sortedLines();
        invoice.sortedIncomeLines();
        return invoice;
    }

    private static BusinessException invalid(List<FieldViolation> violations) {
        return new BusinessException(SalesErrorCode.INVOICE_INVALID, "Hóa đơn bán không hợp lệ.", violations);
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy hóa đơn bán " + id);
    }
}
