package vn.mep.finance.internal.transfer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;

/** Tệp chuyển tiền theo mẫu của quỹ. Chỉ sống trong bộ nhớ của request: mang số tài khoản và, với lệnh lương, tiền lương từng người. */
final class TransferFile {

    private static final String XLSX_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private static final LocalDateTime FIXED_TIME = LocalDateTime.of(2000, 1, 1, 0, 0, 1);

    private final TransferFormat format;
    private final List<Row> rows;

    TransferFile(TransferFormat format, List<Row> rows) {
        this.format = format;
        this.rows = List.copyOf(rows);
    }

    record Row(String accountNo, String accountHolder, String bankName, BigDecimal amount, String content) {

        @Override
        public String toString() {
            return "Row[***]";
        }
    }

    /**
     * Bỏ dấu, thay ký tự mà ngân hàng không nhận bằng khoảng trắng. Bỏ cả dấu đứng đầu để ô không bị bảng tính hiểu là công thức.
     */
    static String plain(String text) {
        return Normalizer.normalize(text.replace('đ', 'd').replace('Đ', 'D'), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replaceAll("[^A-Za-z0-9()_?;:.=\\-]+", " ")
                .replaceFirst("^[^A-Za-z0-9(]+", "")
                .strip();
    }

    /** Nội dung chuyển khoản; số phiếu đứng đầu nên còn nguyên khi bị cắt và sao kê về tự khớp được. */
    static String content(String paymentNo, String orderCode, String description, int maxLength) {
        String text = plain(paymentNo + " " + orderCode + " " + description);
        return text.length() <= maxLength ? text : text.substring(0, maxLength).strip();
    }

    int rowCount() {
        return rows.size();
    }

    BigDecimal total() {
        return rows.stream().map(Row::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    String contentType() {
        return format.fileFormat() == TransferFormat.FileFormat.XLSX ? XLSX_TYPE : "text/csv;charset=UTF-8";
    }

    String extension() {
        return format.fileFormat() == TransferFormat.FileFormat.XLSX ? "xlsx" : "csv";
    }

    /** Mã băm của chính tệp người dùng nhận, để về sau biết một tệp có đúng là tệp hệ thống đã xuất không. */
    String sha256() {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes()));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Cùng mẫu và cùng các dòng thì ra đúng cùng dãy byte: tệp không được lưu mà dựng lại lúc tải. */
    byte[] bytes() {
        return format.fileFormat() == TransferFormat.FileFormat.XLSX
                ? withoutTimestamps(xlsx())
                : csv().getBytes(StandardCharsets.UTF_8);
    }

    /** Thư viện ghi giờ tạo vào tệp Excel và vào từng mục của tệp nén; thay bằng một giờ cố định. */
    private static byte[] withoutTimestamps(byte[] workbook) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(workbook.length);
        // Bộ ghi của fastexcel ghi kích thước theo kiểu java.util.zip không đọc tuần tự được; đọc theo mục lục, trong
        // bộ nhớ.
        try (ZipFile in = ZipFile.builder().setByteArray(workbook).get();
                ZipOutputStream zip = new ZipOutputStream(out)) {
            for (ZipArchiveEntry entry : Collections.list(in.getEntriesInPhysicalOrder())) {
                byte[] content = in.getInputStream(entry).readAllBytes();
                if (entry.getName().equals("docProps/core.xml")) {
                    content = new String(content, StandardCharsets.UTF_8)
                            .replaceAll("\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z?", FIXED_TIME + "Z")
                            .getBytes(StandardCharsets.UTF_8);
                }
                ZipEntry fixed = new ZipEntry(entry.getName());
                fixed.setTimeLocal(FIXED_TIME);
                zip.putNextEntry(fixed);
                zip.write(content);
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    private String csv() {
        StringBuilder text = new StringBuilder();
        text.append(format.columns().stream()
                        .map(column -> quoted(column.title()))
                        .collect(Collectors.joining(",")))
                .append("\r\n");
        for (int i = 0; i < rows.size(); i++) {
            int index = i;
            text.append(format.columns().stream()
                            .map(column -> quoted(
                                    column.field() == TransferField.AMOUNT
                                            ? rows.get(index).amount().toPlainString()
                                            : cell(index, column.field())))
                            .collect(Collectors.joining(",")))
                    .append("\r\n");
        }
        return text.toString();
    }

    private static String quoted(String value) {
        return value.matches("[^\",;\\r\\n]*") ? value : "\"" + value.replace("\"", "\"\"") + "\"";
    }

    private byte[] xlsx() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Workbook workbook = new Workbook(out, "MEP", "1.0")) {
            Worksheet sheet = workbook.newWorksheet("Danh sách");
            for (int c = 0; c < format.columns().size(); c++) {
                TransferField field = format.columns().get(c).field();
                sheet.width(c, width(field));
                sheet.value(0, c, format.columns().get(c).title());
                for (int r = 0; r < rows.size(); r++) {
                    if (field == TransferField.AMOUNT) {
                        sheet.value(r + 1, c, rows.get(r).amount());
                    } else if (field == TransferField.STT) {
                        sheet.value(r + 1, c, r + 1);
                    } else {
                        sheet.value(r + 1, c, cell(r, field));
                        sheet.style(r + 1, c).format("@").set();
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    private String cell(int index, TransferField field) {
        Row row = rows.get(index);
        return switch (field) {
            case STT -> Integer.toString(index + 1);
            case ACCOUNT_NO -> row.accountNo();
            case ACCOUNT_HOLDER -> row.accountHolder();
            case BANK_NAME -> row.bankName();
            case BANK_CODE -> format.bankCodes().getOrDefault(row.bankName(), "");
            case AMOUNT -> row.amount().toPlainString();
            case CONTENT -> row.content();
        };
    }

    private static int width(TransferField field) {
        return switch (field) {
            case STT -> 6;
            case ACCOUNT_NO, BANK_CODE, AMOUNT -> 20;
            case ACCOUNT_HOLDER, BANK_NAME -> 32;
            case CONTENT -> 60;
        };
    }
}
