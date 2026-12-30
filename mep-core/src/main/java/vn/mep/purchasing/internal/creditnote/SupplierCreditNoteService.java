package vn.mep.purchasing.internal.creditnote;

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
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.events.GroupAmounts;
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
import vn.mep.platform.kernel.ReversalRequest;
import vn.mep.platform.kernel.StepUp;
import vn.mep.platform.kernel.TextSearch;
import vn.mep.purchasing.SupplierCreditNoteReversalCheck;
import vn.mep.purchasing.events.PurchaseRevalued;
import vn.mep.purchasing.events.SupplierCreditNoteRecorded;
import vn.mep.purchasing.events.SupplierCreditNoteReversed;
import vn.mep.purchasing.internal.ItemLines;
import vn.mep.purchasing.internal.PriceAdjustments;
import vn.mep.purchasing.internal.PurchaseFilters;
import vn.mep.purchasing.internal.PurchaseReversals;
import vn.mep.purchasing.internal.PurchasingErrorCode;
import vn.mep.purchasing.internal.PurchasingLocks;
import vn.mep.purchasing.internal.ValueChange;
import vn.mep.purchasing.internal.order.ReceiptLocks;
import vn.mep.purchasing.internal.receipt.GoodsReceiptLine;
import vn.mep.purchasing.internal.receipt.GoodsReceiptLineRepository;
import vn.mep.purchasing.internal.supplierinvoice.SupplierInvoice;
import vn.mep.purchasing.internal.supplierinvoice.SupplierInvoiceKind;
import vn.mep.purchasing.internal.supplierinvoice.SupplierInvoiceLine;
import vn.mep.purchasing.internal.supplierinvoice.SupplierInvoiceRepository;

/**
 * Chứng từ giảm công nợ nhà cung cấp (ADR 0068, thiết kế bổ sung lát 2 mục 5).
 * <ul>
 *   <li>Thuộc đúng một hóa đơn hàng hóa đã ghi sổ, chưa bị đảo; mỗi dòng hóa đơn tối đa một dòng.</li>
 *   <li>Trả hàng: có số lượng; tiền để trống thì theo đơn giá hóa đơn. Giảm giá: chỉ có tiền. Lần giảm cuối của một dòng nhận đúng phần
 *       tiền và thuế còn lại.</li>
 *   <li>Tổng các lần giảm còn hiệu lực không vượt dòng hóa đơn ({@code CREDIT_EXCEEDS_INVOICE}); kiểm lại mỗi lần duyệt dưới khóa hóa đơn
 *       gốc, đơn mua, dòng nhận hàng (đúng thứ tự đó).</li>
 *   <li>Không đòi đã có phiếu xuất trả: hai bước lệch nhau chỉ thành cảnh báo.</li>
 * </ul>
 */
@Service
public class SupplierCreditNoteService {

    static final String TOPIC = "pur.supplier_credit_note";

    private static final String READ = "purchasing.supplier-credit-note:read";
    private static final String CREATE = "purchasing.supplier-credit-note:create";
    private static final String APPROVE = "purchasing.supplier-credit-note:approve";

    private final SupplierCreditNoteRepository notes;
    private final SupplierInvoiceRepository invoices;
    private final GoodsReceiptLineRepository receiptLines;
    private final ReceiptLocks receiptLocks;
    private final PriceAdjustments costs;
    private final List<SupplierCreditNoteReversalCheck> reversalChecks;
    private final PurchasingLocks locks;
    private final DocumentLifecycle lifecycle;
    private final StepUp stepUp;
    private final Clock clock;
    private final DataScopes scopes;
    private final PlatformApi platform;
    private final JdbcClient jdbc;
    private final EntityManager entityManager;

    SupplierCreditNoteService(
            SupplierCreditNoteRepository notes,
            SupplierInvoiceRepository invoices,
            GoodsReceiptLineRepository receiptLines,
            ReceiptLocks receiptLocks,
            PriceAdjustments costs,
            List<SupplierCreditNoteReversalCheck> reversalChecks,
            PurchasingLocks locks,
            DocumentLifecycle lifecycle,
            StepUp stepUp,
            Clock clock,
            DataScopes scopes,
            PlatformApi platform,
            JdbcClient jdbc,
            EntityManager entityManager) {
        this.notes = notes;
        this.invoices = invoices;
        this.receiptLines = receiptLines;
        this.receiptLocks = receiptLocks;
        this.costs = costs;
        this.reversalChecks = List.copyOf(reversalChecks);
        this.locks = locks;
        this.lifecycle = lifecycle;
        this.stepUp = stepUp;
        this.clock = clock;
        this.scopes = scopes;
        this.platform = platform;
        this.jdbc = jdbc;
        this.entityManager = entityManager;
    }

    /**
     * Một dòng giảm.
     *
     * @param quantity số lượng trả theo đơn vị cơ sở; bắt buộc khi trả hàng, để trống khi giảm giá
     * @param amount   tiền trước thuế (VND); trả hàng để trống thì theo đơn giá hóa đơn
     */
    public record LineInput(
            UUID supplierInvoiceLineId,
            @Nullable BigDecimal quantity,
            @Nullable BigDecimal amount) {

        public LineInput {
            Objects.requireNonNull(supplierInvoiceLineId, "supplierInvoiceLineId");
        }
    }

    /** Nội dung khi lập hoặc sửa; {@code kind} và hóa đơn gốc không đổi được sau khi lập. */
    public record NoteContent(
            SupplierCreditNoteKind kind,
            UUID supplierInvoiceId,
            LocalDate docDate,
            @Nullable String invoiceSeries,
            String invoiceNo,
            LocalDate invoiceDate,
            String description,
            List<LineInput> lines) {

        public NoteContent {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(supplierInvoiceId, "supplierInvoiceId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(invoiceNo, "invoiceNo");
            Objects.requireNonNull(invoiceDate, "invoiceDate");
            Objects.requireNonNull(description, "description");
            lines = List.copyOf(lines);
        }
    }

    /** Điều kiện của danh sách; trống là không lọc. */
    public record Filter(
            @Nullable String q,
            @Nullable DocumentStatus status,
            @Nullable UUID supplierId,
            @Nullable UUID orgUnitId,
            @Nullable UUID supplierInvoiceId,
            @Nullable UUID purchaseOrderId) {}

    /** Phần đã giảm của một dòng hóa đơn, tính các chứng từ còn hiệu lực. */
    private record Credited(BigDecimal quantity, BigDecimal amount, BigDecimal vatAmount) {

        static final Credited NONE = new Credited(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    @PreAuthorize("hasAuthority('purchasing.supplier-credit-note:read')")
    @Transactional(readOnly = true)
    public Page<SupplierCreditNote> page(LocalDate from, LocalDate to, Filter filter, Pageable pageable) {
        Specification<SupplierCreditNote> inRange = PurchaseFilters.dated(from, to);
        UUID purchaseOrderId = filter.purchaseOrderId();
        Page<SupplierCreditNote> page = notes.findAll(
                inRange.and(scopes.of(READ).in("orgUnitId"))
                        .and(TextSearch.equal("status", filter.status()))
                        .and(TextSearch.equal("supplierId", filter.supplierId()))
                        .and(TextSearch.equal("orgUnitId", filter.orgUnitId()))
                        .and(TextSearch.equal("supplierInvoiceId", filter.supplierInvoiceId()))
                        .and(purchaseOrderId == null ? Specification.unrestricted() : ofOrder(purchaseOrderId))
                        .and(TextSearch.of(filter.q()).in("docNo", "invoiceNo", "description")),
                pageable);
        Map<UUID, UUID> reversed = new HashMap<>();
        notes.findByReversalOfIdIn(page.map(SupplierCreditNote::requireId).getContent())
                .forEach(reversal ->
                        reversed.put(Objects.requireNonNull(reversal.getReversalOfId()), reversal.requireId()));
        page.forEach(note -> note.showReversedBy(reversed.get(note.requireId())));
        return page;
    }

    /** Chứng từ có dòng giảm cho hàng của đơn mua. */
    private static Specification<SupplierCreditNote> ofOrder(UUID purchaseOrderId) {
        return (root, query, cb) -> {
            Subquery<Integer> lines = Objects.requireNonNull(query).subquery(Integer.class);
            Root<SupplierCreditNoteLine> line = lines.from(SupplierCreditNoteLine.class);
            Root<GoodsReceiptLine> receipt = lines.from(GoodsReceiptLine.class);
            lines.select(cb.literal(1))
                    .where(
                            cb.equal(line.get("note"), root),
                            cb.equal(line.get("receiptLineId"), receipt.get("id")),
                            cb.equal(receipt.get("purchaseOrderId"), purchaseOrderId));
            return cb.exists(lines);
        };
    }

    @PreAuthorize("hasAuthority('purchasing.supplier-credit-note:read')")
    @Transactional(readOnly = true)
    public SupplierCreditNote get(UUID id) {
        return loaded(readable(id));
    }

    /** @throws BusinessException {@code CREDIT_NOTE_INVALID}, {@code CREDIT_EXCEEDS_INVOICE} */
    @PreAuthorize("hasAuthority('purchasing.supplier-credit-note:create')")
    @Transactional
    public SupplierCreditNote create(NoteContent content) {
        SupplierInvoice invoice =
                usableInvoice(invoices.findById(content.supplierInvoiceId()).orElse(null));
        requireScope(CREATE, invoice.getOrgUnitId());
        SupplierCreditNote.Header header = header(content, invoice, null);
        SupplierCreditNote saved = notes.saveAndFlush(new SupplierCreditNote(
                content.kind(),
                invoice.requireId(),
                invoice.getSupplierId(),
                invoice.getOrgUnitId(),
                header,
                lines(content.kind(), content.lines(), invoice, Map.of())));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /** @throws BusinessException {@code CREDIT_NOTE_INVALID}, {@code CREDIT_EXCEEDS_INVOICE}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('purchasing.supplier-credit-note:create')")
    @Transactional
    public SupplierCreditNote update(UUID id, long expectedVersion, NoteContent content) {
        SupplierCreditNote note = notes.findForLineEdit(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, note.getOrgUnitId());
        ETags.requireVersion(note, expectedVersion + 1);
        requireDraft(note);
        if (note.getReversalOfId() != null) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE,
                    "Phiếu đảo không sửa được; xóa phiếu đảo còn nháp rồi lập lại.");
        }
        List<FieldViolation> fixed = new ArrayList<>();
        if (content.kind() != note.getKind()) {
            fixed.add(new FieldViolation("kind", "Không đổi được loại; xóa bản nháp rồi lập lại."));
        }
        if (!content.supplierInvoiceId().equals(note.getSupplierInvoiceId())) {
            fixed.add(new FieldViolation("supplierInvoiceId", "Không đổi được hóa đơn gốc; xóa bản nháp rồi lập lại."));
        }
        requireValid(fixed);
        SupplierInvoice invoice =
                usableInvoice(invoices.findById(note.getSupplierInvoiceId()).orElse(null));
        note.changeHeader(header(content, invoice, id));
        note.replaceLines(lines(content.kind(), content.lines(), invoice, Map.of()));
        SupplierCreditNote saved = notes.saveAndFlush(note);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('purchasing.supplier-credit-note:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        SupplierCreditNote note = writable(id, CREATE);
        ETags.requireVersion(note, expectedVersion);
        requireDraft(note);
        notes.delete(note);
        notes.flush();
        platform.notifyChange(TOPIC, id);
    }

    /** Trình: tính lại thuế và giá tạm theo các lần giảm khác đã duyệt. */
    @PreAuthorize("hasAuthority('purchasing.supplier-credit-note:create')")
    @Transactional
    public SupplierCreditNote submit(UUID id, @Nullable String comment) {
        SupplierCreditNote note = notes.findForLineEdit(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, note.getOrgUnitId());
        requireDraft(note);
        UUID original = note.getReversalOfId();
        if (original != null) {
            requireReversible(find(original));
        } else {
            SupplierInvoice invoice =
                    usableInvoice(invoices.findById(note.getSupplierInvoiceId()).orElse(null));
            header(contentOf(note), invoice, id);
            note.replaceLines(lines(note.getKind(), inputsOf(note), invoice, Map.of()));
        }
        lifecycle.submit(note, comment);
        SupplierCreditNote saved = notes.saveAndFlush(note);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Duyệt một cấp; duyệt đủ cấp phát PUR-CN.
     *
     * @throws BusinessException {@code CONFLICT}, {@code CREDIT_NOTE_INVALID}, {@code CREDIT_EXCEEDS_INVOICE}, {@code CREDIT_NOTE_STALE}, các
     *     lỗi của khung chứng từ
     */
    @PreAuthorize("hasAuthority('purchasing.supplier-credit-note:approve')")
    @Transactional
    public SupplierCreditNote approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        SupplierCreditNote note = writable(id, APPROVE);
        ETags.requireVersion(note, expectedVersion);
        UUID original = note.getReversalOfId();
        if (original != null) {
            return approveReversal(note, original, comment, exceptionReason);
        }
        SupplierInvoice invoice = usableInvoice(
                invoices.findForUpdate(note.getSupplierInvoiceId()).orElse(null));
        Map<UUID, GoodsReceiptLine> receipts = lockReceipts(note);
        List<SupplierCreditNoteLine.Content> recomputed = lines(note.getKind(), inputsOf(note), invoice, receipts);
        List<SupplierCreditNoteLine> current = note.sortedLines();
        for (int i = 0; i < current.size(); i++) {
            SupplierCreditNoteLine line = current.get(i);
            if (line.getProvisionalAmount().compareTo(recomputed.get(i).provisionalAmount()) != 0
                    || line.getVatAmount().compareTo(recomputed.get(i).vatAmount()) != 0) {
                throw new BusinessException(
                        PurchasingErrorCode.CREDIT_NOTE_STALE,
                        "Số liệu của dòng " + line.getLineNo()
                                + " đã đổi vì chứng từ khác của cùng hóa đơn hoặc cùng lần nhận vừa được ghi. Trả về nháp rồi"
                                + " trình lại.");
            }
        }
        DocumentStatus status = lifecycle.approve(note, comment, exceptionReason);
        SupplierCreditNote saved = notes.saveAndFlush(note);
        if (status == DocumentStatus.APPROVED) {
            SupplierCreditNoteRecorded event = record(saved, receipts);
            entityManager.refresh(saved);
            platform.publish(SupplierCreditNoteRecorded.EVENT_TYPE, TOPIC, id, event);
        }
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('purchasing.supplier-credit-note:approve')")
    @Transactional
    public SupplierCreditNote returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        SupplierCreditNote note = writable(id, APPROVE);
        ETags.requireVersion(note, expectedVersion);
        lifecycle.returnToDraft(note, comment);
        SupplierCreditNote saved = notes.saveAndFlush(note);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Lập phiếu đảo nháp của chứng từ đã ghi sổ.
     *
     * @throws BusinessException {@code NOT_FOUND}, {@code VALIDATION}, {@code NOT_REVERSIBLE}, {@code ALREADY_REVERSED}
     */
    @PreAuthorize("hasAuthority('purchasing.supplier-credit-note:create')")
    @Transactional
    public SupplierCreditNote reverse(UUID id, @Nullable LocalDate docDate, @Nullable String reason) {
        SupplierCreditNote original = notes.findForUpdate(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, original.getOrgUnitId());
        ReversalRequest request = ReversalRequest.of(original, docDate, reason, clock);
        requireReversible(original);
        notes.findByReversalOfId(id).ifPresent(existing -> {
            throw PurchaseReversals.alreadyReversed(original, existing.requireId());
        });
        SupplierCreditNote saved = notes.saveAndFlush(SupplierCreditNote.reversalOf(
                original,
                request.docDate(),
                "Đảo chứng từ giảm công nợ " + original.getDocNo() + ": " + request.reason()));
        platform.notifyChange(TOPIC, id);
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('purchasing.supplier-credit-note:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(readable(id));
    }

    /** Duyệt một cấp của phiếu đảo, đòi đăng nhập hai lớp ở mọi cấp. */
    private SupplierCreditNote approveReversal(
            SupplierCreditNote reversal, UUID originalId, @Nullable String comment, @Nullable String exceptionReason) {
        stepUp.require();
        invoices.findForUpdate(reversal.getSupplierInvoiceId());
        SupplierCreditNote original = notes.findForUpdate(originalId).orElseThrow(() -> notFound(originalId));
        requireReversible(original);
        Map<UUID, GoodsReceiptLine> receipts = lockReceipts(reversal);
        DocumentStatus status = lifecycle.approve(reversal, comment, exceptionReason);
        SupplierCreditNote saved = notes.saveAndFlush(reversal);
        UUID id = saved.requireId();
        if (status == DocumentStatus.APPROVED) {
            SupplierCreditNoteReversed event = new SupplierCreditNoteReversed(
                    SupplierCreditNoteRecorded.DOCUMENT_TYPE,
                    id,
                    saved.getDocNo(),
                    saved.getDocDate(),
                    saved.getOrgUnitId(),
                    originalId);
            platform.publish(SupplierCreditNoteReversed.EVENT_TYPE, TOPIC, id, event);
            if (saved.getKind() == SupplierCreditNoteKind.ALLOWANCE) {
                ValueChange redistributed = recorded(original).plus(adjust(saved, receipts));
                entityManager.refresh(saved);
                if (!redistributed.isZero()) {
                    platform.publish(PurchaseRevalued.EVENT_TYPE, TOPIC, id, redistributed.revaluationOf(event));
                }
            } else {
                for (SupplierCreditNoteLine line : saved.sortedLines()) {
                    receiptOf(line, receipts).uncredit(quantityOf(line), line.getProvisionalAmount());
                }
                receiptLines.flush();
            }
            platform.notifyChange(TOPIC, originalId);
        }
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /** Ghi phần đã giảm vào dòng nhận hàng hoặc sửa giá trị tồn, rồi dựng sự kiện PUR-CN. */
    private SupplierCreditNoteRecorded record(SupplierCreditNote note, Map<UUID, GoodsReceiptLine> receipts) {
        GroupAmounts stockDecrease = GroupAmounts.of(Map.of());
        BigDecimal cogsIncrease = BigDecimal.ZERO;
        BigDecimal cogsDecrease;
        if (note.getKind() == SupplierCreditNoteKind.ALLOWANCE) {
            ValueChange change = adjust(note, receipts);
            stockDecrease = change.stockDecrease();
            cogsDecrease = change.cogsDecrease();
        } else {
            for (SupplierCreditNoteLine line : note.sortedLines()) {
                receiptOf(line, receipts).credit(quantityOf(line), line.getProvisionalAmount());
            }
            receiptLines.flush();
            BigDecimal gap = note.getAmount().subtract(note.getProvisionalAmount());
            cogsIncrease = gap.negate().max(BigDecimal.ZERO);
            cogsDecrease = gap.max(BigDecimal.ZERO);
        }
        return new SupplierCreditNoteRecorded(
                SupplierCreditNoteRecorded.DOCUMENT_TYPE,
                note.requireId(),
                note.getDocNo(),
                note.getDocDate(),
                note.getOrgUnitId(),
                note.getSupplierId(),
                note.getSupplierInvoiceId(),
                note.getInvoiceSeries(),
                note.getInvoiceNo(),
                note.getInvoiceDate(),
                note.getTotalAmount(),
                note.getVatAmount(),
                note.getProvisionalAmount(),
                stockDecrease,
                cogsIncrease,
                cogsDecrease);
    }

    /** Chia tiền giảm giá vào tồn và 632; phiếu đảo thì cộng lại. */
    private ValueChange adjust(SupplierCreditNote note, Map<UUID, GoodsReceiptLine> receipts) {
        boolean reversal = note.getReversalOfId() != null;
        return costs.apply(
                PriceAdjustments.LineTable.SUPPLIER_CREDIT_NOTE,
                SupplierCreditNoteRecorded.DOCUMENT_TYPE,
                note.requireId(),
                note.getDocDate(),
                note.sortedLines().stream()
                        .map(line -> new PriceAdjustments.Part(
                                line.requireId(),
                                line.getStockMoveLineId(),
                                reversal ? line.getAmount() : line.getAmount().negate(),
                                receiptOf(line, receipts).adjustmentBase()))
                        .toList());
    }

    private ValueChange recorded(SupplierCreditNote note) {
        return costs.recorded(note.sortedLines().stream()
                .map(line -> new PriceAdjustments.Recorded(
                        line.getItemId(), line.getStockAdjustment(), line.getIssuedAdjustment()))
                .toList());
    }

    private Map<UUID, GoodsReceiptLine> lockReceipts(SupplierCreditNote note) {
        return receiptLocks.lock(note.sortedLines().stream()
                .map(SupplierCreditNoteLine::getReceiptLineId)
                .distinct()
                .toList());
    }

    private static GoodsReceiptLine receiptOf(SupplierCreditNoteLine line, Map<UUID, GoodsReceiptLine> receipts) {
        return Objects.requireNonNull(receipts.get(line.getReceiptLineId()), "receipt");
    }

    private static BigDecimal quantityOf(SupplierCreditNoteLine line) {
        return Objects.requireNonNull(line.getQuantity(), "quantity");
    }

    /**
     * Kiểm và dựng các dòng theo phần còn giảm được của hóa đơn gốc. {@code locked} là dòng nhận hàng đã khóa (lúc duyệt); trống thì đọc
     * thường.
     */
    private List<SupplierCreditNoteLine.Content> lines(
            SupplierCreditNoteKind kind,
            List<LineInput> inputs,
            SupplierInvoice invoice,
            Map<UUID, GoodsReceiptLine> locked) {
        List<FieldViolation> violations = new ArrayList<>();
        List<FieldViolation> exceeded = new ArrayList<>();
        if (inputs.isEmpty()) {
            violations.add(new FieldViolation("lines", "Chứng từ giảm công nợ cần ít nhất một dòng."));
        }
        Map<UUID, SupplierInvoiceLine> invoiceLines = invoice.sortedLines().stream()
                .collect(Collectors.toMap(SupplierInvoiceLine::requireId, Function.identity()));
        Map<UUID, Credited> credited = credited(invoice.requireId());
        Set<UUID> seen = new HashSet<>();
        List<SupplierCreditNoteLine.Content> lines = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (int i = 0; i < inputs.size(); i++) {
            LineInput input = inputs.get(i);
            String path = "lines[" + i + "].";
            int before = violations.size();
            requireShape(kind, input, path, violations);
            SupplierInvoiceLine line = invoiceLines.get(input.supplierInvoiceLineId());
            if (line == null) {
                violations.add(
                        new FieldViolation(path + "supplierInvoiceLineId", "Không có dòng này trên hóa đơn mua gốc."));
            } else if (!seen.add(input.supplierInvoiceLineId())) {
                violations.add(new FieldViolation(path + "supplierInvoiceLineId", "Dòng hóa đơn đã có ở dòng khác."));
            }
            if (line == null || violations.size() > before) {
                continue;
            }
            Credited used = credited.getOrDefault(line.requireId(), Credited.NONE);
            BigDecimal quantityLeft = line.getQuantity().subtract(used.quantity());
            BigDecimal amountLeft = line.getAmount().subtract(used.amount());
            BigDecimal vatLeft = line.getVatAmount().subtract(used.vatAmount());
            BigDecimal quantity = input.quantity();
            BigDecimal amount = input.amount();
            if (quantity != null && quantity.compareTo(quantityLeft) > 0) {
                exceeded.add(new FieldViolation(
                        path + "quantity",
                        "Dòng hóa đơn chỉ còn "
                                + quantityLeft.stripTrailingZeros().toPlainString() + " (đơn vị cơ sở) giảm được."));
                continue;
            }
            if (amount == null) {
                BigDecimal returned = Objects.requireNonNull(quantity, "quantity");
                amount = returned.compareTo(quantityLeft) == 0
                        ? amountLeft
                        : Amounts.lineAmount(returned, line.getUnitPrice()).min(amountLeft);
            } else if (amount.compareTo(amountLeft) > 0) {
                exceeded.add(new FieldViolation(
                        path + "amount", "Số tiền vượt phần còn giảm được của dòng hóa đơn (sau các lần giảm trước)."));
                continue;
            }
            BigDecimal vatAmount = amount.compareTo(amountLeft) == 0
                    ? vatLeft
                    : Amounts.vndPercentOf(amount, line.getVatRate()).min(vatLeft);
            total = total.add(amount).add(vatAmount);
            GoodsReceiptLine receipt = locked.containsKey(line.getReceiptLineId())
                    ? locked.get(line.getReceiptLineId())
                    : receiptLines.findById(line.getReceiptLineId()).orElseThrow();
            lines.add(new SupplierCreditNoteLine.Content(
                    line.requireId(),
                    line.getReceiptLineId(),
                    line.getStockMoveLineId(),
                    line.getItemId(),
                    quantity,
                    amount,
                    line.getVatRate(),
                    vatAmount,
                    quantity == null
                            ? BigDecimal.ZERO
                            : Objects.requireNonNull(receipt, "receipt").provisionalOfCredit(quantity)));
        }
        requireValid(violations);
        if (!exceeded.isEmpty()) {
            throw new BusinessException(
                    PurchasingErrorCode.CREDIT_EXCEEDS_INVOICE, "Tổng các lần giảm vượt dòng hóa đơn gốc.", exceeded);
        }
        if (total.signum() <= 0) {
            requireValid(List.of(new FieldViolation("lines", "Tổng tiền giảm phải lớn hơn 0.")));
        }
        return lines;
    }

    private static void requireShape(
            SupplierCreditNoteKind kind, LineInput input, String path, List<FieldViolation> violations) {
        BigDecimal quantity = input.quantity();
        BigDecimal amount = input.amount();
        boolean returning = kind == SupplierCreditNoteKind.RETURN;
        if (returning
                && (quantity == null
                        || quantity.signum() <= 0
                        || quantity.stripTrailingZeros().scale() > Amounts.QUANTITY_SCALE)) {
            violations.add(new FieldViolation(path + "quantity", "Số lượng trả lớn hơn 0, tối đa bốn chữ số lẻ."));
        }
        if (!returning && quantity != null) {
            violations.add(new FieldViolation(path + "quantity", "Giảm giá không có số lượng."));
        }
        if (amount == null ? !returning : amount.stripTrailingZeros().scale() > 0) {
            violations.add(new FieldViolation(path + "amount", "Nhập số tiền giảm trước thuế, VND nguyên."));
        } else if (amount != null && (amount.signum() < 0 || (!returning && amount.signum() == 0))) {
            violations.add(new FieldViolation(
                    path + "amount", returning ? "Số tiền không âm." : "Số tiền giảm phải lớn hơn 0."));
        }
    }

    /** Phần đã giảm theo dòng của hóa đơn: các chứng từ đã duyệt đủ cấp, trừ chứng từ có phiếu đảo đã duyệt đủ cấp. */
    private Map<UUID, Credited> credited(UUID invoiceId) {
        Map<UUID, Credited> credited = new HashMap<>();
        jdbc.sql("""
                        select l.supplier_invoice_line_id, coalesce(sum(l.quantity), 0) as quantity, sum(l.amount) as amount,
                               sum(l.vat_amount) as vat_amount
                        from pur.supplier_credit_note_line l
                            join pur.supplier_credit_note n on n.id = l.supplier_credit_note_id
                        where n.supplier_invoice_id = :invoice and n.reversal_of_id is null
                          and n.status in ('APPROVED', 'POSTED')
                          and not exists (select 1 from pur.supplier_credit_note r
                                          where r.reversal_of_id = n.id and r.status in ('APPROVED', 'POSTED'))
                        group by l.supplier_invoice_line_id
                        """)
                .param("invoice", invoiceId)
                .query((rs, row) -> credited.put(
                        rs.getObject("supplier_invoice_line_id", UUID.class),
                        new Credited(
                                rs.getBigDecimal("quantity"),
                                rs.getBigDecimal("amount"),
                                rs.getBigDecimal("vat_amount"))))
                .list();
        return credited;
    }

    /** Hóa đơn gốc: hàng hóa, đã ghi sổ, không phải phiếu đảo, chưa bị đảo. */
    private SupplierInvoice usableInvoice(@Nullable SupplierInvoice invoice) {
        String problem = null;
        if (invoice == null) {
            problem = "Không có hóa đơn mua này.";
        } else if (invoice.getKind() != SupplierInvoiceKind.GOODS) {
            problem =
                    "Chỉ hóa đơn mua hàng hóa có chứng từ giảm công nợ; hóa đơn dịch vụ, tài sản thì đảo rồi nhập lại.";
        } else if (invoice.getReversalOfId() != null || invoice.getStatus() != DocumentStatus.POSTED) {
            problem = "Hóa đơn mua chưa ghi sổ hoặc là phiếu đảo.";
        } else if (invoices.findByReversalOfId(invoice.requireId())
                .filter(reversal -> reversal.getStatus() == DocumentStatus.APPROVED
                        || reversal.getStatus() == DocumentStatus.POSTED)
                .isPresent()) {
            problem = "Hóa đơn mua đã bị đảo.";
        }
        if (invoice == null || problem != null) {
            throw invalid(List.of(new FieldViolation("supplierInvoiceId", String.valueOf(problem))));
        }
        return invoice;
    }

    /** Kiểm ngày và số hóa đơn điều chỉnh; không trùng với chứng từ còn hiệu lực khác của nhà cung cấp. */
    private SupplierCreditNote.Header header(NoteContent content, SupplierInvoice invoice, @Nullable UUID selfId) {
        List<FieldViolation> violations = new ArrayList<>();
        if (content.docDate().isBefore(invoice.getDocDate())) {
            violations.add(new FieldViolation(
                    "docDate", "Ngày chứng từ không trước ngày của hóa đơn gốc " + invoice.getDocDate() + "."));
        }
        String series = ItemLines.blankToNull(content.invoiceSeries());
        String number = content.invoiceNo().strip();
        locks.lock(TOPIC + ":" + invoice.getSupplierId());
        if (number.isEmpty()) {
            violations.add(new FieldViolation("invoiceNo", "Nhập số hóa đơn điều chỉnh của nhà cung cấp."));
        } else if (Boolean.TRUE.equals(jdbc.sql("""
                        select exists (select 1 from pur.supplier_credit_note n
                                       where n.supplier_id = :supplier
                                         and lower(coalesce(n.invoice_series, '')) = lower(:series)
                                         and lower(n.invoice_no) = lower(:number)
                                         and n.reversal_of_id is null
                                         and not exists (select 1 from pur.supplier_credit_note r
                                                         where r.reversal_of_id = n.id
                                                           and r.status in ('APPROVED', 'POSTED'))
                                         and (cast(:self as uuid) is null or n.id <> cast(:self as uuid)))
                        """)
                .param("supplier", invoice.getSupplierId())
                .param("series", series == null ? "" : series)
                .param("number", number)
                .param("self", selfId)
                .query(Boolean.class)
                .single())) {
            violations.add(new FieldViolation("invoiceNo", "Hóa đơn điều chỉnh này đã được nhập."));
        }
        requireValid(violations);
        return new SupplierCreditNote.Header(
                content.docDate(), series, number, content.invoiceDate(), content.description());
    }

    private void requireReversible(SupplierCreditNote original) {
        List<String> problems = PurchaseReversals.problemsOf(original);
        if (problems.isEmpty()) {
            for (SupplierCreditNoteReversalCheck check : reversalChecks) {
                problems.addAll(check.problemsOf(original.requireId()));
            }
        }
        PurchaseReversals.requireNone(problems);
    }

    /** Cảnh báo của bản trả hàng chưa duyệt: số giảm (kể cả chứng từ này) lệch số đã xuất trả. */
    private List<String> warningsOf(SupplierCreditNote note) {
        boolean open = note.getStatus() == DocumentStatus.DRAFT || note.getStatus() == DocumentStatus.PENDING_APPROVAL;
        if (!open || note.getReversalOfId() != null || note.getKind() != SupplierCreditNoteKind.RETURN) {
            return List.of();
        }
        Map<UUID, BigDecimal> credited = new HashMap<>();
        note.sortedLines().forEach(line -> credited.merge(line.getReceiptLineId(), quantityOf(line), BigDecimal::add));
        List<String> warnings = new ArrayList<>();
        for (GoodsReceiptLine receipt : receiptLines.findAllById(credited.keySet())) {
            int gap = receipt.getCreditedQuantity()
                    .add(Objects.requireNonNull(credited.get(receipt.requireId()), "credited"))
                    .compareTo(receipt.getReturnedQuantity());
            String received = "Lần nhận ngày " + receipt.getReceivedOn();
            if (gap > 0) {
                warnings.add(received + ": giảm công nợ nhiều hơn số đã trả; còn phải xuất trả hàng.");
            } else if (gap < 0) {
                warnings.add(received + ": giảm công nợ ít hơn số đã trả; còn chờ hóa đơn điều chỉnh khác.");
            }
        }
        return warnings;
    }

    private static NoteContent contentOf(SupplierCreditNote note) {
        return new NoteContent(
                note.getKind(),
                note.getSupplierInvoiceId(),
                note.getDocDate(),
                note.getInvoiceSeries(),
                note.getInvoiceNo(),
                note.getInvoiceDate(),
                note.getDescription(),
                inputsOf(note));
    }

    private static List<LineInput> inputsOf(SupplierCreditNote note) {
        return note.sortedLines().stream()
                .map(line -> new LineInput(line.getSupplierInvoiceLineId(), line.getQuantity(), line.getAmount()))
                .toList();
    }

    private static void requireDraft(SupplierCreditNote note) {
        if (note.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ sửa, xóa được chứng từ giảm công nợ còn nháp.");
        }
    }

    private static void requireValid(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw invalid(violations);
        }
    }

    private static BusinessException invalid(List<FieldViolation> violations) {
        return new BusinessException(
                PurchasingErrorCode.CREDIT_NOTE_INVALID, "Chứng từ giảm công nợ không hợp lệ.", violations);
    }

    private SupplierCreditNote find(UUID id) {
        return notes.findById(id).orElseThrow(() -> notFound(id));
    }

    /** Để xem: ngoài phạm vi của quyền xem thì như không có (ADR 0074). */
    private SupplierCreditNote readable(UUID id) {
        SupplierCreditNote note = find(id);
        if (!scopes.of(READ).contains(note.getOrgUnitId())) {
            throw notFound(id);
        }
        return note;
    }

    /** Để ghi: ngoài phạm vi của {@code permission} thì 403. */
    private SupplierCreditNote writable(UUID id, String permission) {
        SupplierCreditNote note = find(id);
        requireScope(permission, note.getOrgUnitId());
        return note;
    }

    private void requireScope(String permission, UUID orgUnitId) {
        scopes.requireWriteScope(permission, orgUnitId, "chứng từ giảm công nợ");
    }

    private SupplierCreditNote loaded(SupplierCreditNote note) {
        note.showWarnings(warningsOf(note));
        note.showReversedBy(notes.findByReversalOfId(note.requireId())
                .map(SupplierCreditNote::requireId)
                .orElse(null));
        note.sortedLines();
        return note;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy chứng từ giảm công nợ " + id);
    }
}
