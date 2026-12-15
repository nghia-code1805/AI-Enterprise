package vn.mep.accounting.internal.openitem;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.accounting.internal.gl.PostedEntryListener;
import vn.mep.accounting.internal.gl.SettledDocument;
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
 *   <li>{@link #clearManually}, {@link #cancel}: khớp tay và hủy lần khớp.</li>
 * </ul>
 * Mọi thao tác giữ khóa advisory độc quyền theo đối tượng ({@code AccountingLocks.exclusiveRecord}, xếp theo id, nên hai lần
 * ghi nhiều đối tượng không chờ vòng): đây là chỗ xếp hàng, rồi mới khóa các khoản mở {@code FOR UPDATE} và đọc số còn mở. Khi
 * ghi sổ, khóa đối tượng đến sau khóa chia sẻ của cây tài khoản và khóa kỳ (thứ tự ở {@code AccountingLocks}); thao tác khớp tay
 * và hủy không ghi sổ nên không đụng hai khóa đó. Lát bù trừ (gọi ghi sổ) phải theo đúng thứ tự này. Không kiểm quyền: người gọi đã kiểm (ghi sổ, hoặc
 * {@link OpenItemService}). Chạy trong transaction của người gọi.
 */
@Component
public class OpenItemBook implements PostedEntryListener {

    static final String ITEM_TOPIC = "acc.open_item";
    static final String CLEARING_TOPIC = "acc.clearing";

    /** Một phần của lần khớp tay: khoản mở và số khớp. */
    public record Part(UUID openItemId, BigDecimal amount) {}

    private record Row(
            UUID id,
            String accountCode,
            PartnerType partnerType,
            UUID partnerId,
            ItemSide side,
            BigDecimal openAmount) {}

    private static final String ROW_COLUMNS = "id, account_code, partner_type, partner_id, side, open_amount";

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
        for (PostedLine line : entry.lines()) {
            PartnerType expected = GeneralLedger.receivablePartnerOf(line.systemCode());
            LedgerLine ledgerLine = line.line();
            // Bút toán thường đã bị GeneralLedger buộc có đối tượng đúng loại; bút toán đảo của bút toán ghi trước ADR
            // 0034
            // có thể không có, khi đó dòng không sinh khoản mở.
            if (expected != null && ledgerLine.partnerId() != null && ledgerLine.partnerType() == expected) {
                tracked.add(line);
            }
        }
        if (tracked.isEmpty()) {
            return;
        }
        lockPartners(tracked.stream().map(line -> requirePartner(line.line())).toList());
        List<Row> items = new ArrayList<>(tracked.size());
        for (PostedLine line : tracked) {
            items.add(insertItem(entry.entryId(), posting, line));
        }
        UUID reversalOf = posting.reversalOfEntryId();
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
                        "source_doc_type = :refType and source_doc_id = :refId",
                        Map.of("refType", settles.docType(), "refId", settles.docId()),
                        "due_date nulls last, doc_date, id");
            }
            if (remaining.signum() > 0) {
                match(
                        item,
                        remaining,
                        ClearingKind.REFERENCE,
                        entry.entryId(),
                        "settles_doc_type = :refType and settles_doc_id = :refId",
                        Map.of("refType", posting.sourceDocType(), "refId", posting.sourceDocId()),
                        "doc_date, id");
            }
        }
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

    private Row insertItem(UUID entryId, LedgerPosting posting, PostedLine line) {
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
                .param("docDate", posting.entryDate())
                .param("dueDate", posting.dueDate())
                .param("docType", posting.sourceDocType())
                .param("docId", posting.sourceDocId())
                .param("docNo", posting.sourceDocNo())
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
