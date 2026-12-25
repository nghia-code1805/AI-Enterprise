package vn.mep.platform.kernel;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.dhatim.fastexcel.reader.Cell;
import org.dhatim.fastexcel.reader.ReadableWorkbook;
import org.dhatim.fastexcel.reader.Sheet;
import org.jspecify.annotations.Nullable;

/**
 * Đọc bảng tính người dùng tải lên (.csv UTF-8 hoặc .xlsx) thành các dòng ô thô. Chỉ lo việc đọc cho an toàn: số cột, độ dài ô, số dòng,
 * cỡ giải nén và số phần tử của gói zip đều có trần, vì tệp đến từ bên ngoài. Ý nghĩa của cột do người gọi hiểu. Dòng trống hoàn toàn bị
 * bỏ qua nhưng số dòng thật được giữ; với .xlsx chỉ đọc trang tính đầu tiên.
 */
public final class SheetReader {

    /** Số cột tối đa đọc ở một dòng: tệp hợp lệ không cần nhiều hơn; chặn tệp có hàng chục nghìn cột. */
    private static final int MAX_COLUMNS = 40;

    /** Tổng cỡ giải nén tối đa của một tệp .xlsx và số phần tử tối đa của gói zip. */
    private static final long MAX_UNCOMPRESSED_BYTES = 32L * 1024 * 1024;

    private static final int MAX_ZIP_ENTRIES = 1000;

    /** Độ dài tối đa của một ô (ký tự); chặn ô khổng lồ trước khi lưu. */
    private static final int MAX_CELL_LENGTH = 1000;

    /** Định dạng tệp đọc được. */
    public enum Format {
        CSV,
        XLSX
    }

    /** Một dòng của tệp: số dòng thật (tính từ 1) và các ô thô, chưa bỏ khoảng trắng. */
    public record Row(int line, List<String> cells) {}

    /** Tệp không đọc được; thông điệp viết cho người dùng, không mang chi tiết nội bộ. */
    public static final class UnreadableSheetException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        private final String detail;

        UnreadableSheetException(String detail) {
            super(detail);
            this.detail = detail;
        }

        public String detail() {
            return detail;
        }
    }

    private SheetReader() {}

    /**
     * @param delimiter dấu tách cột của CSV; không dùng cho .xlsx
     * @param maxRows   số dòng dữ liệu tối đa, chưa kể tiêu đề
     * @throws UnreadableSheetException khi tệp hỏng, sai mã hóa hoặc vượt một giới hạn
     */
    public static List<Row> read(byte[] body, Format format, char delimiter, int maxRows) {
        return format == Format.CSV ? readCsv(body, delimiter, maxRows) : readXlsx(body, maxRows);
    }

    // ---------------------------------------------------------------- CSV

    private static List<Row> readCsv(byte[] body, char delimiter, int maxRows) {
        String text = decode(body);
        List<Row> rows = new ArrayList<>();
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        boolean cellWasQuoted = false;
        int line = 1;
        int rowStart = 1;
        int length = text.length();
        for (int i = 0; i < length; i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < length && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    if (c == '\n') {
                        line++;
                    }
                    cell.append(c);
                }
            } else if (c == '"' && cell.length() == 0 && !cellWasQuoted) {
                quoted = true;
                cellWasQuoted = true;
            } else if (c == delimiter) {
                cells.add(cell.toString());
                cell.setLength(0);
                cellWasQuoted = false;
                requireColumns(cells.size(), rowStart);
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < length && text.charAt(i + 1) == '\n') {
                    i++;
                }
                cells.add(cell.toString());
                cell.setLength(0);
                cellWasQuoted = false;
                addRow(rows, rowStart, cells, maxRows);
                cells = new ArrayList<>();
                line++;
                rowStart = line;
            } else {
                cell.append(c);
            }
        }
        if (quoted) {
            throw invalid("Dấu nháy kép mở ở dòng " + rowStart + " không được đóng.");
        }
        if (!cells.isEmpty() || cell.length() > 0 || cellWasQuoted) {
            cells.add(cell.toString());
            addRow(rows, rowStart, cells, maxRows);
        }
        return rows;
    }

    private static String decode(byte[] body) {
        try {
            String text = StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(body))
                    .toString();
            return text.startsWith("﻿") ? text.substring(1) : text;
        } catch (CharacterCodingException e) {
            throw invalid("Tệp CSV phải mã hóa UTF-8.");
        }
    }

    private static void requireColumns(int count, int line) {
        if (count > MAX_COLUMNS) {
            throw invalid("Dòng " + line + " có quá " + MAX_COLUMNS + " cột.");
        }
    }

    /** Bỏ dòng trống hoàn toàn; dừng ngay khi vượt trần để không dựng cả triệu dòng chỉ để báo "quá nhiều dòng". */
    private static void addRow(List<Row> rows, int line, List<String> cells, int maxRows) {
        if (cells.stream().allMatch(String::isBlank)) {
            return;
        }
        for (String cell : cells) {
            if (cell.length() > MAX_CELL_LENGTH) {
                throw invalid("Dòng " + line + " có ô dài quá " + MAX_CELL_LENGTH + " ký tự.");
            }
        }
        if (rows.size() > maxRows + 1) {
            throw invalid("Tối đa " + maxRows + " dòng mỗi tệp.");
        }
        rows.add(new Row(line, List.copyOf(cells)));
    }

    // ---------------------------------------------------------------- XLSX

    private static List<Row> readXlsx(byte[] body, int maxRows) {
        requireSafeZip(body);
        try (ReadableWorkbook workbook = new ReadableWorkbook(new ByteArrayInputStream(body))) {
            Sheet sheet = workbook.getFirstSheet();
            List<Row> rows = new ArrayList<>();
            int lastRow = 0;
            try (var stream = sheet.openStream()) {
                var iterator = stream.iterator();
                while (iterator.hasNext()) {
                    org.dhatim.fastexcel.reader.Row row = iterator.next();
                    int width = Math.min(row.getCellCount(), MAX_COLUMNS + 1);
                    if (width > MAX_COLUMNS) {
                        throw invalid("Dòng " + row.getRowNum() + " có quá " + MAX_COLUMNS + " cột.");
                    }
                    List<String> cells = new ArrayList<>();
                    for (int c = 0; c < width; c++) {
                        cells.add(text(row.getCell(c)));
                    }
                    if (row.getRowNum() <= lastRow) {
                        throw invalid("Số dòng của bảng tính không tăng dần ở dòng " + row.getRowNum() + ".");
                    }
                    lastRow = row.getRowNum();
                    addRow(rows, row.getRowNum(), cells, maxRows);
                }
            }
            return rows;
        } catch (UnreadableSheetException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            // Thông điệp của thư viện có thể mang tên lớp hay đường dẫn nội bộ: không đưa ra ngoài.
            throw invalid("Không đọc được tệp .xlsx: tệp hỏng hoặc không phải bảng tính Excel.");
        }
    }

    /**
     * Giá trị ô dưới dạng chuỗi: ô số thành số thường (không ký pháp khoa học; số 0 đầu của mã số thuế gõ như số đã mất từ Excel, nên
     * người dùng định dạng cột là văn bản), ô logic thành {@code true}/{@code false}, ô công thức lấy giá trị đã tính.
     */
    private static String text(@Nullable Cell cell) {
        if (cell == null) {
            return "";
        }
        return switch (cell.getType()) {
            case NUMBER -> cell.asNumber().toPlainString();
            case BOOLEAN -> String.valueOf(cell.asBoolean());
            case EMPTY, ERROR -> "";
            default -> cell.getText();
        };
    }

    /**
     * Chặn tệp zip nén cực mạnh (zip bomb) và tệp không phải zip, trước khi đưa cho bộ đọc Excel. Đọc danh mục ở cuối tệp
     * ({@link ZipFile}, qua tệp tạm) chứ không đọc tuần tự: bảng tính do Excel, LibreOffice hay thư viện khác sinh ra có thể ghi kích
     * thước ở phần mô tả sau dữ liệu mà {@code ZipInputStream} không đọc được. Cỡ giải nén tính bằng cách giải nén thật (cỡ khai báo
     * trong tệp có thể nói dối), dừng ngay khi vượt trần.
     */
    private static void requireSafeZip(byte[] body) {
        java.nio.file.Path temp = null;
        try {
            try {
                temp = java.nio.file.Files.createTempFile("mep-import-", ".xlsx");
                java.nio.file.Files.write(temp, body);
            } catch (IOException e) {
                // Sự cố hạ tầng (đĩa đầy, thư mục tạm chỉ đọc), không phải lỗi của tệp: để thành 500 chứ không báo "tệp
                // hỏng".
                throw new java.io.UncheckedIOException("Không ghi được tệp tạm khi kiểm tệp nhập", e);
            }
            long total = 0;
            int entries = 0;
            byte[] buffer = new byte[16 * 1024];
            try (ZipFile zip = new ZipFile(temp.toFile())) {
                var names = zip.entries();
                while (names.hasMoreElements()) {
                    ZipEntry entry = names.nextElement();
                    if (++entries > MAX_ZIP_ENTRIES) {
                        throw invalid("Tệp .xlsx có quá nhiều phần tử.");
                    }
                    try (InputStream in = zip.getInputStream(entry)) {
                        int read;
                        while ((read = in.read(buffer)) > 0) {
                            total += read;
                            if (total > MAX_UNCOMPRESSED_BYTES) {
                                throw invalid("Tệp .xlsx giải nén ra quá lớn.");
                            }
                        }
                    }
                }
            }
            if (entries == 0) {
                throw invalid("Tệp không phải bảng tính Excel (.xlsx).");
            }
        } catch (IOException e) {
            throw invalid("Tệp không phải bảng tính Excel (.xlsx) hoặc đã hỏng.");
        } finally {
            if (temp != null) {
                try {
                    java.nio.file.Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                    // Tệp tạm còn lại không ảnh hưởng kết quả; thư mục tạm do hệ điều hành dọn.
                }
            }
        }
    }

    private static UnreadableSheetException invalid(String detail) {
        return new UnreadableSheetException(detail);
    }
}
