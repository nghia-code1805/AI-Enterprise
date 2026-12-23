package vn.mep.sales.internal.invoice;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.contracts.integration.EInvoiceIssued;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;

/**
 * Ghi trạng thái hóa đơn điện tử của hóa đơn bán đã duyệt và tệp XML bằng JDBC (xem {@link SalesInvoice}). Mỗi lần ghi tăng
 * {@code version} để {@code ETag} đổi; người gọi giữ khóa của hóa đơn và nạp lại thực thể ({@code refresh}) sau đó.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class EInvoiceState {

    private final JdbcClient jdbc;
    private final Clock clock;

    EInvoiceState(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    void pending(UUID invoiceId, UUID jobId) {
        update(
                "einvoice_status = 'PENDING_ISSUE', einvoice_job_id = :job, einvoice_error = null",
                invoiceId,
                spec -> spec.param("job", jobId));
    }

    void failed(UUID invoiceId, String error) {
        update(
                "einvoice_status = 'FAILED', einvoice_error = :error",
                invoiceId,
                spec -> spec.param("error", error.length() <= 500 ? error : error.substring(0, 500)));
    }

    void issued(UUID invoiceId, EInvoiceIssued issued, LocalDate dueDate) {
        update(
                "einvoice_status = 'ISSUED', einvoice_error = null, einvoice_series = :series, einvoice_no = :number,"
                        + " einvoice_date = :issuedOn, einvoice_lookup_code = cast(:lookup as text), due_date = :dueDate",
                invoiceId,
                spec -> spec.param("series", issued.series())
                        .param("number", issued.number())
                        .param("issuedOn", Date.valueOf(issued.issuedOn()))
                        .param("lookup", issued.lookupCode())
                        .param("dueDate", Date.valueOf(dueDate)));
    }

    void storeDocument(UUID invoiceId, byte[] content, String sha256) {
        jdbc.sql("""
                        insert into sal.einvoice_document (id, tenant_id, invoice_id, content, sha256, created_at)
                        values (:id, :tenant, :invoice, :content, :sha256, :now)
                        """)
                .param("id", Ids.newId())
                .param("tenant", TenantContext.requireTenantId())
                .param("invoice", invoiceId)
                .param("content", content)
                .param("sha256", sha256)
                .param("now", Timestamp.from(clock.instant()))
                .update();
    }

    Optional<byte[]> document(UUID invoiceId) {
        return jdbc.sql("select content from sal.einvoice_document where invoice_id = :invoice")
                .param("invoice", invoiceId)
                .query((rs, row) -> rs.getBytes("content"))
                .optional();
    }

    private void update(
            String assignments, UUID invoiceId, java.util.function.UnaryOperator<JdbcClient.StatementSpec> parameters) {
        int updated = parameters
                .apply(jdbc.sql("update sal.invoice set " + assignments
                        + ", version = version + 1, updated_at = :now, updated_by = :user"
                        + " where id = :id and status = 'APPROVED'"))
                .param("now", Timestamp.from(clock.instant()))
                .param("user", TenantContext.currentUserId().orElse(TenantContext.SYSTEM_USER_ID))
                .param("id", invoiceId)
                .update();
        if (updated != 1) {
            throw new IllegalStateException("Hóa đơn bán " + invoiceId + " không ở trạng thái đã duyệt.");
        }
    }
}
