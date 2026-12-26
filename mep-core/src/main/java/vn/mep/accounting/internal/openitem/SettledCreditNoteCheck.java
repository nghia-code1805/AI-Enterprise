package vn.mep.accounting.internal.openitem;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.purchasing.SupplierCreditNoteReversalCheck;

/**
 * Khoản nợ âm của chứng từ giảm công nợ đã khớp tay, bù trừ hoặc được nhà cung cấp hoàn tiền thì chưa đảo được (ADR 0068). Phần đã đóng hóa
 * đơn gốc không tính: bút toán đảo tự mở lại.
 */
@Component
class SettledCreditNoteCheck implements SupplierCreditNoteReversalCheck {

    private final JdbcClient jdbc;

    SettledCreditNoteCheck(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<String> problemsOf(UUID creditNoteId) {
        List<String> problems = new ArrayList<>();
        if (exists("""
                select exists (select 1 from acc.clearing c
                                   join acc.clearing_line l on l.clearing_id = c.id
                                   join acc.open_item i on i.id = l.open_item_id
                               where c.status = 'ACTIVE' and c.kind in ('MANUAL', 'NETTING')
                                 and i.source_doc_type = 'SUPPLIER_CREDIT_NOTE' and i.source_doc_id = :id)
                """, creditNoteId)) {
            problems.add("Công nợ của chứng từ đã khớp tay hoặc bù trừ; hủy lần khớp đó trước.");
        }
        if (exists("""
                select exists (select 1 from acc.clearing c
                                   join acc.clearing_line l on l.clearing_id = c.id
                                   join acc.open_item i on i.id = l.open_item_id
                               where c.status = 'ACTIVE' and c.kind = 'REFERENCE'
                                 and i.settles_doc_type = 'SUPPLIER_CREDIT_NOTE' and i.settles_doc_id = :id)
                """, creditNoteId)) {
            problems.add("Nhà cung cấp đã hoàn tiền của chứng từ; đảo phiếu thu trước.");
        }
        return problems;
    }

    private boolean exists(String sql, UUID id) {
        return jdbc.sql(sql).param("id", id).query(Boolean.class).single();
    }
}
