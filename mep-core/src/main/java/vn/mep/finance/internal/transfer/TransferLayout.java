package vn.mep.finance.internal.transfer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Mẫu tệp chuyển tiền của một quỹ ngân hàng, ánh xạ {@code fin.transfer_layout}; mỗi quỹ một mẫu. */
@Entity
@Table(schema = "fin", name = "transfer_layout")
@AuditTrail
public class TransferLayout extends TenantEntity {

    @Column(name = "cash_account_id", nullable = false, updatable = false)
    private UUID cashAccountId = new UUID(0, 0);

    @Enumerated(EnumType.STRING)
    @Column(name = "file_format", nullable = false)
    private TransferFormat.FileFormat fileFormat = TransferFormat.FileFormat.XLSX;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "column_titles", nullable = false, columnDefinition = "text[]")
    private String[] columnTitles = new String[0];

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "column_fields", nullable = false, columnDefinition = "text[]")
    private String[] columnFields = new String[0];

    @Column(name = "content_max_length", nullable = false)
    private int contentMaxLength;

    @Column(name = "max_rows", nullable = false)
    private int maxRows;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "bank_names", nullable = false, columnDefinition = "text[]")
    private String[] bankNames = new String[0];

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "bank_codes", nullable = false, columnDefinition = "text[]")
    private String[] bankCodes = new String[0];

    /** Dành cho JPA. */
    protected TransferLayout() {}

    TransferLayout(UUID cashAccountId, TransferFormat format) {
        this.cashAccountId = cashAccountId;
        change(format);
    }

    final void change(TransferFormat format) {
        this.fileFormat = format.fileFormat();
        this.columnTitles =
                format.columns().stream().map(TransferFormat.Column::title).toArray(String[]::new);
        this.columnFields =
                format.columns().stream().map(column -> column.field().name()).toArray(String[]::new);
        this.contentMaxLength = format.contentMaxLength();
        this.maxRows = format.maxRows();
        this.bankNames = format.bankCodes().keySet().toArray(String[]::new);
        this.bankCodes = format.bankCodes().values().toArray(String[]::new);
    }

    public TransferFormat format() {
        List<TransferFormat.Column> columns = new ArrayList<>();
        for (int i = 0; i < columnTitles.length; i++) {
            columns.add(new TransferFormat.Column(columnTitles[i], TransferField.valueOf(columnFields[i])));
        }
        Map<String, String> codes = new LinkedHashMap<>();
        for (int i = 0; i < bankNames.length; i++) {
            codes.put(bankNames[i], bankCodes[i]);
        }
        return new TransferFormat(fileFormat, columns, contentMaxLength, maxRows, codes);
    }
}
