package vn.mep.purchasing.internal.creditnote;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.purchasing.SupplierInvoiceReversalCheck;

/** Hóa đơn mua còn chứng từ giảm công nợ đang chờ duyệt hoặc còn hiệu lực thì chưa đảo được (ADR 0068). */
@Component
class CreditedInvoiceCheck implements SupplierInvoiceReversalCheck {

    private final JdbcClient jdbc;

    CreditedInvoiceCheck(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<String> problemsOf(Invoice invoice) {
        return jdbc.sql("""
                        select coalesce(n.doc_no, 'chờ duyệt của hóa đơn điều chỉnh ' || n.invoice_no)
                        from pur.supplier_credit_note n
                        where n.supplier_invoice_id = :id and n.reversal_of_id is null and n.status <> 'DRAFT'
                          and not exists (select 1 from pur.supplier_credit_note r
                                          where r.reversal_of_id = n.id and r.status in ('APPROVED', 'POSTED'))
                        order by n.doc_date, n.id
                        """).param("id", invoice.id()).query(String.class).list().stream()
                .map(note -> "Hóa đơn còn chứng từ giảm công nợ " + note + "; đảo hoặc trả nó về nháp trước.")
                .toList();
    }
}
