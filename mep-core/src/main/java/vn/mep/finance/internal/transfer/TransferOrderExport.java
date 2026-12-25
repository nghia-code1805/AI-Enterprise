package vn.mep.finance.internal.transfer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import vn.mep.platform.kernel.TenantEntity;

/** Một lần xuất tệp của lệnh, ánh xạ {@code fin.transfer_order_export}; chỉ thêm. Người và giờ xuất là {@code created_by}, {@code created_at}. */
@Entity
@Immutable
@Table(schema = "fin", name = "transfer_order_export")
public class TransferOrderExport extends TenantEntity {

    @Column(name = "transfer_order_id", nullable = false, updatable = false)
    private UUID transferOrderId = new UUID(0, 0);

    @Column(name = "export_no", nullable = false, updatable = false)
    private int exportNo;

    @Column(name = "row_count", nullable = false, updatable = false)
    private int rowCount;

    @Column(name = "total", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal total = BigDecimal.ZERO;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "file_sha256", nullable = false, updatable = false, length = 64)
    private String fileSha256 = "";

    /** Dành cho JPA. */
    protected TransferOrderExport() {}

    TransferOrderExport(UUID transferOrderId, int exportNo, int rowCount, BigDecimal total, String fileSha256) {
        this.transferOrderId = transferOrderId;
        this.exportNo = exportNo;
        this.rowCount = rowCount;
        this.total = total;
        this.fileSha256 = fileSha256;
    }

    public UUID getTransferOrderId() {
        return transferOrderId;
    }

    public int getExportNo() {
        return exportNo;
    }

    public int getRowCount() {
        return rowCount;
    }

    public BigDecimal getTotal() {
        return total;
    }

    public String getFileSha256() {
        return fileSha256;
    }
}
