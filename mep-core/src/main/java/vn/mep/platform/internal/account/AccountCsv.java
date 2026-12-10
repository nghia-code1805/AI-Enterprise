package vn.mep.platform.internal.account;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Đọc thân CSV nhập yêu cầu tạo tài khoản (ADR 0024): UTF-8 (bỏ BOM), dòng đầu là tiêu đề {@code username,email,display_name},
 * mỗi dòng sau là một người; theo RFC 4180 ở mức cần dùng (ô đặt trong dấu nháy kép có thể chứa dấu phẩy, nháy kép gấp đôi, xuống
 * dòng). Dòng trống bị bỏ qua. Lỗi cấu trúc cả tệp (không phải UTF-8, thiếu tiêu đề, dấu nháy không đóng, quá nhiều dòng) ném
 * {@code MEP-API-VALIDATION}; lỗi của riêng một dòng (sai số cột, giá trị sai) do {@link AccountRequestService} báo từng dòng.
 */
final class AccountCsv {

    /** Số dòng dữ liệu tối đa của một lần nhập (trần của thân là 1 MiB do {@code IdempotencyFilter}). */
    static final int MAX_ROWS = 500;

    static final List<String> HEADER = List.of("username", "email", "display_name");

    /** Một dòng dữ liệu: số dòng trong tệp (tính từ 1, kể cả tiêu đề) và các ô đã bỏ dấu nháy. */
    record Row(int line, List<String> cells) {}

    private AccountCsv() {}

    /** Giải mã UTF-8 nghiêm ngặt rồi tách dòng và ô. */
    static List<Row> parse(byte[] body) {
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
            } else if (c == ',') {
                cells.add(cell.toString());
                cell.setLength(0);
                cellWasQuoted = false;
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < length && text.charAt(i + 1) == '\n') {
                    i++;
                }
                cells.add(cell.toString());
                cell.setLength(0);
                cellWasQuoted = false;
                addRow(rows, rowStart, cells);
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
            addRow(rows, rowStart, cells);
        }
        return withoutHeader(rows);
    }

    private static String decode(byte[] body) {
        try {
            String text = StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(body))
                    .toString();
            return text.startsWith("\uFEFF") ? text.substring(1) : text;
        } catch (CharacterCodingException e) {
            throw invalid("Tệp CSV phải mã hóa UTF-8.");
        }
    }

    /** Bỏ dòng trống hoàn toàn (một ô rỗng). */
    private static void addRow(List<Row> rows, int line, List<String> cells) {
        if (cells.size() == 1 && cells.get(0).isBlank()) {
            return;
        }
        if (rows.size() > MAX_ROWS + 1) {
            // Dừng ngay khi đã vượt trần (kể cả dòng tiêu đề): không dựng nửa triệu dòng chỉ để báo "quá nhiều dòng".
            throw invalid("Tối đa " + MAX_ROWS + " dòng mỗi lần nhập.");
        }
        rows.add(new Row(line, List.copyOf(cells)));
    }

    private static List<Row> withoutHeader(List<Row> rows) {
        if (rows.isEmpty()) {
            throw invalid("Tệp CSV trống: dòng đầu phải là tiêu đề " + String.join(",", HEADER) + ".");
        }
        List<String> header = rows.get(0).cells().stream()
                .map(h -> h.strip().toLowerCase(java.util.Locale.ROOT))
                .toList();
        if (!header.equals(HEADER)) {
            throw invalid("Dòng đầu phải là tiêu đề " + String.join(",", HEADER) + ".");
        }
        List<Row> data = rows.subList(1, rows.size());
        if (data.size() > MAX_ROWS) {
            throw invalid("Tối đa " + MAX_ROWS + " dòng mỗi lần nhập, tệp có " + data.size() + " dòng.");
        }
        return data;
    }

    private static BusinessException invalid(String detail) {
        return new BusinessException(CommonErrorCode.VALIDATION, detail, List.of(new FieldViolation("body", detail)));
    }
}
