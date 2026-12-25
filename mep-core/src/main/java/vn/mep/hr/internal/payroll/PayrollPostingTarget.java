package vn.mep.hr.internal.payroll;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.DocumentPostingTarget;

/**
 * Cổng "Đã ghi sổ" của bảng lương và phiếu đảo (ADR 0033, ADR 0058): bộ hạch toán gọi một lần mỗi bút toán, trong transaction ghi bút toán
 * đó. Hai bút toán ghi ở hai transaction nên đếm ở dòng bảng lương; đủ số phải chờ thì mới {@code POSTED}.
 */
@Component
class PayrollPostingTarget implements DocumentPostingTarget {

    private final PayrollRepository payrolls;
    private final DocumentLifecycle lifecycle;
    private final PlatformApi platform;
    private final JdbcClient jdbc;

    PayrollPostingTarget(
            PayrollRepository payrolls, DocumentLifecycle lifecycle, PlatformApi platform, JdbcClient jdbc) {
        this.payrolls = payrolls;
        this.lifecycle = lifecycle;
        this.platform = platform;
        this.jdbc = jdbc;
    }

    @Override
    public String documentType() {
        return Payroll.DOCUMENT_TYPE;
    }

    @Override
    @Transactional
    public void markPosted(UUID documentId) {
        // Câu lệnh này khóa dòng: transaction của bút toán kia chờ rồi thấy số đã tăng.
        boolean complete = jdbc.sql("""
                        update hr.payroll set posted_entries = posted_entries + 1
                        where id = :id returning posted_entries = expected_entries
                        """)
                .param("id", documentId)
                .query(Boolean.class)
                .optional()
                .orElseThrow(() -> new IllegalStateException("Không có bảng lương " + documentId + " để đặt POSTED."));
        if (complete) {
            Payroll payroll = payrolls.findForUpdate(documentId).orElseThrow();
            lifecycle.markPosted(payroll);
            payrolls.saveAndFlush(payroll);
            platform.notifyChange(PayrollService.TOPIC, documentId);
        }
    }
}
