package vn.mep.platform.internal.importing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Lô nhập danh mục, ánh xạ {@code plt.import_batch} (ADR 0030). Mã băm, loại và tệp không đổi sau khi nạp. */
@Entity
@Table(schema = "plt", name = "import_batch")
@AuditTrail
public class ImportBatch extends TenantEntity {

    @Column(name = "kind", nullable = false, updatable = false, length = 20)
    private String kind;

    @Column(name = "file_name", nullable = false, updatable = false, length = 255)
    private String fileName;

    @Enumerated(EnumType.STRING)
    @Column(name = "file_format", nullable = false, updatable = false)
    private ImportFormat fileFormat;

    @Column(name = "content_hash", nullable = false, updatable = false, length = 64)
    private String contentHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private ImportBatchStatus status;

    @Column(name = "total_rows", nullable = false, updatable = false)
    private int totalRows;

    @Column(name = "error_rows", nullable = false)
    private int errorRows;

    @Column(name = "committed_at")
    private @Nullable Instant committedAt;

    @Column(name = "committed_by")
    private @Nullable UUID committedBy;

    protected ImportBatch() {}

    ImportBatch(
            String kind, String fileName, ImportFormat fileFormat, String contentHash, int totalRows, int errorRows) {
        this.kind = kind;
        this.fileName = fileName;
        this.fileFormat = fileFormat;
        this.contentHash = contentHash;
        this.status = ImportBatchStatus.STAGED;
        this.totalRows = totalRows;
        this.errorRows = errorRows;
    }

    /** Ghi chính thức: chỉ khi còn ở vùng tạm và không còn dòng lỗi (kiểm ở service, đây là lớp phòng thủ cuối). */
    void markCommitted(UUID by, Instant at) {
        if (status != ImportBatchStatus.STAGED || errorRows != 0) {
            throw new IllegalStateException("Lô nhập " + getId() + " không ghi được ở trạng thái " + status);
        }
        this.status = ImportBatchStatus.COMMITTED;
        this.committedBy = by;
        this.committedAt = at;
    }

    void markCancelled() {
        if (status != ImportBatchStatus.STAGED) {
            throw new IllegalStateException("Lô nhập " + getId() + " không hủy được ở trạng thái " + status);
        }
        this.status = ImportBatchStatus.CANCELLED;
    }

    public String getKind() {
        return kind;
    }

    public String getFileName() {
        return fileName;
    }

    public ImportFormat getFileFormat() {
        return fileFormat;
    }

    public String getContentHash() {
        return contentHash;
    }

    public ImportBatchStatus getStatus() {
        return status;
    }

    public int getTotalRows() {
        return totalRows;
    }

    public int getErrorRows() {
        return errorRows;
    }

    public @Nullable Instant getCommittedAt() {
        return committedAt;
    }

    public @Nullable UUID getCommittedBy() {
        return committedBy;
    }
}
