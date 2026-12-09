package vn.mep.platform.internal.document;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;

/**
 * Bộ cấp số chứng từ thật ({@code plt.doc_sequence}, mục 9.4 và 12.2): số có dạng {@code <mã loại>-<năm>-<6 chữ số>}, ví dụ
 * {@code PXK-2026-000123}, liên tục và không hở.
 * <p>
 * <b>Cách cấp.</b> Một câu {@code insert … on conflict (tenant_id, document_type, doc_year) do update set last_value =
 * last_value + 1 … returning} tăng bộ đếm và đọc lại giá trị mới trong một bước. Dòng bộ đếm bị khóa cho tới khi transaction
 * duyệt kết thúc, nên hai lần duyệt đồng thời của cùng (tenant, loại, năm) xếp hàng và nhận hai số liên tiếp; duyệt lỗi và rollback
 * thì bộ đếm lùi theo, số không bị mất. Đánh đổi có chủ ý: các lần duyệt cùng loại, cùng năm của một tenant nối đuôi nhau
 * (quy mô vài trăm lần mỗi ngày vẫn nhẹ); tenant khác và loại khác không chờ nhau.
 * <p>
 * <b>Năm</b> là năm của ngày chứng từ, không phải ngày duyệt: chứng từ lập tháng 12 mà duyệt tháng 1 vẫn mang năm cũ, nên dãy số
 * của năm cũ còn mở sau 31/12. Quá 999999 số trong một năm thì số tự dài ra (không cắt, không quay vòng).
 * <p>
 * Phải gọi trong transaction đang chạy, dưới {@code TenantContext} của tenant chứng từ: ngoài transaction RLS từ chối
 * {@code insert}, nên kiểm sớm để báo lỗi rõ hơn.
 */
@Component
class DatabaseDocumentNumberAllocator implements DocumentNumberAllocator {

    private static final String SEQUENCE_DIGITS = "%06d";
    // Khớp check doc_sequence_year_ck của migration.
    private static final int MIN_YEAR = 1900;
    private static final int MAX_YEAR = 9999;

    private final JdbcClient jdbc;
    private final Clock clock;

    DatabaseDocumentNumberAllocator(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public String allocate(UUID tenantId, String documentType, String numberPrefix, LocalDate docDate) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(
                    "Cấp số chứng từ phải chạy trong transaction duyệt: ngoài transaction bộ đếm"
                            + " không được khóa và số cấp ra không rollback theo.");
        }
        if (!DocumentEntity.NUMBER_PREFIX_FORMAT.matcher(numberPrefix).matches()) {
            throw new IllegalStateException("Mã loại đứng đầu số chứng từ của " + documentType + " phải khớp "
                    + DocumentEntity.NUMBER_PREFIX_FORMAT + ", nhận \"" + numberPrefix + "\".");
        }
        int year = docDate.getYear();
        if (year < MIN_YEAR || year > MAX_YEAR) {
            throw new BusinessException(
                    DocumentErrorCode.NUMBERING_UNAVAILABLE,
                    "Ngày chứng từ " + docDate + " nằm ngoài khoảng năm " + MIN_YEAR + "–" + MAX_YEAR
                            + " nên không cấp được số chứng từ. Kiểm tra lại ngày chứng từ.");
        }
        UUID actor = TenantContext.currentUserId().orElse(TenantContext.SYSTEM_USER_ID);
        Timestamp now = Timestamp.from(clock.instant());
        Long next = jdbc.sql("""
                        insert into plt.doc_sequence (id, tenant_id, document_type, doc_year, last_value, version,
                            created_at, created_by, updated_at, updated_by)
                        values (:id, :tenant, :type, :year, 1, 0, :now, :actor, :now, :actor)
                        on conflict (tenant_id, document_type, doc_year) do update
                            set last_value = plt.doc_sequence.last_value + 1,
                                version = plt.doc_sequence.version + 1,
                                updated_at = excluded.updated_at,
                                updated_by = excluded.updated_by
                        returning last_value
                        """)
                .param("id", Ids.newId())
                .param("tenant", tenantId)
                .param("type", documentType)
                .param("year", year)
                .param("now", now)
                .param("actor", actor)
                .query(Long.class)
                .single();
        String number = numberPrefix + "-" + year + "-" + String.format(Locale.ROOT, SEQUENCE_DIGITS, next);
        if (number.length() > DocumentEntity.DOC_NO_MAX_LENGTH) {
            // Ném trong transaction duyệt nên bộ đếm vừa tăng cũng rollback.
            throw new BusinessException(
                    DocumentErrorCode.NUMBERING_UNAVAILABLE,
                    "Dãy số chứng từ " + documentType + " năm " + year
                            + " đã quá giới hạn độ dài của số chứng từ. Liên hệ bộ phận hỗ trợ.");
        }
        return number;
    }
}
