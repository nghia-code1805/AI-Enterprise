package vn.mep.sales.internal.invoice;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.contracts.integration.EInvoiceIssueRequest;
import vn.mep.contracts.integration.EInvoiceIssued;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.sales.internal.SalesErrorCode;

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

    /** Hóa đơn thay thế giữ hạn thu của hóa đơn cũ: sửa hóa đơn không cho khách thêm ngày nợ (TK-163). */
    private static final String DUE_DATE =
            ", due_date = coalesce((select o.due_date from sal.invoice o where o.id = invoice.replaces_id),"
                    + " cast(:issuedOn as date) + payment_term_days)";

    private final JdbcClient jdbc;
    private final Clock clock;

    EInvoiceState(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * Vừa gửi (hoặc gửi lại) việc {@code jobId}.
     *
     * @param buyer người mua trong nội dung vừa gửi, giữ lại làm bản chụp; {@code null} khi gửi lại đúng việc cũ, tức nội dung cũ
     */
    public void pending(Owner owner, UUID id, UUID jobId, EInvoiceIssueRequest.@Nullable Party buyer) {
        update(
                owner,
                "einvoice_status = 'PENDING_ISSUE', einvoice_job_id = :job, einvoice_error = null"
                        + (buyer == null
                                ? ""
                                : ", buyer_name = :buyerName, buyer_tax_code = cast(:buyerTaxCode as text),"
                                        + " buyer_address = cast(:buyerAddress as text)"),
                id,
                spec -> buyer == null
                        ? spec.param("job", jobId)
                        : spec.param("job", jobId)
                                .param("buyerName", buyer.name())
                                .param("buyerTaxCode", buyer.taxCode())
                                .param("buyerAddress", buyer.address()));
    }

    /**
     * Chứng từ đang ở trạng thái có thể xét hủy: phát hành lỗi và chưa hủy.
     *
     * @throws BusinessException {@code NOT_CANCELLABLE}
     */
    public static void requireCancellable(@Nullable EInvoiceStatus status, @Nullable Instant cancelledAt) {
        if (cancelledAt != null) {
            throw notCancellable("Chứng từ đã hủy.");
        }
        if (status != EInvoiceStatus.FAILED) {
            throw notCancellable(
                    status == EInvoiceStatus.ISSUED
                            ? "Hóa đơn điện tử đã phát hành, không hủy được. Dùng hóa đơn thay thế, trả lại hoặc giảm giá."
                            : "Chỉ hủy được chứng từ đã duyệt mà bị từ chối phát hành.");
        }
    }

    /** @throws BusinessException {@code NOT_CANCELLABLE} khi chưa chắc hệ thống ngoài không phát hành ({@code IntegrationJobs}) */
    public static void requireRejected(boolean rejected) {
        if (!rejected) {
            throw notCancellable(
                    "Chưa có kết quả từ chối: hóa đơn chưa gửi tới nơi, có thể đã phát hành mà hệ thống chưa biết. Bấm"
                            + " gửi lại thay vì hủy.");
        }
    }

    private static BusinessException notCancellable(String detail) {
        return new BusinessException(SalesErrorCode.NOT_CANCELLABLE, detail);
    }

    /** Hủy chứng từ đã bị từ chối phát hành dứt khoát (ADR 0069); chứng từ ở lại {@code APPROVED}, giữ số, không có bút toán. */
    public void cancelled(Owner owner, UUID id, String reason) {
        update(
                owner,
                "cancelled_at = :now, cancelled_by = :user, cancel_reason = :reason",
                id,
                spec -> spec.param("reason", reason));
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
                        + (owner == Owner.INVOICE ? DUE_DATE : ""),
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
