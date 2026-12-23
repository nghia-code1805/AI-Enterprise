package vn.mep.sales.internal.invoice;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.contracts.integration.EInvoiceIssued;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;

/**
 * Ghi trạng thái hóa đơn điện tử của chứng từ đã duyệt (hóa đơn bán, hàng trả lại) và tệp XML bằng JDBC (xem {@link SalesInvoice}). Mỗi lần ghi tăng
 * {@code version} để {@code ETag} đổi; người gọi giữ khóa của chứng từ và nạp lại thực thể ({@code refresh}) sau đó.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class EInvoiceState {

    /** Chứng từ có hóa đơn điện tử: bảng của nó và cột trỏ tới nó ở {@code sal.einvoice_document}. */
    public enum Owner {
        INVOICE("sal.invoice", "invoice_id"),
        SALES_RETURN("sal.sales_return", "sales_return_id");

        private final String table;
        private final String documentColumn;

        Owner(String table, String documentColumn) {
            this.table = table;
            this.documentColumn = documentColumn;
        }
    }

    private final JdbcClient jdbc;
    private final Clock clock;

    EInvoiceState(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Vừa gửi (hoặc gửi lại) việc {@code jobId}. */
    public void pending(Owner owner, UUID id, UUID jobId) {
        update(
                owner,
                "einvoice_status = 'PENDING_ISSUE', einvoice_job_id = :job, einvoice_error = null",
                id,
                spec -> spec.param("job", jobId));
    }

    public void failed(Owner owner, UUID id, String error) {
        update(
                owner,
                "einvoice_status = 'FAILED', einvoice_error = :error",
                id,
                spec -> spec.param("error", error.length() <= 500 ? error : error.substring(0, 500)));
    }

    /** Đã phát hành: ghi số, ngày và tệp XML (nếu có). */
    public void issued(
            Owner owner, UUID id, EInvoiceIssued issued, byte @Nullable [] document, @Nullable String documentSha256) {
        update(
                owner,
                "einvoice_status = 'ISSUED', einvoice_error = null, einvoice_series = :series, einvoice_no = :number,"
                        + " einvoice_date = :issuedOn, einvoice_lookup_code = cast(:lookup as text)"
                        + (owner == Owner.INVOICE ? ", due_date = cast(:issuedOn as date) + payment_term_days" : ""),
                id,
                spec -> spec.param("series", issued.series())
                        .param("number", issued.number())
                        .param("issuedOn", Date.valueOf(issued.issuedOn()))
                        .param("lookup", issued.lookupCode()));
        if (document != null) {
            jdbc.sql("insert into sal.einvoice_document (id, tenant_id, " + owner.documentColumn
                            + ", content, sha256, created_at) values (:id, :tenant, :owner, :content, :sha256, :now)")
                    .param("id", Ids.newId())
                    .param("tenant", TenantContext.requireTenantId())
                    .param("owner", id)
                    .param("content", document)
                    .param("sha256", Objects.requireNonNull(documentSha256, "documentSha256"))
                    .param("now", Timestamp.from(clock.instant()))
                    .update();
        }
    }

    public Optional<byte[]> document(Owner owner, UUID id) {
        return jdbc.sql("select content from sal.einvoice_document where " + owner.documentColumn + " = :id")
                .param("id", id)
                .query((rs, row) -> rs.getBytes("content"))
                .optional();
    }

    private void update(Owner owner, String assignments, UUID id, UnaryOperator<JdbcClient.StatementSpec> parameters) {
        int updated = parameters
                .apply(jdbc.sql("update " + owner.table + " set " + assignments
                        + ", version = version + 1, updated_at = :now, updated_by = :user"
                        + " where id = :id and status = 'APPROVED'"))
                .param("now", Timestamp.from(clock.instant()))
                .param("user", TenantContext.currentUserId().orElse(TenantContext.SYSTEM_USER_ID))
                .param("id", id)
                .update();
        if (updated != 1) {
            throw new IllegalStateException("Chứng từ " + id + " của " + owner.table + " không ở trạng thái đã duyệt.");
        }
    }
}
