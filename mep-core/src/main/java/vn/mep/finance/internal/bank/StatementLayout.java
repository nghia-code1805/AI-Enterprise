package vn.mep.finance.internal.bank;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Mẫu tệp sao kê của một quỹ ngân hàng, ánh xạ {@code fin.statement_layout}; mỗi quỹ một mẫu. */
@Entity
@Table(schema = "fin", name = "statement_layout")
@AuditTrail
public class StatementLayout extends TenantEntity {

    @Column(name = "cash_account_id", nullable = false, updatable = false)
    private UUID cashAccountId = new UUID(0, 0);

    @Column(name = "date_column", nullable = false, length = 200)
    private String dateColumn = "";

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "description_columns", nullable = false, columnDefinition = "text[]")
    private String[] descriptionColumns = new String[0];

    @Column(name = "ref_column", length = 200)
    private @Nullable String refColumn;

    @Column(name = "balance_column", length = 200)
    private @Nullable String balanceColumn;

    @Column(name = "debit_column", length = 200)
    private @Nullable String debitColumn;

    @Column(name = "credit_column", length = 200)
    private @Nullable String creditColumn;

    @Column(name = "amount_column", length = 200)
    private @Nullable String amountColumn;

    @Enumerated(EnumType.STRING)
    @Column(name = "date_format", nullable = false)
    private StatementColumns.DateFormat dateFormat = StatementColumns.DateFormat.DMY_SLASH;

    @Enumerated(EnumType.STRING)
    @Column(name = "thousands_separator", nullable = false)
    private StatementColumns.ThousandsSeparator thousandsSeparator = StatementColumns.ThousandsSeparator.COMMA;

    @Enumerated(EnumType.STRING)
    @Column(name = "csv_delimiter", nullable = false)
    private StatementColumns.CsvDelimiter csvDelimiter = StatementColumns.CsvDelimiter.COMMA;

    /** Dành cho JPA. */
    protected StatementLayout() {}

    StatementLayout(UUID cashAccountId, StatementColumns columns) {
        this.cashAccountId = cashAccountId;
        change(columns);
    }

    final void change(StatementColumns columns) {
        this.dateColumn = columns.date();
        this.descriptionColumns = columns.descriptions().toArray(String[]::new);
        this.refColumn = columns.bankRef();
        this.balanceColumn = columns.balance();
        this.debitColumn = columns.debit();
        this.creditColumn = columns.credit();
        this.amountColumn = columns.amount();
        this.dateFormat = columns.dateFormat();
        this.thousandsSeparator = columns.thousandsSeparator();
        this.csvDelimiter = columns.csvDelimiter();
    }

    public StatementColumns columns() {
        return new StatementColumns(
                dateColumn,
                List.of(descriptionColumns),
                refColumn,
                balanceColumn,
                debitColumn,
                creditColumn,
                amountColumn,
                dateFormat,
                thousandsSeparator,
                csvDelimiter);
    }
}
