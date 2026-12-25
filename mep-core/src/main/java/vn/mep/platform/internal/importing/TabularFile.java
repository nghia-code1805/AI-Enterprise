package vn.mep.platform.internal.importing;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.SheetReader;

/**
 * Đọc tệp nhập (.csv hoặc .xlsx) thành các dòng đã gắn tên cột (ADR 0030). Chỉ kiểm cấu trúc cả tệp (đọc được, có tiêu đề đúng, không
 * quá cỡ); giá trị từng ô do {@code ImportTarget} kiểm. Dòng 1 là tiêu đề, dòng trống hoàn toàn bị bỏ qua, mỗi ô được bỏ khoảng
 * trắng hai đầu và ô trống không có khóa. Việc đọc thô và các trần an toàn nằm ở {@link SheetReader}.
 */
final class TabularFile {

    private TabularFile() {}

    /**
     * @param body       nội dung tệp
     * @param format     định dạng
     * @param columns    cột của mẫu: tiêu đề phải có đủ cột bắt buộc và không có cột lạ
     * @param maxRows    số dòng dữ liệu tối đa
     * @return các dòng dữ liệu theo thứ tự trong tệp
     */
    static List<ImportRecord> read(byte[] body, ImportFormat format, List<ImportColumn> columns, int maxRows) {
        try {
            SheetReader.Format sheet = format == ImportFormat.CSV ? SheetReader.Format.CSV : SheetReader.Format.XLSX;
            return bind(SheetReader.read(body, sheet, ',', maxRows), columns, maxRows);
        } catch (SheetReader.UnreadableSheetException e) {
            throw invalid(e.detail());
        }
    }

    // ---------------------------------------------------------------- gắn tên cột

    private static List<ImportRecord> bind(List<SheetReader.Row> table, List<ImportColumn> columns, int maxRows) {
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

    private static BusinessException invalid(String detail) {
        return new BusinessException(ImportErrorCode.IMPORT_FILE_INVALID, detail);
    }
}
