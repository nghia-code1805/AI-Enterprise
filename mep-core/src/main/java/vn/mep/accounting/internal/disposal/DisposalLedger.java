package vn.mep.accounting.internal.disposal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Đọc sổ cái cho hóa đơn gắn vào chứng từ ghi giảm (ADR 0070): tìm hóa đơn, tính lãi, lỗ, và cách trình bày B02, B03. Không gọi {@code sales} hay
 * {@code purchasing}. Chạy trong transaction của người gọi.
 */
@Repository
public class DisposalLedger {

    /** Hóa đơn trên sổ cái: bút toán của chính nó. */
    record Booked(UUID docId, UUID entryId, boolean reversed, boolean hasAccount) {}

    /**
     * {@code doc}: hóa đơn đang gắn và mọi hóa đơn cùng chuỗi thay thế, trước lẫn sau nó. {@code entry}: bút toán của chúng và bút toán đảo. Chuỗi
     * phải đủ cả hai chiều vì hóa đơn mới là nguồn của cả bút toán đảo hóa đơn cũ.
     */
    private static final String LINKED = """
            with recursive doc(disposal_id, link_id, doc_type, doc_id) as (
                select i.asset_disposal_id, i.id, i.doc_type, i.doc_id
                from acc.asset_disposal_invoice i where i.removed_at is null
                union
                select d.disposal_id, d.link_id, d.doc_type, case when r.doc_id = d.doc_id then r.replaced_by_id else r.doc_id end
                from doc d join acc.replaced_document r on r.doc_type = d.doc_type and d.doc_id in (r.doc_id, r.replaced_by_id)
            ), own as (
                select d.disposal_id, d.link_id, e.id as entry_id, e.entry_date
                from doc d join acc.journal_entry e on e.source_doc_type = d.doc_type and e.source_doc_id = d.doc_id
            ), entry as (
                select disposal_id, link_id, entry_id, entry_date from own
                union
                select o.disposal_id, o.link_id, r.id, r.entry_date
                from own o join acc.journal_entry r on r.reversal_of_id = o.entry_id
            )
            """;

    private static final String CHAIN = """
            with recursive chain(doc_id) as (
                select cast(:id as uuid)
                union
                select case when r.doc_id = c.doc_id then r.replaced_by_id else r.doc_id end
                from chain c join acc.replaced_document r on r.doc_type = :type and c.doc_id in (r.doc_id, r.replaced_by_id)
            )
            """;

    private final JdbcClient jdbc;

    DisposalLedger(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Hóa đơn đã vào sổ cái theo số chứng từ nội bộ. Sổ cái ghi số hóa đơn điện tử cho hóa đơn bán, nên số nội bộ đọc từ sự kiện. */
    @Transactional(propagation = Propagation.MANDATORY)
    Optional<Booked> booked(DisposalInvoiceType type, String docNo) {
        String numbered = type == DisposalInvoiceType.SALES_INVOICE
                ? " join acc.posting_event p on p.journal_entry_id = e.id and p.payload ->> 'internalNo' = :docNo"
                : "";
        String condition = type == DisposalInvoiceType.SALES_INVOICE ? "" : " and e.source_doc_no = :docNo";
        return jdbc.sql("select e.source_doc_id, e.id,"
                        + " exists (select 1 from acc.journal_entry r where r.reversal_of_id = e.id) as reversed,"
                        + " exists (select 1 from acc.journal_line l where l.journal_entry_id = e.id"
                        + " and starts_with(l.account_code, :account)) as has_account from acc.journal_entry e"
                        + numbered
                        + " where e.source_doc_type = :type and e.source_type = 'EVENT' and e.reversal_of_id is null"
                        + condition)
                .param("docNo", docNo)
                .param("account", type.account())
                .param("type", type.name())
                .query((rs, row) -> new Booked(
                        rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getBoolean(3), rs.getBoolean(4)))
                .optional();
    }

    /** Hóa đơn đầu tiên của chuỗi thay thế chứa {@code docId}: không đổi khi chuỗi dài thêm. */
    @Transactional(propagation = Propagation.MANDATORY)
    UUID firstOfChain(DisposalInvoiceType type, UUID docId) {
        return jdbc.sql(CHAIN + """
                        select c.doc_id from chain c where not exists (
                            select 1 from acc.replaced_document r where r.doc_type = :type and r.replaced_by_id = c.doc_id)
                        """)
                .param("id", docId)
                .param("type", type.name())
                .query(UUID.class)
                .single();
    }

    /** Số của chứng từ ghi giảm đang gắn một hóa đơn trong chuỗi của {@code docId}. */
    @Transactional(propagation = Propagation.MANDATORY)
    Optional<String> attachedTo(DisposalInvoiceType type, UUID docId) {
        return jdbc.sql(CHAIN + """
                        select d.doc_no from acc.asset_disposal_invoice i join acc.asset_disposal d on d.id = i.asset_disposal_id
                        where i.removed_at is null and i.doc_type = :type and i.doc_id in (select doc_id from chain)
                        """)
                .param("id", docId)
                .param("type", type.name())
                .query(String.class)
                .optional();
    }

    /** Ngày của mọi bút toán thuộc chuỗi hóa đơn, kể cả bút toán đảo: gắn hay gỡ làm đổi báo cáo của các kỳ này. */
    @Transactional(propagation = Propagation.MANDATORY)
    List<LocalDate> entryDates(DisposalInvoiceType type, UUID docId) {
        return jdbc.sql(CHAIN + """
                        , own as (select e.id, e.entry_date from acc.journal_entry e
                                  where e.source_doc_type = :type and e.source_doc_id in (select doc_id from chain))
                        select entry_date from own
                        union
                        select r.entry_date from own o join acc.journal_entry r on r.reversal_of_id = o.id
                        order by 1
                        """)
                .param("id", docId)
                .param("type", type.name())
                .query(LocalDate.class)
                .list();
    }

    /** Hóa đơn đang gắn vào chứng từ ghi giảm, kèm số tiền trên sổ cái. */
    @Transactional(propagation = Propagation.MANDATORY)
    List<AssetDisposalDetail.Invoice> invoicesOf(UUID disposalId) {
        return jdbc.sql(LINKED + """
                        select i.id, i.doc_type, i.doc_id, i.doc_no,
                            coalesce((select sum(case when i.doc_type = 'SALES_INVOICE' then l.credit - l.debit else l.debit - l.credit end)
                                from entry n join acc.journal_line l on l.journal_entry_id = n.entry_id
                                where n.link_id = i.id
                                  and starts_with(l.account_code, case when i.doc_type = 'SALES_INVOICE' then '711' else '811' end)), 0),
                            i.doc_type = 'SUPPLIER_INVOICE' and exists (
                                select 1 from own o join acc.journal_entry r on r.reversal_of_id = o.entry_id where o.link_id = i.id),
                            (select d.doc_id from doc d where d.link_id = i.id and not exists (
                                select 1 from acc.replaced_document r where r.doc_type = d.doc_type and r.doc_id = d.doc_id))
                        from acc.asset_disposal_invoice i
                        where i.asset_disposal_id = :disposal and i.removed_at is null
                        order by i.created_at, i.id
                        """)
                .param("disposal", disposalId)
                .query((rs, row) -> new AssetDisposalDetail.Invoice(
                        rs.getObject(1, UUID.class),
                        DisposalInvoiceType.valueOf(rs.getString(2)),
                        rs.getObject(3, UUID.class),
                        rs.getString(4),
                        rs.getBigDecimal(5),
                        rs.getBoolean(6),
                        rs.getObject(7, UUID.class)))
                .list();
    }

    /**
     * Phần trùng giữa thu nhập 711 và chi phí 811 của từng lần ghi giảm trong khoảng ngày: B02 trừ nó ở cả chỉ tiêu 31 và 32, nên lợi nhuận khác
     * không đổi.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal nettedOtherResult(LocalDate from, LocalDate to) {
        return jdbc.sql(LINKED + """
                        , disposal as (
                            select distinct d.disposal_id, e.id as entry_id, e.entry_date
                            from doc d join acc.journal_entry e on e.source_doc_type = 'ASSET_DISPOSAL' and e.source_doc_id = d.disposal_id
                        ), movement as (
                            select disposal_id, entry_id, entry_date from entry
                            union select disposal_id, entry_id, entry_date from disposal
                            union select d.disposal_id, r.id, r.entry_date
                                  from disposal d join acc.journal_entry r on r.reversal_of_id = d.entry_id
                        )
                        select coalesce(sum(least(income, cost)), 0) from (
                            select m.disposal_id,
                                sum(case when starts_with(l.account_code, '711') then l.credit - l.debit else 0 end) as income,
                                sum(case when starts_with(l.account_code, '811') then l.debit - l.credit else 0 end) as cost
                            from movement m join acc.journal_line l on l.journal_entry_id = m.entry_id
                            where m.entry_date between :from and :to
                            group by m.disposal_id) t
                        where income > 0 and cost > 0
                        """)
                .param("from", from)
                .param("to", to)
                .query(BigDecimal.class)
                .single();
    }

    /**
     * Dòng công nợ của phiếu thu, phiếu chi (và phiếu đảo của chúng) trong khoảng ngày mà nêu đích danh hóa đơn đang gắn: B03 đưa chúng vào chỉ
     * tiêu 22. Hóa đơn mua chỉ tính khi mọi chi phí của nó là 811; tiền có trước ngày hóa đơn giữ chỗ cũ.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Set<UUID> cashLines(LocalDate from, LocalDate to) {
        return new HashSet<>(jdbc.sql(LINKED + """
                        , billed as (
                            select d.doc_type, d.doc_id, e.entry_date
                            from doc d join acc.journal_entry e on e.source_doc_type = d.doc_type and e.source_doc_id = d.doc_id
                            where e.reversal_of_id is null and (d.doc_type = 'SALES_INVOICE' or not exists (
                                select 1 from acc.journal_line l where l.journal_entry_id = e.id and l.debit > 0
                                  and not starts_with(l.account_code, '811') and not starts_with(l.account_code, '133')))
                        ), paid as (
                            select e.id as entry_id, e.entry_date, l.id as line_id, l.line_no
                            from billed b
                            join acc.open_item i on i.settles_doc_type = b.doc_type and i.settles_doc_id = b.doc_id
                            join acc.journal_entry e on e.id = i.journal_entry_id
                            join acc.journal_line l on l.id = i.journal_line_id
                            where e.entry_date >= b.entry_date
                        )
                        select line_id from paid where entry_date between :from and :to
                        union
                        select l.id from paid p
                        join acc.journal_entry r on r.reversal_of_id = p.entry_id
                        join acc.journal_line l on l.journal_entry_id = r.id and l.line_no = p.line_no
                        where r.entry_date between :from and :to
                        """)
                .param("from", from)
                .param("to", to)
                .query(UUID.class)
                .list());
    }
}
