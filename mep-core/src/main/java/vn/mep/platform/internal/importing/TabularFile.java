package vn.mep.platform.internal.importing;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.dhatim.fastexcel.reader.Cell;
import org.dhatim.fastexcel.reader.ReadableWorkbook;
import org.dhatim.fastexcel.reader.Row;
import org.dhatim.fastexcel.reader.Sheet;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportRecord;

/**
 * Đọc tệp nhập (.csv hoặc .xlsx) thành các dòng đã gắn tên cột (ADR 0030). Chỉ kiểm cấu trúc cả tệp (đọc được, có tiêu đề đúng, không
 * quá cỡ); giá trị từng ô do {@code ImportTarget} kiểm. Dòng 1 là tiêu đề, dòng trống hoàn toàn bị bỏ qua, mỗi ô được bỏ khoảng
 * trắng hai đầu và ô trống không có khóa. Với .xlsx chỉ đọc trang tính đầu tiên; tệp là gói zip nên cỡ giải nén và số phần tử bị chặn
 * trước khi đọc (tệp zip nén cực mạnh).
 */
final class TabularFile {

    /** Số cột tối đa đọc ở một dòng: tệp hợp lệ không cần nhiều hơn; chặn tệp có hàng chục nghìn cột. */
    private static final int MAX_COLUMNS = 40;

    /** Tổng cỡ giải nén tối đa của một tệp .xlsx và số phần tử tối đa của gói zip. */
    private static final long MAX_UNCOMPRESSED_BYTES = 32L * 1024 * 1024;

    private static final int MAX_ZIP_ENTRIES = 1000;

    /** Độ dài tối đa của một ô (ký tự): tên, địa chỉ dài nhất của danh mục là 500; chặn ô khổng lồ trước khi lưu vào vùng tạm. */
    private static final int MAX_CELL_LENGTH = 1000;

    /** Một dòng của tệp: số dòng thật (tính từ 1, kể cả tiêu đề) và các ô thô. */
    private record RawRow(int line, List<String> cells) {}

    private TabularFile() {}

    /**
     * @param body       nội dung tệp
     * @param format     định dạng
     * @param columns    cột của mẫu: tiêu đề phải có đủ cột bắt buộc và không có cột lạ
     * @param maxRows    số dòng dữ liệu tối đa
     * @return các dòng dữ liệu theo thứ tự trong tệp
     */
    static List<ImportRecord> read(byte[] body, ImportFormat format, List<ImportColumn> columns, int maxRows) {
        List<RawRow> table = format == ImportFormat.CSV ? readCsv(body, maxRows) : readXlsx(body, maxRows);
        return bind(table, columns, maxRows);
    }

    // ---------------------------------------------------------------- gắn tên cột

    private static List<ImportRecord> bind(List<RawRow> table, List<ImportColumn> columns, int maxRows) {
        if (table.isEmpty()) {
            throw invalid("Tệp trống: dòng đầu phải là tiêu đề " + header(columns) + ".");
        }
        List<String> headerRow = table.get(0).cells();
        List<String> names = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String raw : headerRow) {
            String name = raw.strip().toLowerCase(Locale.ROOT);
            if (name.isEmpty()) {
                names.add(name);
                continue;
            }
            if (!seen.add(name)) {
                throw invalid("Tiêu đề có cột \"" + name + "\" xuất hiện hai lần.");
            }
            names.add(name);
        }
        Set<String> known = new HashSet<>();
        for (ImportColumn column : columns) {
            known.add(column.name());
            if (column.required() && !seen.contains(column.name())) {
                throw invalid(
                        "Thiếu cột bắt buộc \"" + column.name() + "\". Tiêu đề của mẫu: " + header(columns) + ".");
            }
        }
        for (String name : seen) {
            if (!known.contains(name)) {
                throw invalid("Cột \"" + name + "\" không có trong mẫu. Tiêu đề của mẫu: " + header(columns) + ".");
            }
        }
        List<ImportRecord> records = new ArrayList<>();
        for (int i = 1; i < table.size(); i++) {
            List<String> cells = table.get(i).cells();
            java.util.Map<String, String> byName = new java.util.LinkedHashMap<>();
            for (int c = 0; c < cells.size(); c++) {
                String value = cells.get(c).strip();
                if (c >= names.size() || names.get(c).isEmpty()) {
                    if (!value.isEmpty()) {
                        throw invalid("Dòng " + table.get(i).line() + " có dữ liệu ở cột thứ " + (c + 1)
                                + " không có tiêu đề.");
                    }
                    continue;
                }
                if (!value.isEmpty()) {
                    byName.put(names.get(c), value);
                }
            }
            records.add(new ImportRecord(table.get(i).line(), byName));
        }
        if (records.isEmpty()) {
            throw invalid("Tệp không có dòng dữ liệu nào dưới tiêu đề.");
        }
        if (records.size() > maxRows) {
            throw invalid("Tối đa " + maxRows + " dòng mỗi lô, tệp có " + records.size() + " dòng.");
        }
        return records;
    }

    private static String header(List<ImportColumn> columns) {
        return String.join(",", columns.stream().map(ImportColumn::name).toList());
    }

    // ---------------------------------------------------------------- CSV

    private static List<RawRow> readCsv(byte[] body, int maxRows) {
        String text = decode(body);
        List<RawRow> rows = new ArrayList<>();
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
            } else if (c == ',') {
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
    private static void addRow(List<RawRow> rows, int line, List<String> cells, int maxRows) {
        if (cells.stream().allMatch(String::isBlank)) {
            return;
        }
        for (String cell : cells) {
            if (cell.length() > MAX_CELL_LENGTH) {
                throw invalid("Dòng " + line + " có ô dài quá " + MAX_CELL_LENGTH + " ký tự.");
            }
        }
        if (rows.size() > maxRows + 1) {
            throw invalid("Tối đa " + maxRows + " dòng mỗi lô.");
        }
        rows.add(new RawRow(line, List.copyOf(cells)));
    }

    // ---------------------------------------------------------------- XLSX

    private static List<RawRow> readXlsx(byte[] body, int maxRows) {
        requireSafeZip(body);
        try (ReadableWorkbook workbook = new ReadableWorkbook(new ByteArrayInputStream(body))) {
            Sheet sheet = workbook.getFirstSheet();
            List<RawRow> rows = new ArrayList<>();
            int lastRow = 0;
            try (var stream = sheet.openStream()) {
                var iterator = stream.iterator();
                while (iterator.hasNext()) {
                    Row row = iterator.next();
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
        } catch (BusinessException e) {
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

    private static BusinessException invalid(String detail) {
        return new BusinessException(ImportErrorCode.IMPORT_FILE_INVALID, detail);
    }
}
