package vn.mep.finance.internal.transfer;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Dạng tệp chuyển tiền theo lô mà một ngân hàng nhận.
 *
 * @param contentMaxLength số ký tự tối đa của nội dung chuyển khoản
 * @param maxRows          số dòng tối đa của một tệp
 * @param bankCodes        tên ngân hàng ghi ở MEP (so không phân biệt hoa thường) sang mã của ngân hàng chuyển
 */
public record TransferFormat(
        FileFormat fileFormat, List<Column> columns, int contentMaxLength, int maxRows, Map<String, String> bankCodes) {

    /** Mẫu chung, dùng khi quỹ chưa khai mẫu. Giới hạn lấy theo hướng dẫn công khai của một ngân hàng. */
    public static final TransferFormat DEFAULT = new TransferFormat(
            FileFormat.XLSX,
            List.of(
                    new Column("STT", TransferField.STT),
                    new Column("Số tài khoản", TransferField.ACCOUNT_NO),
                    new Column("Chủ tài khoản", TransferField.ACCOUNT_HOLDER),
                    new Column("Ngân hàng", TransferField.BANK_NAME),
                    new Column("Số tiền", TransferField.AMOUNT),
                    new Column("Nội dung", TransferField.CONTENT)),
            200,
            1000,
            Map.of());

    public TransferFormat {
        columns = List.copyOf(columns);
        Map<String, String> codes = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        codes.putAll(bankCodes);
        bankCodes = java.util.Collections.unmodifiableMap(codes);
    }

    public enum FileFormat {
        XLSX,
        CSV
    }

    public record Column(String title, TransferField field) {}

    boolean needsBankCode() {
        return columns.stream().anyMatch(column -> column.field() == TransferField.BANK_CODE);
    }
}
