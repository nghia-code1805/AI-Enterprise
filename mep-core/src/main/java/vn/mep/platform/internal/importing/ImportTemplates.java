package vn.mep.platform.internal.importing;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;

/**
 * Sinh tệp mẫu và tệp lỗi (ADR 0030, mục 11.2 bước 1 và 2). Mẫu .xlsx có trang "Nhập" (chỉ dòng tiêu đề, trang duy nhất được đọc
 * khi nhập) và trang "Hướng dẫn" (cột, bắt buộc hay không, mô tả, ví dụ); mẫu .csv chỉ có dòng tiêu đề. Tệp lỗi là CSV UTF-8 có BOM
 * (Excel mở đúng tiếng Việt): mỗi lỗi một dòng gồm số dòng, cột, thông điệp rồi các ô gốc của dòng đó.
 */
final class ImportTemplates {

    static final String XLSX_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    static final String CSV_TYPE = "text/csv";

    private ImportTemplates() {}

    static byte[] template(ImportFormat format, List<ImportColumn> columns) {
        return format == ImportFormat.CSV ? csvTemplate(columns) : xlsxTemplate(columns);
    }

    private static byte[] csvTemplate(List<ImportColumn> columns) {
        String line = String.join(",", columns.stream().map(ImportColumn::name).toList()) + "\r\n";
        return ("﻿" + line).getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] xlsxTemplate(List<ImportColumn> columns) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Workbook workbook = new Workbook(out, "MEP", "1.0")) {
            Worksheet input = workbook.newWorksheet("Nhập");
            for (int c = 0; c < columns.size(); c++) {
                input.value(0, c, columns.get(c).name());
                input.style(0, c).bold().set();
                input.width(c, 24);
            }
            Worksheet guide = workbook.newWorksheet("Hướng dẫn");
            String[] heads = {"Cột", "Bắt buộc", "Mô tả", "Ví dụ"};
            for (int c = 0; c < heads.length; c++) {
                guide.value(0, c, heads[c]);
                guide.style(0, c).bold().set();
            }
            guide.width(0, 24);
            guide.width(2, 70);
            guide.width(3, 24);
            for (int r = 0; r < columns.size(); r++) {
                ImportColumn column = columns.get(r);
                guide.value(r + 1, 0, column.name());
                guide.value(r + 1, 1, column.required() ? "Có" : "Không");
                guide.value(r + 1, 2, column.description());
                guide.value(r + 1, 3, column.example());
            }
            workbook.finish();
        } catch (IOException e) {
            throw new IllegalStateException("Không sinh được mẫu .xlsx", e);
        }
        return out.toByteArray();
    }

    /** Tệp lỗi: {@code row,column,message} rồi các cột của mẫu; chỉ dòng có lỗi, mỗi lỗi một dòng. */
    static byte[] errorFile(List<ImportColumn> columns, List<ImportRecord> records, List<ImportIssue> issues) {
        StringBuilder text = new StringBuilder("﻿");
        text.append("row,column,message");
        for (ImportColumn column : columns) {
            text.append(',').append(column.name());
        }
        text.append("\r\n");
        java.util.Map<Integer, ImportRecord> byRow = new java.util.HashMap<>();
        for (ImportRecord record : records) {
            byRow.put(record.rowNo(), record);
        }
        for (ImportIssue issue : issues) {
            ImportRecord record = byRow.get(issue.rowNo());
            text.append(issue.rowNo())
                    .append(',')
                    .append(csv(issue.column()))
                    .append(',')
                    .append(csv(issue.message()));
            for (ImportColumn column : columns) {
                String value = record == null ? null : record.get(column.name());
                text.append(',').append(csv(value == null ? "" : value));
            }
            text.append("\r\n");
        }
        return text.toString().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Ô CSV an toàn: đặt trong nháy kép khi có dấu phẩy, nháy hoặc xuống dòng, và chặn công thức (ô bắt đầu bằng {@code =}, {@code +},
     * {@code -}, {@code @}, tab hoặc xuống dòng) bằng cách thêm dấu nháy đơn ở đầu, vì tệp lỗi chứa nguyên giá trị người dùng gửi
     * và sẽ được mở bằng Excel.
     */
    static String csv(String value) {
        String safe = value;
        if (!safe.isEmpty() && "=+-@\t\r".indexOf(safe.charAt(0)) >= 0) {
            safe = "'" + safe;
        }
        if (safe.indexOf(',') >= 0 || safe.indexOf('"') >= 0 || safe.indexOf('\n') >= 0 || safe.indexOf('\r') >= 0) {
            return '"' + safe.replace("\"", "\"\"") + '"';
        }
        return safe;
    }
}
