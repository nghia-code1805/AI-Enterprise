package vn.mep.accounting.internal.report;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;
import vn.mep.accounting.internal.report.LedgerBookLayout.Column;
import vn.mep.accounting.internal.report.LedgerBookLayout.Row;

/** Bản Excel của sổ kế toán; số tiền là ô số thật. */
final class LedgerBookXlsxWriter {

    private LedgerBookXlsxWriter() {}

    static byte[] write(LedgerBookLayout layout) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Workbook workbook = new Workbook(out, "MEP", "1.0")) {
            Worksheet sheet = workbook.newWorksheet(layout.book().formCode());
            List<Column> columns = layout.columns();
            for (int c = 0; c < columns.size(); c++) {
                sheet.width(c, Math.max(10, columns.get(c).width() / 5));
            }
            int row = 0;
            sheet.value(row++, 0, layout.company());
            sheet.value(row++, 0, layout.address());
            sheet.value(row++, 0, layout.formCode() + " " + LedgerBookLayout.BASIS);
            sheet.value(row, 0, layout.book().title());
            sheet.style(row++, 0).bold().fontSize(13).set();
            List<String> lines = new ArrayList<>(layout.header());
            lines.add(layout.status());
            lines.add(LedgerBookLayout.UNIT);
            for (String line : lines) {
                if (!line.isEmpty()) {
                    sheet.value(row++, 0, line);
                }
            }
            row++;
            for (int c = 0; c < columns.size(); c++) {
                Column column = columns.get(c);
                sheet.value(row, c, (column.group() + " " + column.name()).strip());
                sheet.value(row + 1, c, column.key());
            }
            sheet.range(row, 0, row + 1, columns.size() - 1)
                    .style()
                    .bold()
                    .borderStyle("thin")
                    .wrapText(true)
                    .set();
            sheet.freezePane(0, row + 2);
            row += 2;
            for (Row line : layout.rows()) {
                for (int c = 0; c < line.cells().size(); c++) {
                    if (line.cells().get(c) instanceof BigDecimal amount) {
                        sheet.value(row, c, amount);
                        sheet.style(row, c)
                                .format(StatementXlsxWriter.NUMBER_FORMAT)
                                .set();
                    } else if (!line.cells().get(c).toString().isEmpty()) {
                        sheet.value(row, c, line.cells().get(c).toString());
                    }
                }
                if (line.total()) {
                    sheet.range(row, 0, row, columns.size() - 1).style().bold().set();
                }
                row++;
            }
            row++;
            if (layout.numbered()) {
                sheet.value(row++, 0, layout.openedOn());
            }
            int middle = columns.size() / 2;
            int right = columns.size() - 2;
            sheet.value(row++, right, "Ngày ..... tháng ..... năm .......");
            sheet.value(row, 0, "Người ghi sổ");
            sheet.value(row, middle, "Kế toán trưởng");
            sheet.value(row++, right, "Người đại diện theo pháp luật");
            sheet.value(row, 0, "(Ký, họ tên)");
            sheet.value(row, middle, "(Ký, họ tên)");
            sheet.value(row, right, "(Ký, họ tên, đóng dấu)");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }
}
