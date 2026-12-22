package vn.mep.accounting.internal.report;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;
import org.jspecify.annotations.Nullable;

/** Bản Excel (.xlsx) của báo cáo tài chính (ADR 0043, mục 9), dựng bằng fastexcel; số là ô số thật để kế toán tính tiếp. */
final class StatementXlsxWriter {

    static final String CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String NUMBER_FORMAT = "#,##0;(#,##0);\"\"";

    private StatementXlsxWriter() {}

    static byte[] write(FinancialStatement statement) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Workbook workbook = new Workbook(out, "MEP", "1.0")) {
            Worksheet sheet = workbook.newWorksheet(statement.formCode());
            sheet.width(0, 70);
            sheet.width(1, 8);
            sheet.width(2, 22);
            sheet.width(3, 22);
            int row = 0;
            sheet.value(row++, 0, StatementFiles.company(statement));
            sheet.value(row, 0, statement.title());
            sheet.style(row++, 0).bold().fontSize(13).set();
            sheet.value(row++, 0, "Mẫu số " + statement.formCode());
            sheet.value(row++, 0, StatementFiles.period(statement));
            sheet.value(row++, 0, StatementFiles.status(statement));
            sheet.value(row++, 0, "Đơn vị tính: VND");
            row++;
            String[] header = {"Chỉ tiêu", "Mã số", statement.currentLabel(), statement.previousLabel()};
            for (int c = 0; c < header.length; c++) {
                sheet.value(row, c, header[c]);
                sheet.style(row, c).bold().borderStyle("thin").wrapText(true).set();
            }
            row++;
            for (FinancialStatement.FinancialStatementLine line : statement.lines()) {
                sheet.value(row, 0, "  ".repeat(Math.max(0, line.level() - 1)) + line.name());
                sheet.value(row, 1, line.code());
                number(sheet, row, 2, line.current());
                number(sheet, row, 3, line.previous());
                if (line.level() <= 1) {
                    sheet.style(row, 0).bold().set();
                    sheet.style(row, 2).bold().format(NUMBER_FORMAT).set();
                    sheet.style(row, 3).bold().format(NUMBER_FORMAT).set();
                }
                row++;
            }
            if (!statement.warnings().isEmpty()) {
                row++;
                sheet.value(row++, 0, "Ghi chú");
                for (FinancialStatement.FinancialStatementWarning warning : statement.warnings()) {
                    sheet.value(row++, 0, "- " + warning.message());
                }
            }
            row++;
            sheet.value(row++, 3, "Lập, ngày ..... tháng ..... năm .......");
            sheet.value(row, 0, "Người lập biểu");
            sheet.value(row, 2, "Kế toán trưởng");
            sheet.value(row++, 3, "Giám đốc");
            sheet.value(row, 0, "(Ký, họ tên)");
            sheet.value(row, 2, "(Ký, họ tên)");
            sheet.value(row, 3, "(Ký, họ tên, đóng dấu)");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    private static void number(Worksheet sheet, int row, int column, @Nullable BigDecimal value) {
        if (value != null) {
            sheet.value(row, column, value);
            sheet.style(row, column).format(NUMBER_FORMAT).set();
        }
    }
}
