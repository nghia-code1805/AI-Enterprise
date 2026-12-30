package vn.mep.sales.internal.returns;

import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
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
import vn.mep.contracts.integration.EInvoiceAdjustRequest;
import vn.mep.contracts.integration.IntegrationJobTypes;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.WarehouseType;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DataScopes;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.IntegrationJobs;
import vn.mep.platform.kernel.TextSearch;
import vn.mep.sales.events.SalesReturned;
import vn.mep.sales.internal.SalesErrorCode;
import vn.mep.sales.internal.SalesFilters;
import vn.mep.sales.internal.SalesReasons;
import vn.mep.sales.internal.delivery.DeliveryLine;
import vn.mep.sales.internal.invoice.EInvoiceFailure;
import vn.mep.sales.internal.invoice.EInvoiceFailures;
import vn.mep.sales.internal.invoice.EInvoiceParties;
import vn.mep.sales.internal.invoice.EInvoiceState;
import vn.mep.sales.internal.invoice.EInvoiceStatus;
import vn.mep.sales.internal.invoice.InvoiceKind;
import vn.mep.sales.internal.invoice.IssuedInvoices;
import vn.mep.sales.internal.invoice.SalesInvoice;
import vn.mep.sales.internal.invoice.SalesInvoiceLine;
import vn.mep.sales.internal.returns.ReturnBalances.InvoiceLine;

/**
 * Hàng bán bị trả lại và giảm giá sau bán (thiết kế GĐ 2 mục 6.6, ADR 0048 và 0049): lập, sửa, xóa nháp, trình
 * ({@code sales.return:create}), duyệt, trả về và gửi lại hóa đơn điều chỉnh ({@code :approve}), xem ({@code :read}).
 * <ul>
 *   <li>Của đúng một hóa đơn đã phát hành; mỗi dòng một dòng hóa đơn. Số tiền trả lại do hệ thống tính từ phần còn lại của dòng hóa đơn
 *       (sau các lần trả, giảm đã duyệt), thuế theo thuế suất gốc.</li>
 *   <li>Mỗi lần duyệt khóa hóa đơn gốc rồi tính lại: vượt phần còn lại thì {@code RETURN_EXCEEDS_INVOICE}, số tiền đã đổi thì
 *       {@code RETURN_STALE}.</li>
 *   <li>Duyệt đủ cấp: tạo việc phát hành hóa đơn điều chỉnh cùng transaction; SAL-RET phát khi đã phát hành
 *       ({@link EInvoiceAdjustHandler}). Hàng về kho bằng phiếu nhập lập từ chứng từ ({@link SalesReturnStockSource}).</li>
 * </ul>
 */
@Service
public class SalesReturnService {

    static final String TOPIC = "sal.sales_return";

    private static final String NO_INVOICE = "Không có hóa đơn này, hoặc hóa đơn chưa phát hành.";

    private static final String READ = "sales.return:read";
    private static final String CREATE = "sales.return:create";
    private static final String APPROVE = "sales.return:approve";

    private final SalesReturnRepository returns;
    private final ReturnBalances balances;
    private final IssuedInvoices invoices;
    private final EInvoiceState einvoices;
    private final EInvoiceFailures failures;
    private final EInvoiceParties parties;
    private final IntegrationJobs jobs;
    private final DocumentLifecycle lifecycle;
    private final MasterDataApi masterData;
    private final DataScopes scopes;
    private final PlatformApi platform;
    private final EntityManager entityManager;

    SalesReturnService(
            SalesReturnRepository returns,
            ReturnBalances balances,
            IssuedInvoices invoices,
            EInvoiceState einvoices,
            EInvoiceFailures failures,
            EInvoiceParties parties,
            IntegrationJobs jobs,
            DocumentLifecycle lifecycle,
            MasterDataApi masterData,
            DataScopes scopes,
            PlatformApi platform,
            EntityManager entityManager) {
        this.returns = returns;
        this.balances = balances;
        this.invoices = invoices;
        this.einvoices = einvoices;
        this.failures = failures;
        this.parties = parties;
        this.jobs = jobs;
        this.lifecycle = lifecycle;
        this.masterData = masterData;
        this.scopes = scopes;
        this.platform = platform;
        this.entityManager = entityManager;
    }

    /** Một dòng: {@code quantity} (đơn vị cơ sở) khi trả lại hàng, {@code amount} (VND trước thuế) khi giảm giá. */
    public record LineInput(
            UUID invoiceLineId,
            @Nullable BigDecimal quantity,
            @Nullable BigDecimal amount) {

        public LineInput {
            Objects.requireNonNull(invoiceLineId, "invoiceLineId");
        }
    }

    /** Nội dung chứng từ; {@code warehouseId} chỉ khi trả lại hàng. */
    public record ReturnContent(LocalDate docDate, @Nullable UUID warehouseId, String reason, List<LineInput> lines) {

        public ReturnContent {
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(reason, "reason");
            lines = List.copyOf(lines);
        }
    }

    /** Dòng hóa đơn còn trả lại hoặc giảm giá được. */
    public record ReturnableLine(
            UUID invoiceLineId,
            int lineNo,
            UUID itemId,
            BigDecimal remainingQuantity,
            BigDecimal remainingAmount,
            BigDecimal remainingVat) {}

    /** Điều kiện của danh sách; trống là không lọc. */
    public record Filter(
            @Nullable String q,
            @Nullable DocumentStatus status,
            @Nullable SalesReturnKind kind,
            @Nullable EInvoiceStatus einvoiceStatus,
            @Nullable UUID customerId,
            @Nullable UUID orgUnitId,
            @Nullable UUID invoiceId,
            @Nullable UUID salesOrderId) {}

    @PreAuthorize("hasAuthority('sales.return:read')")
    @Transactional(readOnly = true)
    public Page<SalesReturn> page(LocalDate from, LocalDate to, Filter filter, Pageable pageable) {
        Specification<SalesReturn> inRange = SalesFilters.dated(from, to);
        UUID salesOrderId = filter.salesOrderId();
        Page<SalesReturn> page = returns.findAll(
                inRange.and(scopes.of(READ).in("orgUnitId"))
                        .and(TextSearch.equal("status", filter.status()))
                        .and(TextSearch.equal("kind", filter.kind()))
                        .and(TextSearch.equal("einvoiceStatus", filter.einvoiceStatus()))
                        .and(TextSearch.equal("customerId", filter.customerId()))
                        .and(TextSearch.equal("orgUnitId", filter.orgUnitId()))
                        .and(TextSearch.equal("invoiceId", filter.invoiceId()))
                        .and(salesOrderId == null ? Specification.unrestricted() : ofOrder(salesOrderId))
                        .and(TextSearch.of(filter.q()).in("docNo", "einvoiceNo", "reason")),
                pageable);
        showFailures(page.getContent());
        return page;
    }

    /** Chứng từ có dòng trả lại, giảm giá cho hàng của đơn bán. */
    private static Specification<SalesReturn> ofOrder(UUID salesOrderId) {
        return (root, query, cb) -> {
            Subquery<Integer> lines = Objects.requireNonNull(query).subquery(Integer.class);
            Root<SalesReturnLine> line = lines.from(SalesReturnLine.class);
            Root<SalesInvoiceLine> invoiceLine = lines.from(SalesInvoiceLine.class);
            Root<DeliveryLine> delivery = lines.from(DeliveryLine.class);
            lines.select(cb.literal(1))
                    .where(
                            cb.equal(line.get("salesReturn"), root),
                            cb.equal(line.get("invoiceLineId"), invoiceLine.get("id")),
                            cb.equal(invoiceLine.get("deliveryLineId"), delivery.get("id")),
                            cb.equal(delivery.get("salesOrderId"), salesOrderId));
            return cb.exists(lines);
        };
    }

    @PreAuthorize("hasAuthority('sales.return:read')")
    @Transactional(readOnly = true)
    public SalesReturn get(UUID id) {
        return shown(readable(id));
    }

    /** Phần còn trả lại hoặc giảm giá được của từng dòng hóa đơn đã phát hành. */
    @PreAuthorize("hasAuthority('sales.return:read')")
    @Transactional(readOnly = true)
    public List<ReturnableLine> returnableLines(UUID invoiceId) {
        if (!scopes.of(READ).contains(invoice(invoiceId).getOrgUnitId())) {
            throw invalidInvoice(NO_INVOICE);
        }
        requireNotReplaced(invoiceId);
        return balances.invoiceLines(invoiceId, null).stream()
                .map(line -> new ReturnableLine(
                        line.id(),
                        line.lineNo(),
                        line.itemId(),
                        line.remainingQuantity(),
                        line.remainingAmount(),
                        line.remainingVat()))
                .toList();
    }

    /** Tệp XML của hóa đơn điều chỉnh đã phát hành. */
    @PreAuthorize("hasAuthority('sales.return:read')")
    @Transactional(readOnly = true)
    public byte[] einvoiceXml(UUID id) {
        readable(id);
        return einvoices
                .document(EInvoiceState.Owner.SALES_RETURN, id)
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Chứng từ chưa có tệp hóa đơn điều chỉnh " + id));
    }

    /** @throws BusinessException {@code RETURN_INVALID}, {@code RETURN_EXCEEDS_INVOICE} */
    @PreAuthorize("hasAuthority('sales.return:create')")
    @Transactional
    public SalesReturn create(SalesReturnKind kind, UUID invoiceId, ReturnContent content) {
        SalesInvoice invoice = invoice(invoiceId);
        requireScope(CREATE, invoice.getOrgUnitId());
        invoices.lock(invoiceId);
        requireNotReplaced(invoiceId);
        List<SalesReturnLine.Content> lines = lines(kind, invoiceId, null, content);
        SalesReturn saved = returns.saveAndFlush(new SalesReturn(
                new SalesReturn.Origin(kind, invoiceId, invoice.getOrgUnitId(), invoice.getCustomerId()),
                content.docDate(),
                content.warehouseId(),
                content.reason(),
                lines));
        platform.notifyChange(TOPIC, saved.requireId());
        return shown(saved);
    }

    /** @throws BusinessException {@code RETURN_INVALID}, {@code RETURN_EXCEEDS_INVOICE}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('sales.return:create')")
    @Transactional
    public SalesReturn update(UUID id, long expectedVersion, ReturnContent content) {
        SalesReturn salesReturn = returns.findForLineEdit(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, salesReturn.getOrgUnitId());
        ETags.requireVersion(salesReturn, expectedVersion + 1);
        requireDraft(salesReturn);
        List<SalesReturnLine.Content> lines = lines(salesReturn.getKind(), salesReturn.getInvoiceId(), id, content);
        salesReturn.changeHeader(content.docDate(), content.warehouseId(), content.reason());
        salesReturn.replaceLines(lines);
        SalesReturn saved = returns.saveAndFlush(salesReturn);
        platform.notifyChange(TOPIC, id);
        return shown(saved);
    }

    @PreAuthorize("hasAuthority('sales.return:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        SalesReturn salesReturn = writable(id, CREATE);
        ETags.requireVersion(salesReturn, expectedVersion);
        requireDraft(salesReturn);
        returns.delete(salesReturn);
        returns.flush();
        platform.notifyChange(TOPIC, id);
    }

    /** Trình: tính lại số tiền theo phần còn lại hiện tại của hóa đơn gốc. */
    @PreAuthorize("hasAuthority('sales.return:create')")
    @Transactional
    public SalesReturn submit(UUID id, @Nullable String comment) {
        SalesReturn salesReturn = returns.findForLineEdit(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, salesReturn.getOrgUnitId());
        loaded(salesReturn);
        requireDraft(salesReturn);
        salesReturn.replaceLines(lines(salesReturn.getKind(), salesReturn.getInvoiceId(), id, contentOf(salesReturn)));
        parties.seller(salesReturn.getOrgUnitId());
        lifecycle.submit(salesReturn, comment);
        SalesReturn saved = returns.saveAndFlush(salesReturn);
        platform.notifyChange(TOPIC, id);
        return shown(saved);
    }

    /**
     * Duyệt một cấp; duyệt đủ cấp thì gửi phát hành hóa đơn điều chỉnh.
     *
     * @throws BusinessException {@code CONFLICT}, {@code RETURN_INVALID}, {@code RETURN_EXCEEDS_INVOICE}, {@code RETURN_STALE}, lỗi
     *     của khung chứng từ
     */
    @PreAuthorize("hasAuthority('sales.return:approve')")
    @Transactional
    public SalesReturn approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        SalesReturn salesReturn = writable(id, APPROVE);
        ETags.requireVersion(salesReturn, expectedVersion);
        loaded(salesReturn);
        invoices.lock(salesReturn.getInvoiceId());
        requireCurrent(
                salesReturn, lines(salesReturn.getKind(), salesReturn.getInvoiceId(), id, contentOf(salesReturn)));
        DocumentStatus status = lifecycle.approve(salesReturn, comment, exceptionReason);
        SalesReturn saved = returns.saveAndFlush(salesReturn);
        if (status == DocumentStatus.APPROVED) {
            EInvoiceAdjustRequest request = payload(saved);
            UUID job = jobs.create(IntegrationJobTypes.EINVOICE_ADJUST, SalesReturned.DOCUMENT_TYPE, id, request);
            einvoices.pending(EInvoiceState.Owner.SALES_RETURN, id, job, request.buyer());
            entityManager.refresh(saved);
        }
        platform.notifyChange(TOPIC, id);
        return shown(saved);
    }

    @PreAuthorize("hasAuthority('sales.return:approve')")
    @Transactional
    public SalesReturn returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        SalesReturn salesReturn = writable(id, APPROVE);
        ETags.requireVersion(salesReturn, expectedVersion);
        lifecycle.returnToDraft(salesReturn, comment);
        SalesReturn saved = returns.saveAndFlush(salesReturn);
        platform.notifyChange(TOPIC, id);
        return shown(saved);
    }

    /**
     * Gửi lại hóa đơn điều chỉnh phát hành lỗi; cùng quy tắc và thứ tự khóa với hóa đơn bán (việc trước, chứng từ sau).
     *
     * @throws BusinessException {@code CONFLICT}, {@code EINVOICE_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('sales.return:approve')")
    @Transactional
    public SalesReturn reissue(UUID id, long expectedVersion) {
        SalesReturn salesReturn = writable(id, APPROVE);
        ETags.requireVersion(salesReturn, expectedVersion);
        requireFailed(salesReturn);
        EInvoiceAdjustRequest request = payload(salesReturn);
        UUID previous = Objects.requireNonNull(salesReturn.getEinvoiceJobId(), "einvoiceJobId");
        UUID job = jobs.resend(previous, request);
        entityManager.detach(salesReturn);
        SalesReturn locked = returns.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(locked, expectedVersion);
        requireFailed(locked);
        einvoices.pending(EInvoiceState.Owner.SALES_RETURN, id, job, job.equals(previous) ? null : request.buyer());
        entityManager.refresh(locked);
        platform.notifyChange(TOPIC, id);
        return shown(locked);
    }

    /**
     * Hủy chứng từ đã bị từ chối phát hành hóa đơn điều chỉnh dứt khoát (ADR 0069); hàng đã về kho thì đảo phiếu nhập trước. Cùng thứ tự
     * khóa với {@link #reissue}.
     *
     * @throws BusinessException {@code CONFLICT}, {@code NOT_CANCELLABLE}, {@code VALIDATION}
     */
    @PreAuthorize("hasAuthority('sales.return:approve')")
    @Transactional
    public SalesReturn cancel(UUID id, long expectedVersion, @Nullable String reason) {
        String text = SalesReasons.require(reason);
        SalesReturn salesReturn = writable(id, APPROVE);
        ETags.requireVersion(salesReturn, expectedVersion);
        EInvoiceState.requireCancellable(salesReturn.getEinvoiceStatus(), salesReturn.getCancelledAt());
        EInvoiceState.requireRejected(
                jobs.lockRejected(Objects.requireNonNull(salesReturn.getEinvoiceJobId(), "einvoiceJobId")));
        entityManager.detach(salesReturn);
        SalesReturn locked = returns.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(locked, expectedVersion);
        if (balances.hasReceipts(id)) {
            throw new BusinessException(
                    SalesErrorCode.NOT_CANCELLABLE, "Hàng trả lại đã về kho; đảo phiếu nhập kho trước khi hủy.");
        }
        einvoices.cancelled(EInvoiceState.Owner.SALES_RETURN, id, text);
        entityManager.refresh(locked);
        platform.notifyChange(TOPIC, id);
        return shown(locked);
    }

    @PreAuthorize("hasAuthority('sales.return:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(readable(id));
    }

    /** Kiểm nội dung và tính số tiền từng dòng theo phần còn lại của hóa đơn gốc. */
    private List<SalesReturnLine.Content> lines(
            SalesReturnKind kind, UUID invoiceId, @Nullable UUID self, ReturnContent content) {
        List<FieldViolation> violations = new ArrayList<>();
        List<FieldViolation> exceeded = new ArrayList<>();
        checkWarehouse(kind, content.warehouseId(), violations);
        if (content.lines().isEmpty()) {
            violations.add(new FieldViolation("lines", "Chứng từ cần ít nhất một dòng."));
        }
        Map<UUID, InvoiceLine> invoiceLines = new HashMap<>();
        for (InvoiceLine line : balances.invoiceLines(invoiceId, self)) {
            invoiceLines.put(line.id(), line);
        }
        Set<UUID> seen = new HashSet<>();
        List<SalesReturnLine.Content> lines = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (int i = 0; i < content.lines().size(); i++) {
            LineInput input = content.lines().get(i);
            String path = "lines[" + i + "].";
            InvoiceLine line = invoiceLines.get(input.invoiceLineId());
            if (line == null || !seen.add(input.invoiceLineId())) {
                violations.add(new FieldViolation(
                        path + "invoiceLineId", "Không phải dòng của hóa đơn gốc, hoặc đã có ở dòng khác."));
                continue;
            }
            SalesReturnLine.Content computed = kind == SalesReturnKind.RETURN
                    ? returned(line, input, path, violations, exceeded)
                    : reduced(line, input, path, violations, exceeded);
            if (computed != null) {
                lines.add(computed);
                total = total.add(computed.amount()).add(computed.vatAmount());
            }
        }
        if (violations.isEmpty() && exceeded.isEmpty() && total.signum() == 0) {
            violations.add(new FieldViolation("lines", "Tổng giảm phải lớn hơn 0."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(SalesErrorCode.RETURN_INVALID, "Chứng từ trả lại không hợp lệ.", violations);
        }
        if (!exceeded.isEmpty()) {
            throw new BusinessException(
                    SalesErrorCode.RETURN_EXCEEDS_INVOICE, "Vượt phần còn lại của hóa đơn gốc.", exceeded);
        }
        return lines;
    }

    private static SalesReturnLine.@Nullable Content returned(
            InvoiceLine line,
            LineInput input,
            String path,
            List<FieldViolation> violations,
            List<FieldViolation> exceeded) {
        BigDecimal quantity = input.quantity();
        if (quantity == null
                || quantity.signum() <= 0
                || quantity.stripTrailingZeros().scale() > Amounts.QUANTITY_SCALE
                || input.amount() != null) {
            violations.add(new FieldViolation(
                    path + "quantity",
                    "Trả lại hàng: nhập số lượng lớn hơn 0, tối đa bốn chữ số lẻ; số tiền do hệ thống tính."));
            return null;
        }
        if (quantity.compareTo(line.remainingQuantity()) > 0) {
            exceeded.add(new FieldViolation(
                    path + "quantity",
                    "Hóa đơn chỉ còn "
                            + line.remainingQuantity().stripTrailingZeros().toPlainString()
                            + " (đơn vị cơ sở) chưa trả."));
            return null;
        }
        return line.returned(quantity);
    }

    private static SalesReturnLine.@Nullable Content reduced(
            InvoiceLine line,
            LineInput input,
            String path,
            List<FieldViolation> violations,
            List<FieldViolation> exceeded) {
        BigDecimal amount = input.amount();
        if (amount == null
                || amount.signum() <= 0
                || amount.stripTrailingZeros().scale() > Amounts.VND_SCALE
                || input.quantity() != null) {
            violations.add(new FieldViolation(
                    path + "amount", "Giảm giá: nhập số tiền VND nguyên lớn hơn 0, không nhập số lượng."));
            return null;
        }
        if (amount.compareTo(line.remainingAmount()) > 0) {
            exceeded.add(new FieldViolation(
                    path + "amount",
                    "Dòng hóa đơn chỉ còn " + line.remainingAmount().toPlainString() + " đồng trước thuế."));
            return null;
        }
        return line.reduced(amount);
    }

    private void checkWarehouse(SalesReturnKind kind, @Nullable UUID warehouseId, List<FieldViolation> violations) {
        if (kind == SalesReturnKind.ALLOWANCE) {
            if (warehouseId != null) {
                violations.add(new FieldViolation("warehouseId", "Giảm giá không có hàng về kho."));
            }
            return;
        }
        boolean usable = warehouseId != null
                && masterData
                        .warehouse(warehouseId)
                        .filter(warehouse -> warehouse.active() && warehouse.type() != WarehouseType.CONSIGNMENT)
                        .isPresent();
        if (!usable) {
            violations.add(
                    new FieldViolation("warehouseId", "Chọn kho nhận hàng đang dùng, không phải kho hàng gửi bán."));
        }
    }

    /** Số tiền của chứng từ phải bằng số tính lại dưới khóa hóa đơn. */
    private static void requireCurrent(SalesReturn salesReturn, List<SalesReturnLine.Content> recomputed) {
        List<SalesReturnLine> current = salesReturn.sortedLines();
        for (int i = 0; i < current.size(); i++) {
            if (current.get(i).getAmount().compareTo(recomputed.get(i).amount()) != 0
                    || current.get(i).getVatAmount().compareTo(recomputed.get(i).vatAmount()) != 0) {
                throw new BusinessException(
                        SalesErrorCode.RETURN_STALE,
                        "Phần còn lại của hóa đơn gốc vừa đổi vì một chứng từ khác được duyệt. Trả chứng từ về nháp rồi trình"
                                + " lại.");
            }
        }
    }

    private EInvoiceAdjustRequest payload(SalesReturn salesReturn) {
        SalesInvoice invoice = invoice(salesReturn.getInvoiceId());
        Map<UUID, String> categories = new HashMap<>();
        invoice.sortedLines()
                .forEach(line ->
                        categories.put(line.requireId(), line.getVatCategory().name()));
        List<EInvoiceAdjustRequest.Line> lines = new ArrayList<>();
        for (SalesReturnLine line : salesReturn.sortedLines()) {
            EInvoiceParties.Item item = parties.item(line.getItemId());
            lines.add(new EInvoiceAdjustRequest.Line(
                    line.getLineNo(),
                    item.code(),
                    item.name(),
                    item.unit(),
                    line.getQuantity(),
                    line.getAmount(),
                    Objects.requireNonNull(categories.get(line.getInvoiceLineId()), "vatCategory"),
                    line.getVatRate(),
                    line.getVatAmount()));
        }
        return new EInvoiceAdjustRequest(
                salesReturn.requireId(),
                Objects.requireNonNull(salesReturn.getDocNo(), "docNo"),
                salesReturn.getDocDate(),
                salesReturn.getReason(),
                invoice.issuedEInvoice(),
                parties.seller(salesReturn.getOrgUnitId()),
                parties.buyerOf(invoice),
                lines,
                salesReturn.getAmount(),
                salesReturn.getVatAmount(),
                salesReturn.getTotalAmount());
    }

    private SalesInvoice invoice(UUID invoiceId) {
        SalesInvoice invoice = invoices.find(invoiceId).orElseThrow(() -> invalidInvoice(NO_INVOICE));
        if (invoice.getKind() != InvoiceKind.GOODS) {
            throw invalidInvoice(
                    "Hóa đơn thu nhập khác không trả lại hay giảm giá được; sai thì lập hóa đơn thay thế.");
        }
        return invoice;
    }

    private static BusinessException invalidInvoice(String message) {
        return new BusinessException(
                SalesErrorCode.RETURN_INVALID,
                "Chứng từ trả lại không hợp lệ.",
                List.of(new FieldViolation("invoiceId", message)));
    }

    /** Hóa đơn đang được thay thế, kể cả bản nháp, thì không trả lại hàng trên nó (TK-164). */
    private void requireNotReplaced(UUID invoiceId) {
        invoices.replacementOf(invoiceId).ifPresent(docNo -> {
            throw invalidInvoice("Hóa đơn đã có hóa đơn thay thế " + (docNo.isEmpty() ? "còn nháp" : docNo)
                    + ". Lập trên hóa đơn đó sau khi nó phát hành, hoặc bỏ hóa đơn thay thế trước.");
        });
    }

    private static ReturnContent contentOf(SalesReturn salesReturn) {
        boolean goods = salesReturn.getKind() == SalesReturnKind.RETURN;
        return new ReturnContent(
                salesReturn.getDocDate(),
                salesReturn.getWarehouseId(),
                salesReturn.getReason(),
                salesReturn.sortedLines().stream()
                        .map(line -> new LineInput(
                                line.getInvoiceLineId(), line.getQuantity(), goods ? null : line.getAmount()))
                        .toList());
    }

    private static void requireDraft(SalesReturn salesReturn) {
        if (salesReturn.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ sửa, xóa được chứng từ trả lại còn nháp.");
        }
    }

    private static void requireFailed(SalesReturn salesReturn) {
        if (salesReturn.getEinvoiceStatus() != EInvoiceStatus.FAILED || salesReturn.getCancelledAt() != null) {
            throw new BusinessException(
                    SalesErrorCode.EINVOICE_INVALID_STATE,
                    "Chỉ gửi lại được hóa đơn điều chỉnh phát hành lỗi, chưa hủy.");
        }
    }

    private SalesReturn find(UUID id) {
        return returns.findById(id).orElseThrow(() -> notFound(id));
    }

    /** Để xem: ngoài phạm vi của quyền xem thì như không có (ADR 0074). */
    private SalesReturn readable(UUID id) {
        return returns.findById(id)
                .filter(salesReturn -> scopes.of(READ).contains(salesReturn.getOrgUnitId()))
                .orElseThrow(() -> notFound(id));
    }

    /** Để ghi: ngoài phạm vi của {@code permission} thì 403. */
    private SalesReturn writable(UUID id, String permission) {
        SalesReturn salesReturn = find(id);
        requireScope(permission, salesReturn.getOrgUnitId());
        return salesReturn;
    }

    private void requireScope(String permission, UUID orgUnitId) {
        scopes.requireWriteScope(permission, orgUnitId, "chứng từ trả lại");
    }

    /** Nạp đủ phần màn hình cần ngoài các cột của chứng từ: số đã về kho của từng dòng, và vì sao phát hành lỗi. */
    private SalesReturn shown(SalesReturn salesReturn) {
        loaded(salesReturn);
        if (salesReturn.getKind() == SalesReturnKind.RETURN) {
            Map<UUID, BigDecimal> received = new HashMap<>();
            balances.receivableLines(salesReturn.requireId()).forEach(line -> received.put(line.id(), line.received()));
            salesReturn.showReceived(received);
        }
        showFailures(List.of(salesReturn));
        return salesReturn;
    }

    private void showFailures(List<SalesReturn> shown) {
        Map<UUID, EInvoiceFailure> found = failures.of(shown.stream()
                .filter(salesReturn -> salesReturn.getEinvoiceStatus() == EInvoiceStatus.FAILED)
                .map(salesReturn -> Objects.requireNonNull(salesReturn.getEinvoiceJobId(), "einvoiceJobId"))
                .toList());
        shown.forEach(salesReturn -> {
            UUID job = salesReturn.getEinvoiceJobId();
            salesReturn.showFailure(job == null ? null : found.get(job));
        });
    }

    private static SalesReturn loaded(SalesReturn salesReturn) {
        salesReturn.sortedLines();
        return salesReturn;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy chứng từ trả lại " + id);
    }
}
