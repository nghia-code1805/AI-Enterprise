package vn.mep.accounting.internal.openitem;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.accounting.internal.AccountingLocks;
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.LedgerPosting;
import vn.mep.accounting.internal.gl.OpenItemOrigin;
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.accounting.internal.gl.PostedEntryListener;
import vn.mep.accounting.internal.gl.SettledDocument;
import vn.mep.finance.PartnerBalances;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;

/**
 * Sổ công nợ mở (ADR 0034): nơi duy nhất ghi {@code acc.open_item}, {@code acc.clearing}, {@code acc.clearing_line}.
 * <ul>
 *   <li>{@link #posted}: mỗi dòng sổ cái 131/331 có đối tượng đúng loại thành một khoản mở, rồi khớp tự động: bút toán đảo với
 *       bút toán gốc ({@code REVERSAL}); dòng chỉ đích danh chứng từ X với khoản mở của X, và ngược lại khoản của chứng từ vừa
 *       ghi với các khoản đang chỉ đích danh nó ({@code REFERENCE}). Phần thừa nằm lại làm khoản mở.</li>
 *   <li>Chứng từ X đã được Y thay thế ({@code acc.replaced_document}, ADR 0069): mọi khoản chỉ đích danh X được khớp với chứng từ mới
 *       nhất trong chuỗi. Bút toán đảo X gỡ các khoản đang đóng X rồi khớp chúng với chứng từ mới nhất đó.</li>
 *   <li>{@link #clearManually}, {@link #cancel}: khớp tay và hủy lần khớp.</li>
 *   <li>{@link #nettingProblems}, {@link #applyNetting}: kiểm và khớp {@code NETTING} của chứng từ bù trừ; đảo bút toán bù trừ
 *       thì {@link #posted} hủy các lần khớp {@code NETTING} của bút toán gốc trước khi khớp đảo, nên hóa đơn mở lại như trước
 *       khi bù trừ.</li>
 * </ul>
 * Mọi thao tác giữ khóa advisory độc quyền theo đối tượng ({@code AccountingLocks.exclusiveRecord}, xếp theo id, nên hai lần
 * ghi nhiều đối tượng không chờ vòng): đây là chỗ xếp hàng, rồi mới khóa các khoản mở {@code FOR UPDATE} và đọc số còn mở. Khi
 * ghi sổ, khóa đối tượng đến sau khóa chia sẻ của cây tài khoản và khóa kỳ (thứ tự ở {@code AccountingLocks}); thao tác khớp tay
 * và hủy không ghi sổ nên không đụng hai khóa đó. Chứng từ bù trừ khớp {@code NETTING} sau khi ghi sổ, trong cùng transaction,
 * nên khóa đối tượng của nó cũng đến sau hai khóa kia. Không kiểm quyền: người gọi đã kiểm (ghi sổ, hoặc
 * {@link OpenItemService}). Chạy trong transaction của người gọi.
 */
@Component
public class OpenItemBook implements PostedEntryListener {

    static final String ITEM_TOPIC = "acc.open_item";
    static final String CLEARING_TOPIC = "acc.clearing";

    /** Một phần của lần khớp tay hoặc một dòng của chứng từ bù trừ: khoản mở và số khớp. */
    public record Part(UUID openItemId, BigDecimal amount) {}

    /** Khoản mở như chứng từ bù trừ cần để dựng dòng: tài khoản, cấp 1, đối tượng, bên, số còn mở, ngày chứng từ gốc. */
    public record NettingItem(
            UUID id,
            String accountCode,
            String systemCode,
            PartnerType partnerType,
            UUID partnerId,
            ItemSide side,
            BigDecimal openAmount,
            LocalDate docDate) {}

    private static final String NETTING_COLUMNS =
            "id, account_code, system_code, partner_type, partner_id, side, open_amount, doc_date";

    private record Row(
            UUID id,
            String accountCode,
            PartnerType partnerType,
            UUID partnerId,
            ItemSide side,
            BigDecimal openAmount) {}

    private static final String ROW_COLUMNS = "id, account_code, partner_type, partner_id, side, open_amount";

    /** Lần khớp do người lập, thêm điều kiện trên khoản mở {@code i} vào sau. */
    static final String MANUAL_CLEARINGS = """
            select distinct c.id from acc.clearing c
            join acc.clearing_line l on l.clearing_id = c.id
            join acc.open_item i on i.id = l.open_item_id
            where c.status = 'ACTIVE' and c.kind in ('MANUAL', 'NETTING')""";

    private final JdbcClient jdbc;
    private final AccountingLocks locks;
    private final PlatformApi platform;
    private final Clock clock;

    OpenItemBook(JdbcClient jdbc, AccountingLocks locks, PlatformApi platform, Clock clock) {
        this.jdbc = jdbc;
        this.locks = locks;
        this.platform = platform;
        this.clock = clock;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void posted(PostedEntry entry) {
        LedgerPosting posting = entry.posting();
        List<PostedLine> tracked = new ArrayList<>();
        List<@Nullable OpenItemOrigin> origins = new ArrayList<>();
        for (int index = 0; index < entry.lines().size(); index++) {
            PostedLine line = entry.lines().get(index);
            PartnerType expected = GeneralLedger.receivablePartnerOf(line.systemCode());
            LedgerLine ledgerLine = line.line();
            // Bút toán thường đã bị GeneralLedger buộc có đối tượng đúng loại; bút toán đảo của bút toán ghi trước ADR
            // 0034
            // có thể không có, khi đó dòng không sinh khoản mở.
            if (expected != null && ledgerLine.partnerId() != null && ledgerLine.partnerType() == expected) {
                tracked.add(line);
                origins.add(posting.lineOrigins().get(index));
            }
        }
        if (tracked.isEmpty()) {
            return;
        }
        lockPartners(tracked.stream().map(line -> requirePartner(line.line())).toList());
        List<Row> items = new ArrayList<>(tracked.size());
        for (PostedLine line : tracked) {
            items.add(insertItem(entry.entryId(), posting, line, origins.get(items.size())));
        }
        UUID reversalOf = posting.reversalOfEntryId();
        boolean replacement = false;
        if (reversalOf != null) {
            releaseNetting(reversalOf, posting);
            releaseSettlements(reversalOf, entry.entryId(), posting);
            replacement = replaces(posting, reversalOf);
            if (replacement) {
                releaseReceivedPayments(reversalOf, posting);
            }
        }
        for (int i = 0; i < items.size(); i++) {
            Row item = items.get(i);
            BigDecimal remaining = item.openAmount();
            if (reversalOf != null) {
                remaining = match(
                        item,
                        remaining,
                        ClearingKind.REVERSAL,
                        entry.entryId(),
                        "journal_entry_id = :refEntry",
                        Map.of("refEntry", reversalOf),
                        "id");
            }
            SettledDocument settles = tracked.get(i).line().settles();
            if (settles != null && remaining.signum() > 0) {
                remaining = match(
                        item,
                        remaining,
                        ClearingKind.REFERENCE,
                        entry.entryId(),
                        settledCondition(settles.docType()),
                        settledParams(settles.docType(), settles.docId()),
                        "due_date nulls last, doc_date, id");
            }
            if (remaining.signum() > 0) {
                match(
                        item,
                        remaining,
                        ClearingKind.REFERENCE,
                        entry.entryId(),
                        "settles_doc_type = :refType and settles_doc_id in (:refIds)",
                        Map.of(
                                "refType",
                                posting.sourceDocType(),
                                "refIds",
                                replacedChainOf(posting.sourceDocType(), posting.sourceDocId())),
                        "doc_date, id");
            }
        }
        if (replacement) {
            settleLatest(posting, entry.entryId());
        }
    }

    /**
     * Ghi nhớ chứng từ {@code replacedId} đã được {@code replacedById} thay thế, ngay trước khi ghi bút toán đảo chứng từ cũ trong cùng
     * transaction. Người gọi đã khóa đối tượng của chứng từ cũ ({@link #lockAndFindManualClearings}).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordReplacement(String docType, UUID replacedId, UUID replacedById) {
        jdbc.sql("""
                        insert into acc.replaced_document (id, tenant_id, doc_type, doc_id, replaced_by_id, created_at, created_by)
                        values (:id, :tenant, :type, :old, :new, :now, :actor)
                        """)
                .param("id", Ids.newId())
                .param("tenant", TenantContext.requireTenantId())
                .param("type", docType)
                .param("old", replacedId)
                .param("new", replacedById)
                .param("now", Timestamp.from(clock.instant()))
                .param("actor", actor())
                .update();
    }

    /**
     * Khớp tay các khoản mở cùng tài khoản và đối tượng (ADR 0034). Người gọi đã kiểm dạng (ít nhất hai phần, khoản không lặp,
     * số tiền là VND nguyên dương).
     *
     * @return id lần khớp
     * @throws BusinessException {@code CLEARING_INVALID} khi khoản không có, khác tài khoản hay đối tượng, vượt số còn mở, hoặc
     *     tổng bên Nợ khác tổng bên Có
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID clearManually(List<Part> parts, @Nullable String note) {
        List<UUID> ids = parts.stream().map(Part::openItemId).toList();
        record ItemPartner(UUID id, UUID partnerId) {}
        Map<UUID, UUID> partners = new LinkedHashMap<>();
        jdbc.sql("select id, partner_id from acc.open_item where id in (:ids)")
                .param("ids", ids)
                .query((row, n) -> new ItemPartner(row.getObject(1, UUID.class), row.getObject(2, UUID.class)))
                .list()
                .forEach(found -> partners.put(found.id(), found.partnerId()));
        List<FieldViolation> violations = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            if (!partners.containsKey(parts.get(i).openItemId())) {
                violations.add(new FieldViolation(field(i, "openItemId"), "Không có khoản mở này."));
            }
        }
        requireNone(violations);
        lockPartners(List.copyOf(partners.values()));
        Map<UUID, Row> rows = new LinkedHashMap<>();
        for (Row row : jdbc.sql(
                        "select " + ROW_COLUMNS + " from acc.open_item where id in (:ids) order by id for update")
                .param("ids", ids)
                .query(OpenItemBook::row)
                .list()) {
            rows.put(row.id(), row);
        }
        Row first = rows.get(parts.getFirst().openItemId());
        BigDecimal debit = BigDecimal.ZERO;
        BigDecimal credit = BigDecimal.ZERO;
        Map<UUID, BigDecimal> amounts = new LinkedHashMap<>();
        for (int i = 0; i < parts.size(); i++) {
            Part part = parts.get(i);
            Row row = rows.get(part.openItemId());
            if (first == null || row == null) {
                throw new IllegalStateException("Khoản mở biến mất dưới khóa đối tượng: " + part.openItemId());
            }
            if (!row.accountCode().equals(first.accountCode())
                    || !row.partnerId().equals(first.partnerId())) {
                violations.add(new FieldViolation(
                        field(i, "openItemId"), "Khác tài khoản hoặc đối tượng với khoản mở đầu tiên."));
            }
            if (part.amount().compareTo(row.openAmount()) > 0) {
                violations.add(new FieldViolation(
                        field(i, "amount"), "Vượt số còn mở " + row.openAmount().toPlainString() + "."));
            }
            if (row.side() == ItemSide.DEBIT) {
                debit = debit.add(part.amount());
            } else {
                credit = credit.add(part.amount());
            }
            amounts.put(row.id(), part.amount());
        }
        if (debit.signum() == 0 || credit.signum() == 0 || debit.compareTo(credit) != 0) {
            violations.add(new FieldViolation(
                    "items",
                    "Cần khoản ở cả hai bên và tổng khớp bên Nợ (" + debit.toPlainString() + ") bằng bên Có ("
                            + credit.toPlainString() + ")."));
        }
        requireNone(violations);
        Row anchor = Objects.requireNonNull(first);
        return insertClearing(
                ClearingKind.MANUAL,
                null,
                anchor.accountCode(),
                anchor.partnerType(),
                anchor.partnerId(),
                debit,
                note,
                amounts);
    }

    /**
     * Hủy một lần khớp: số đã khớp trả về các khoản mở, lần khớp giữ lại ở {@code CANCELLED} kèm lý do.
     *
     * @throws BusinessException {@code NOT_FOUND}; {@code CONFLICT} khi phiên bản lệch; {@code CLEARING_INVALID_STATE} khi lần
     *     khớp đã hủy hoặc là của chứng từ bù trừ
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void cancel(UUID clearingId, long expectedVersion, String reason) {
        UUID partner = jdbc.sql("select partner_id from acc.clearing where id = :id")
                .param("id", clearingId)
                .query(UUID.class)
                .optional()
                .orElseThrow(() -> notFound(clearingId));
        lockPartners(List.of(partner));
        record Head(ClearingKind kind, ClearingStatus status, long version) {}
        Head head = jdbc.sql("select kind, status, version from acc.clearing where id = :id for update")
                .param("id", clearingId)
                .query((row, n) -> new Head(
                        ClearingKind.valueOf(row.getString(1)),
                        ClearingStatus.valueOf(row.getString(2)),
                        row.getLong(3)))
                .optional()
                .orElseThrow(() -> notFound(clearingId));
        if (head.version() != expectedVersion) {
            throw new BusinessException(
                    CommonErrorCode.CONFLICT,
                    "Lần khớp đã được người khác sửa sau lần bạn đọc (bạn gửi " + ETags.of(expectedVersion)
                            + ", hiện là " + ETags.of(head.version()) + "). Hãy tải lại rồi làm tiếp");
        }
        if (head.status() == ClearingStatus.CANCELLED) {
            throw new BusinessException(AccountingErrorCode.CLEARING_INVALID_STATE, "Lần khớp đã hủy.");
        }
        if (head.kind() == ClearingKind.NETTING) {
            throw new BusinessException(
                    AccountingErrorCode.CLEARING_INVALID_STATE,
                    "Lần khớp của chứng từ bù trừ không hủy được: lập phiếu đảo chứng từ bù trừ.");
        }
        release(clearingId, reason);
    }

    /**
     * Kiểm nội dung chứng từ bù trừ ngày {@code docDate} (ADR 0034): mỗi dòng là khoản mở phải thu (131, bên Nợ) của
     * {@code customerId} hoặc phải trả (331, bên Có) của {@code supplierId}, phát sinh không sau {@code docDate}, số không vượt
     * số còn mở; có dòng ở cả hai bên và hai bên bằng nhau; số bù trừ không vượt số nhỏ hơn giữa phải thu và phải trả (số còn
     * mở của các khoản phát sinh đến hết {@code docDate}). Không khóa: dùng khi lập và trình; {@link #applyNetting} kiểm lại
     * dưới khóa.
     *
     * @return lỗi theo trường ({@code lines[i].openItemId}, {@code lines[i].amount}, {@code lines}); rỗng là hợp lệ
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<FieldViolation> nettingProblems(UUID customerId, UUID supplierId, LocalDate docDate, List<Part> parts) {
        return nettingProblems(customerId, supplierId, docDate, parts, nettingItems(parts, false), null);
    }

    /** Khoản mở của các dòng chứng từ bù trừ theo id (không khóa); khoản không có thì vắng trong kết quả. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, NettingItem> nettingItems(List<Part> parts) {
        return nettingItems(parts, false);
    }

    /**
     * Khớp {@code NETTING} của chứng từ bù trừ, gọi ngay sau {@code GeneralLedger.post} của bút toán bù trừ {@code entryId} (cùng
     * transaction): dòng bút toán số {@code i + 1} ứng với {@code parts[i]} (Có 131 cho phải thu, Nợ 331 cho phải trả), khoản mở
     * của nó khớp với khoản mà dòng chứng từ chọn, mỗi dòng một lần khớp. Kiểm lại toàn bộ nội dung dưới khóa đối tượng và
     * {@code FOR UPDATE}.
     *
     * @throws BusinessException {@code NETTING_INVALID} khi nội dung không còn hợp lệ (khoản đã được khớp chỗ khác…)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void applyNetting(UUID entryId, UUID customerId, UUID supplierId, LocalDate docDate, List<Part> parts) {
        lockPartners(List.of(customerId, supplierId));
        Map<UUID, NettingItem> selected = nettingItems(parts, true);
        List<FieldViolation> violations = nettingProblems(customerId, supplierId, docDate, parts, selected, entryId);
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.NETTING_INVALID, "Chứng từ bù trừ không còn hợp lệ lúc ghi sổ.", violations);
        }
        List<NettingItem> created = jdbc.sql("""
                        select oi.id, oi.account_code, oi.system_code, oi.partner_type, oi.partner_id, oi.side, oi.open_amount,
                            oi.doc_date
                        from acc.open_item oi join acc.journal_line jl on jl.id = oi.journal_line_id
                        where oi.journal_entry_id = :entry
                        order by jl.line_no
                        for update of oi
                        """)
                .param("entry", entryId)
                .query(OpenItemBook::nettingItem)
                .list();
        if (created.size() != parts.size()) {
            throw new IllegalStateException("Bút toán bù trừ " + entryId + " có " + created.size() + " khoản mở cho "
                    + parts.size() + " dòng.");
        }
        for (int i = 0; i < parts.size(); i++) {
            Part part = parts.get(i);
            NettingItem own = created.get(i);
            NettingItem chosen = Objects.requireNonNull(selected.get(part.openItemId()));
            if (!own.accountCode().equals(chosen.accountCode())
                    || !own.partnerId().equals(chosen.partnerId())
                    || own.side() != chosen.side().opposite()
                    || own.openAmount().compareTo(part.amount()) != 0) {
                throw new IllegalStateException("Dòng " + (i + 1) + " của bút toán bù trừ " + entryId
                        + " không phải ảnh đổi bên của khoản mở " + chosen.id());
            }
            Map<UUID, BigDecimal> pair = new LinkedHashMap<>();
            pair.put(own.id(), part.amount());
            pair.put(chosen.id(), part.amount());
            insertClearing(
                    ClearingKind.NETTING,
                    entryId,
                    own.accountCode(),
                    own.partnerType(),
                    own.partnerId(),
                    part.amount(),
                    null,
                    pair);
        }
    }

    private Map<UUID, NettingItem> nettingItems(List<Part> parts, boolean lock) {
        Map<UUID, NettingItem> items = new LinkedHashMap<>();
        if (parts.isEmpty()) {
            return items;
        }
        jdbc.sql("select " + NETTING_COLUMNS + " from acc.open_item where id in (:ids) order by id"
                        + (lock ? " for update" : ""))
                .param("ids", parts.stream().map(Part::openItemId).distinct().toList())
                .query(OpenItemBook::nettingItem)
                .list()
                .forEach(item -> items.put(item.id(), item));
        return items;
    }

    private List<FieldViolation> nettingProblems(
            UUID customerId,
            UUID supplierId,
            LocalDate docDate,
            List<Part> parts,
            Map<UUID, NettingItem> items,
            @Nullable UUID excludedEntry) {
        List<FieldViolation> violations = new ArrayList<>();
        BigDecimal receivable = BigDecimal.ZERO;
        BigDecimal payable = BigDecimal.ZERO;
        for (int i = 0; i < parts.size(); i++) {
            Part part = parts.get(i);
            NettingItem item = items.get(part.openItemId());
            String prefix = "lines[" + i + "].";
            if (item == null) {
                violations.add(new FieldViolation(prefix + "openItemId", "Không có khoản mở này."));
                continue;
            }
            PartnerType kind = GeneralLedger.receivablePartnerOf(item.systemCode());
            boolean isReceivable = kind == PartnerType.CUSTOMER
                    && item.partnerId().equals(customerId)
                    && item.side() == ItemSide.DEBIT;
            boolean isPayable = kind == PartnerType.SUPPLIER
                    && item.partnerId().equals(supplierId)
                    && item.side() == ItemSide.CREDIT;
            if (!isReceivable && !isPayable) {
                violations.add(new FieldViolation(
                        prefix + "openItemId",
                        "Không phải phải thu 131 (bên Nợ) của khách hàng hay phải trả 331 (bên Có) của nhà cung cấp"
                                + " của chứng từ."));
                continue;
            }
            if (item.docDate().isAfter(docDate)) {
                violations.add(new FieldViolation(
                        prefix + "openItemId",
                        "Khoản mở phát sinh ngày " + item.docDate() + ", sau ngày chứng từ bù trừ."));
                continue;
            }
            if (part.amount().compareTo(item.openAmount()) > 0) {
                violations.add(new FieldViolation(
                        prefix + "amount", "Vượt số còn mở " + item.openAmount().toPlainString() + "."));
            }
            if (isReceivable) {
                receivable = receivable.add(part.amount());
            } else {
                payable = payable.add(part.amount());
            }
        }
        if (!violations.isEmpty()) {
            return violations;
        }
        if (receivable.signum() == 0 || payable.signum() == 0 || receivable.compareTo(payable) != 0) {
            violations.add(new FieldViolation(
                    "lines",
                    "Cần dòng phải thu và dòng phải trả, tổng hai bên bằng nhau (phải thu " + receivable.toPlainString()
                            + ", phải trả " + payable.toPlainString() + ")."));
            return violations;
        }
        BigDecimal netReceivable = netBalance(customerId, PartnerType.CUSTOMER, ItemSide.DEBIT, docDate, excludedEntry);
        BigDecimal netPayable = netBalance(supplierId, PartnerType.SUPPLIER, ItemSide.CREDIT, docDate, excludedEntry);
        if (receivable.compareTo(netReceivable.min(netPayable)) > 0) {
            violations.add(new FieldViolation(
                    "lines",
                    "Số bù trừ " + receivable.toPlainString() + " vượt số nhỏ hơn giữa phải thu ("
                            + netReceivable.toPlainString() + ") và phải trả (" + netPayable.toPlainString() + ")."));
        }
        return violations;
    }

    /**
     * Số còn mở thuần của đối tượng trên phía công nợ của nó (khách hàng: phải thu; nhà cung cấp: phải trả), dương về phía
     * {@code positive}, chỉ gồm khoản phát sinh đến hết {@code onDate}.
     */
    private BigDecimal netBalance(
            UUID partnerId,
            PartnerType partnerType,
            ItemSide positive,
            LocalDate onDate,
            @Nullable UUID excludedEntry) {
        String sql = "select coalesce(sum(case side when :positive then open_amount else -open_amount end), 0)"
                + " from acc.open_item where partner_id = :partner and partner_type = :partnerType"
                + " and doc_date <= :onDate" + (excludedEntry == null ? "" : " and journal_entry_id <> :excluded");
        var query = jdbc.sql(sql)
                .param("positive", positive.name())
                .param("partner", partnerId)
                .param("partnerType", partnerType.name())
                .param("onDate", onDate);
        if (excludedEntry != null) {
            query = query.param("excluded", excludedEntry);
        }
        return query.query(BigDecimal.class).single();
    }

    /**
     * Đảo bút toán bù trừ (ADR 0034): hủy các lần khớp {@code NETTING} còn hiệu lực của bút toán gốc, trả số đã bù trừ về khoản
     * mở của hóa đơn, để bước khớp đảo sau đó khớp khoản của bút toán đảo với khoản của bút toán gốc. Đối tượng đã khóa ở
     * {@link #posted} (cùng khách hàng và nhà cung cấp với bút toán gốc).
     */
    private void releaseNetting(UUID originalEntry, LedgerPosting reversal) {
        List<UUID> nettings =
                jdbc.sql("""
                        select id from acc.clearing
                        where journal_entry_id = :entry and kind = 'NETTING' and status = 'ACTIVE'
                        order by id
                        for update
                        """).param("entry", originalEntry).query(UUID.class).list();
        for (UUID clearing : nettings) {
            release(clearing, "Đảo chứng từ bù trừ: " + sourceOf(reversal));
        }
    }

    /**
     * Mở lại công nợ mà bút toán gốc đã đi đóng (ADR 0067): hủy các lần khớp đích danh có dòng của nó nêu chứng từ được đóng, rồi khớp lại
     * phần của phiếu khác nằm chung lần khớp. Dòng gốc là bên <b>được</b> đóng (hóa đơn, công nợ nhập tay) thì lần khớp giữ nguyên.
     */
    private void releaseSettlements(UUID originalEntry, UUID reversalEntry, LedgerPosting reversal) {
        List<UUID> settlements =
                jdbc.sql("""
                        select c.id from acc.clearing c
                        where c.kind = 'REFERENCE' and c.status = 'ACTIVE' and exists (
                            select 1 from acc.clearing_line l join acc.open_item i on i.id = l.open_item_id
                            where l.clearing_id = c.id and i.journal_entry_id = :entry and i.settles_doc_id is not null)
                        order by c.id
                        for update of c
                        """).param("entry", originalEntry).query(UUID.class).list();
        if (settlements.isEmpty()) {
            return;
        }
        record Other(Row item, String settlesType, UUID settlesId) {}
        for (UUID clearing : settlements) {
            release(clearing, "Đảo chứng từ: " + sourceOf(reversal));
        }
        List<Other> others = jdbc.sql("select " + ROW_COLUMNS + """
                        , settles_doc_type, settles_doc_id from acc.open_item
                        where settles_doc_id is not null and journal_entry_id <> :entry and open_amount > 0
                          and id in (select open_item_id from acc.clearing_line where clearing_id in (:clearings))
                        order by doc_date, id
                        """)
                .param("entry", originalEntry)
                .param("clearings", settlements)
                .query((row, n) -> new Other(
                        row(row, n),
                        Objects.requireNonNull(row.getString("settles_doc_type")),
                        row.getObject("settles_doc_id", UUID.class)))
                .list();
        for (Other other : others) {
            match(
                    other.item(),
                    other.item().openAmount(),
                    ClearingKind.REFERENCE,
                    reversalEntry,
                    settledCondition(other.settlesType()),
                    settledParams(other.settlesType(), other.settlesId()),
                    "due_date nulls last, doc_date, id");
        }
    }

    /** Bút toán đảo {@code originalEntry} là do chứng từ nguồn của {@code posting} thay thế chứng từ của bút toán đó. */
    private boolean replaces(LedgerPosting posting, UUID originalEntry) {
        return jdbc.sql("""
                        select exists (select 1 from acc.replaced_document r
                            join acc.journal_entry e on e.source_doc_type = r.doc_type and e.source_doc_id = r.doc_id
                            where e.id = :entry and r.doc_type = :type and r.replaced_by_id = :by)
                        """)
                .param("entry", originalEntry)
                .param("type", posting.sourceDocType())
                .param("by", posting.sourceDocId())
                .query(Boolean.class)
                .single();
    }

    /** Gỡ mọi lần khớp đích danh đang đóng khoản mở của chứng từ bị thay thế, để bút toán đảo đóng nó trọn vẹn. */
    private void releaseReceivedPayments(UUID originalEntry, LedgerPosting posting) {
        List<UUID> settlements =
                jdbc.sql("""
                        select c.id from acc.clearing c
                        where c.kind = 'REFERENCE' and c.status = 'ACTIVE' and exists (
                            select 1 from acc.clearing_line l join acc.open_item i on i.id = l.open_item_id
                            where l.clearing_id = c.id and i.journal_entry_id = :entry and i.settles_doc_id is null)
                        order by c.id
                        for update of c
                        """).param("entry", originalEntry).query(UUID.class).list();
        for (UUID clearing : settlements) {
            release(clearing, "Chứng từ được thay thế bằng " + sourceOf(posting));
        }
    }

    /** Khớp mọi khoản còn mở đang chỉ đích danh một chứng từ của chuỗi thay thế với chứng từ mới nhất; chưa vào sổ thì chờ nó. */
    private void settleLatest(LedgerPosting posting, UUID entryId) {
        String docType = posting.sourceDocType();
        UUID latest = latestOf(docType, posting.sourceDocId());
        List<Row> payments = jdbc.sql("select " + ROW_COLUMNS + """
                         from acc.open_item
                        where settles_doc_type = :type and settles_doc_id in (:ids) and open_amount > 0
                        order by doc_date, id
                        """)
                .param("type", docType)
                .param("ids", replacedChainOf(docType, latest))
                .query(OpenItemBook::row)
                .list();
        for (Row payment : payments) {
            match(
                    payment,
                    payment.openAmount(),
                    ClearingKind.REFERENCE,
                    entryId,
                    "source_doc_type = :refType and source_doc_id = :refId",
                    Map.of("refType", docType, "refId", latest),
                    "due_date nulls last, doc_date, id");
        }
    }

    /** Khoản mà một dòng chỉ đích danh: đúng một khoản mở ({@link PartnerBalances#OPEN_ITEM}), hoặc mọi khoản của chứng từ được nêu. */
    private static String settledCondition(String settlesType) {
        return settlesType.equals(PartnerBalances.OPEN_ITEM)
                ? "id = :refId"
                : "source_doc_type = :refType and source_doc_id = :refId";
    }

    private Map<String, Object> settledParams(String settlesType, UUID settlesId) {
        return settlesType.equals(PartnerBalances.OPEN_ITEM)
                ? Map.of("refId", settlesId)
                : Map.of("refType", settlesType, "refId", latestOf(settlesType, settlesId));
    }

    /** Chứng từ mới nhất trong chuỗi thay thế của {@code docId}; chưa bị thay thì là chính nó. */
    UUID latestOf(String docType, UUID docId) {
        UUID current = docId;
        for (Optional<UUID> next = replacedBy(docType, current);
                next.isPresent();
                next = replacedBy(docType, current)) {
            current = next.get();
        }
        return current;
    }

    private Optional<UUID> replacedBy(String docType, UUID docId) {
        return jdbc.sql("select replaced_by_id from acc.replaced_document where doc_type = :type and doc_id = :id")
                .param("type", docType)
                .param("id", docId)
                .query(UUID.class)
                .optional();
    }

    /** {@code docId} và mọi chứng từ cũ mà nó thay thế, qua nhiều lần. */
    private List<UUID> replacedChainOf(String docType, UUID docId) {
        List<UUID> chain = new ArrayList<>();
        Optional<UUID> next = Optional.of(docId);
        while (next.isPresent()) {
            chain.add(next.get());
            next = jdbc.sql("select doc_id from acc.replaced_document where doc_type = :type and replaced_by_id = :id")
                    .param("type", docType)
                    .param("id", next.get())
                    .query(UUID.class)
                    .optional();
        }
        return chain;
    }

    /**
     * Các lần khớp do người lập (khớp tay, bù trừ) còn hiệu lực trên khoản mở của bút toán {@code entryId}. Khóa đối tượng trước khi
     * đọc nên không ai khớp thêm được cho tới hết transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<UUID> lockAndFindManualClearings(UUID entryId) {
        lockPartners(jdbc.sql("select distinct partner_id from acc.open_item where journal_entry_id = :entry")
                .param("entry", entryId)
                .query(UUID.class)
                .list());
        return jdbc.sql(MANUAL_CLEARINGS + " and i.journal_entry_id = :entry order by c.id")
                .param("entry", entryId)
                .query(UUID.class)
                .list();
    }

    /**
     * Công nợ của bút toán {@code entryId} đã được khớp dù một phần (khớp tay, bù trừ, phiếu tiền). {@code locked} thì khóa đối tượng trước khi
     * đọc, nên không ai khớp thêm được cho tới hết transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean isSettled(UUID entryId, boolean locked) {
        if (locked) {
            lockPartners(jdbc.sql("select distinct partner_id from acc.open_item where journal_entry_id = :entry")
                    .param("entry", entryId)
                    .query(UUID.class)
                    .list());
        }
        return jdbc.sql("select exists (select 1 from acc.open_item where journal_entry_id = :entry"
                        + " and open_amount < amount)")
                .param("entry", entryId)
                .query(Boolean.class)
                .single();
    }

    private static String sourceOf(LedgerPosting posting) {
        String docNo = posting.sourceDocNo();
        return docNo != null ? docNo : posting.sourceDocType();
    }

    /** Trả số của lần khớp về các khoản mở và chuyển nó sang {@code CANCELLED}. Người gọi đã khóa đối tượng và lần khớp. */
    private void release(UUID clearingId, String reason) {
        record Line(UUID openItemId, BigDecimal amount) {}
        Map<UUID, BigDecimal> lines = new LinkedHashMap<>();
        jdbc.sql("select open_item_id, amount from acc.clearing_line where clearing_id = :id")
                .param("id", clearingId)
                .query((row, n) -> new Line(row.getObject(1, UUID.class), row.getBigDecimal(2)))
                .list()
                .forEach(line -> lines.put(line.openItemId(), line.amount()));
        jdbc.sql("select id from acc.open_item where id in (:ids) order by id for update")
                .param("ids", List.copyOf(lines.keySet()))
                .query(UUID.class)
                .list();
        Timestamp now = Timestamp.from(clock.instant());
        UUID actor = actor();
        lines.forEach((itemId, amount) -> changeOpenAmount(itemId, amount, now, actor));
        jdbc.sql("""
                        update acc.clearing
                        set status = 'CANCELLED', cancel_reason = :reason, cancelled_at = :now, cancelled_by = :actor,
                            version = version + 1, updated_at = :now, updated_by = :actor
                        where id = :id
                        """)
                .param("reason", reason)
                .param("now", now)
                .param("actor", actor)
                .param("id", clearingId)
                .update();
        platform.notifyChange(CLEARING_TOPIC, clearingId);
    }

    private Row insertItem(UUID entryId, LedgerPosting posting, PostedLine line, @Nullable OpenItemOrigin origin) {
        LedgerLine ledgerLine = line.line();
        boolean debit = ledgerLine.debit().signum() > 0;
        BigDecimal amount = debit ? ledgerLine.debit() : ledgerLine.credit();
        SettledDocument settles = ledgerLine.settles();
        UUID id = Ids.newId();
        Timestamp now = Timestamp.from(clock.instant());
        UUID actor = actor();
        PartnerType partnerType = Objects.requireNonNull(ledgerLine.partnerType());
        UUID partnerId = requirePartner(ledgerLine);
        jdbc.sql("""
                        insert into acc.open_item (id, tenant_id, journal_entry_id, journal_line_id, account_code, system_code,
                            partner_type, partner_id, org_unit_id, side, amount, open_amount, status, doc_date, due_date,
                            source_doc_type, source_doc_id, source_doc_no, settles_doc_type, settles_doc_id, version,
                            created_at, created_by, updated_at, updated_by)
                        values (:id, :tenant, :entry, :line, :account, :system, :partnerType, :partnerId, :orgUnit, :side,
                            :amount, :amount, 'OPEN', :docDate, :dueDate, :docType, :docId, :docNo, :settlesType, :settlesId,
                            0, :now, :actor, :now, :actor)
                        """)
                .param("id", id)
                .param("tenant", TenantContext.requireTenantId())
                .param("entry", entryId)
                .param("line", line.journalLineId())
                .param("account", line.accountCode())
                .param("system", line.systemCode())
                .param("partnerType", partnerType.name())
                .param("partnerId", partnerId)
                .param("orgUnit", posting.orgUnitId())
                .param("side", debit ? "DEBIT" : "CREDIT")
                .param("amount", amount)
                .param("docDate", origin == null ? posting.entryDate() : origin.docDate())
                .param("dueDate", origin == null ? posting.dueDate() : origin.dueDate())
                .param("docType", posting.sourceDocType())
                .param("docId", posting.sourceDocId())
                .param("docNo", origin == null ? posting.sourceDocNo() : origin.docNo())
                .param("settlesType", settles == null ? null : settles.docType())
                .param("settlesId", settles == null ? null : settles.docId())
                .param("now", now)
                .param("actor", actor)
                .update();
        platform.notifyChange(ITEM_TOPIC, id);
        return new Row(
                id, line.accountCode(), partnerType, partnerId, debit ? ItemSide.DEBIT : ItemSide.CREDIT, amount);
    }

    /**
     * Khớp {@code item} (còn {@code remaining}) với các khoản bên kia, cùng tài khoản và đối tượng, của bút toán khác, thỏa
     * {@code condition}, theo thứ tự {@code order}. Điều kiện và thứ tự là hằng của lớp này, không bao giờ từ người dùng.
     *
     * @return số của {@code item} còn chưa khớp
     */
    private BigDecimal match(
            Row item,
            BigDecimal remaining,
            ClearingKind kind,
            UUID entryId,
            String condition,
            Map<String, Object> params,
            String order) {
        List<Row> candidates = jdbc.sql(
                        "select " + ROW_COLUMNS + """
                         from acc.open_item
                        where account_code = :account and partner_id = :partner and side = :side and status = 'OPEN'
                          and journal_entry_id <> :entry and """ + " " + condition + " order by " + order + " for update")
                .param("account", item.accountCode())
                .param("partner", item.partnerId())
                .param("side", item.side().opposite().name())
                .param("entry", entryId)
                .params(params)
                .query(OpenItemBook::row)
                .list();
        BigDecimal left = remaining;
        Map<UUID, BigDecimal> parts = new LinkedHashMap<>();
        for (Row candidate : candidates) {
            if (left.signum() == 0) {
                break;
            }
            BigDecimal part = candidate.openAmount().min(left);
            parts.put(candidate.id(), part);
            left = left.subtract(part);
        }
        if (parts.isEmpty()) {
            return remaining;
        }
        BigDecimal matched = remaining.subtract(left);
        Map<UUID, BigDecimal> all = new LinkedHashMap<>();
        all.put(item.id(), matched);
        all.putAll(parts);
        insertClearing(kind, entryId, item.accountCode(), item.partnerType(), item.partnerId(), matched, null, all);
        return left;
    }

    private UUID insertClearing(
            ClearingKind kind,
            @Nullable UUID entryId,
            String accountCode,
            PartnerType partnerType,
            UUID partnerId,
            BigDecimal amount,
            @Nullable String note,
            Map<UUID, BigDecimal> parts) {
        UUID tenant = TenantContext.requireTenantId();
        UUID actor = actor();
        Timestamp now = Timestamp.from(clock.instant());
        UUID id = Ids.newId();
        jdbc.sql("""
                        insert into acc.clearing (id, tenant_id, kind, account_code, partner_type, partner_id, amount,
                            journal_entry_id, note, status, version, created_at, created_by, updated_at, updated_by)
                        values (:id, :tenant, :kind, :account, :partnerType, :partnerId, :amount, :entry, :note, 'ACTIVE', 0,
                            :now, :actor, :now, :actor)
                        """)
                .param("id", id)
                .param("tenant", tenant)
                .param("kind", kind.name())
                .param("account", accountCode)
                .param("partnerType", partnerType.name())
                .param("partnerId", partnerId)
                .param("amount", amount)
                .param("entry", entryId)
                .param("note", note)
                .param("now", now)
                .param("actor", actor)
                .update();
        parts.forEach((itemId, part) -> {
            jdbc.sql("""
                            insert into acc.clearing_line (id, tenant_id, clearing_id, open_item_id, amount, created_at,
                                created_by)
                            values (:id, :tenant, :clearing, :item, :amount, :now, :actor)
                            """)
                    .param("id", Ids.newId())
                    .param("tenant", tenant)
                    .param("clearing", id)
                    .param("item", itemId)
                    .param("amount", part)
                    .param("now", now)
                    .param("actor", actor)
                    .update();
            changeOpenAmount(itemId, part.negate(), now, actor);
        });
        platform.notifyChange(CLEARING_TOPIC, id);
        return id;
    }

    /** Cộng {@code delta} (âm khi khớp, dương khi hủy khớp) vào số còn mở; ràng buộc của bảng chặn ra ngoài {@code [0, amount]}. */
    private void changeOpenAmount(UUID itemId, BigDecimal delta, Timestamp now, UUID actor) {
        int updated = jdbc.sql("""
                        update acc.open_item
                        set open_amount = open_amount + :delta,
                            status = case when open_amount + :delta = 0 then 'CLEARED' else 'OPEN' end,
                            version = version + 1, updated_at = :now, updated_by = :actor
                        where id = :id
                        """)
                .param("delta", delta)
                .param("now", now)
                .param("actor", actor)
                .param("id", itemId)
                .update();
        if (updated != 1) {
            throw new IllegalStateException("Không có khoản mở " + itemId);
        }
        platform.notifyChange(ITEM_TOPIC, itemId);
    }

    /** Khóa độc quyền theo đối tượng, xếp theo id để hai giao dịch nhiều đối tượng không chờ vòng. */
    private void lockPartners(List<UUID> partners) {
        partners.stream().distinct().sorted().forEach(partner -> locks.exclusiveRecord(ITEM_TOPIC + ":" + partner));
    }

    private static Row row(ResultSet row, int n) throws SQLException {
        return new Row(
                row.getObject(1, UUID.class),
                row.getString(2),
                PartnerType.valueOf(row.getString(3)),
                row.getObject(4, UUID.class),
                ItemSide.valueOf(row.getString(5)),
                row.getBigDecimal(6));
    }

    private static NettingItem nettingItem(ResultSet row, int n) throws SQLException {
        return new NettingItem(
                row.getObject(1, UUID.class),
                row.getString(2),
                row.getString(3),
                PartnerType.valueOf(row.getString(4)),
                row.getObject(5, UUID.class),
                ItemSide.valueOf(row.getString(6)),
                row.getBigDecimal(7),
                row.getObject(8, LocalDate.class));
    }

    private static UUID requirePartner(LedgerLine line) {
        return Objects.requireNonNull(line.partnerId(), "partnerId");
    }

    private static UUID actor() {
        return TenantContext.currentUserId().orElse(TenantContext.SYSTEM_USER_ID);
    }

    private static BusinessException notFound(UUID clearingId) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy lần khớp " + clearingId);
    }

    private static void requireNone(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.CLEARING_INVALID, "Lần khớp công nợ không hợp lệ.", violations);
        }
    }

    private static String field(int index, String name) {
        return "items[" + index + "]." + name;
    }
}
