package vn.mep.accounting.internal.openitem;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.finance.PartnerBalances;

/** Cài cổng {@link PartnerBalances} của {@code finance} từ {@code acc.open_item}. */
@Component
class OpenItemPartnerBalances implements PartnerBalances {

    private final JdbcClient jdbc;
    private final OpenItemBook book;

    OpenItemPartnerBalances(JdbcClient jdbc, OpenItemBook book) {
        this.jdbc = jdbc;
        this.book = book;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Item> openItems(Side side, UUID partnerId, Collection<String> byDocument) {
        return bound(side, partnerId, """
                        select case when by_doc then source_doc_type else :openItem end as settle_type, settle_id,
                            source_doc_type, source_doc_id, case when count(distinct source_doc_no) = 1 then min(source_doc_no) end as doc_no,
                            min(doc_date) as doc_date, min(due_date) as due_date, sum(open_amount) as open_amount
                        from (select i.*, source_doc_type = any (:byDocument) as by_doc,
                                case when source_doc_type = any (:byDocument) then source_doc_id else id end as settle_id
                        """, """
                        ) i group by by_doc, settle_id, source_doc_type, source_doc_id
                        order by min(due_date) nulls last, min(doc_date), settle_id
                        """)
                .param("openItem", OPEN_ITEM)
                .param("byDocument", byDocument.toArray(String[]::new))
                .query((rs, n) -> new Item(
                        rs.getString("settle_type"),
                        rs.getObject("settle_id", UUID.class),
                        rs.getString("source_doc_type"),
                        rs.getObject("source_doc_id", UUID.class),
                        rs.getString("doc_no"),
                        rs.getObject("doc_date", LocalDate.class),
                        rs.getObject("due_date", LocalDate.class),
                        rs.getBigDecimal("open_amount")))
                .list();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal total(Side side, UUID partnerId) {
        return bound(side, partnerId, "select coalesce(sum(open_amount), 0)", "")
                .query(BigDecimal.class)
                .single();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Target targetOf(String docType, UUID docId) {
        if (docType.equals(OPEN_ITEM)) {
            return new Target(docId, true);
        }
        UUID latest = book.latestOf(docType, docId);
        return new Target(
                latest,
                jdbc.sql(
                                "select exists (select 1 from acc.open_item where source_doc_type = :type and source_doc_id = :id)")
                        .param("type", docType)
                        .param("id", latest)
                        .query(Boolean.class)
                        .single());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, Source> sourcesOf(Collection<UUID> openItemIds) {
        if (openItemIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Source> found = new HashMap<>();
        jdbc.sql("""
                        select id, source_doc_type, source_doc_id, source_doc_no, doc_date, due_date
                        from acc.open_item where id = any (:ids)
                        """).param("ids", openItemIds.toArray(UUID[]::new)).query(rs -> {
            found.put(
                    rs.getObject("id", UUID.class),
                    new Source(
                            rs.getString("source_doc_type"),
                            rs.getObject("source_doc_id", UUID.class),
                            rs.getString("source_doc_no"),
                            rs.getObject("doc_date", LocalDate.class),
                            rs.getObject("due_date", LocalDate.class)));
        });
        return found;
    }

    private JdbcClient.StatementSpec bound(Side side, UUID partnerId, String select, String rest) {
        boolean customer = side == Side.CUSTOMER_DEBT || side == Side.CUSTOMER_CREDIT;
        boolean debit = side == Side.CUSTOMER_DEBT || side == Side.SUPPLIER_CREDIT;
        return jdbc.sql(select
                        + " from acc.open_item i where partner_type = :partnerType and partner_id = :partner"
                        + " and system_code = :account and status = 'OPEN' and side = :side "
                        + rest)
                .param("partnerType", customer ? "CUSTOMER" : "SUPPLIER")
                .param("partner", partnerId)
                .param("account", customer ? "131" : "331")
                .param("side", debit ? "DEBIT" : "CREDIT");
    }
}
