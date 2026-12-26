package vn.mep.accounting.internal.openitem;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.purchasing.SupplierInvoiceReversalCheck;

/** Hóa đơn mua đã trả tiền, khớp tay hoặc bù trừ, dù một phần, thì chưa đảo được (ADR 0068). */
@Component
class SettledInvoiceCheck implements SupplierInvoiceReversalCheck {

    private final JdbcClient jdbc;

    SettledInvoiceCheck(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<String> problemsOf(Invoice invoice) {
        boolean settled =
                jdbc.sql("""
                        select exists (select 1 from acc.open_item
                                       where source_doc_type = 'SUPPLIER_INVOICE' and source_doc_id = :id
                                         and open_amount < amount)
                        """).param("id", invoice.id()).query(Boolean.class).single();
        return settled
                ? List.of("Hóa đơn đã trả tiền hoặc bù trừ; đảo phiếu chi hoặc hủy lần khớp công nợ trước.")
                : List.of();
    }
}
