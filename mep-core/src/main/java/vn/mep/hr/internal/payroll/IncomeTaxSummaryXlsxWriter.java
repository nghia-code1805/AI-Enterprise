package vn.mep.hr.internal.payroll;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;
import org.jspecify.annotations.Nullable;
import vn.mep.hr.internal.contract.TaxMethod;
import vn.mep.hr.internal.payroll.IncomeTaxSummaries.AnnualTaxView;
import vn.mep.hr.internal.payroll.IncomeTaxSummaries.IncomeTaxSummaryView;

/** Bảng kê Excel của tổng hợp thuế năm, mỗi người một dòng. */
final class IncomeTaxSummaryXlsxWriter {

    private static final String NUMBER = "#,##0;-#,##0;0";
    private static final int FIRST_NUMBER = 4;

    private static final List<Column> COLUMNS = List.of(
            new Column("Thu nhập chịu thuế", IncomeTaxSummaryView::taxableIncome),
            new Column("Bảo hiểm được trừ", IncomeTaxSummaryView::employeeInsurance),
            new Column("Số tháng người phụ thuộc", person -> BigDecimal.valueOf(person.dependentMonths())),
            new Column("Giảm trừ bản thân", annual(AnnualTaxView::selfDeduction)),
            new Column("Giảm trừ người phụ thuộc", annual(AnnualTaxView::dependentDeduction)),
            new Column("Thu nhập tính thuế", annual(AnnualTaxView::taxable)),
            new Column("Thuế phải nộp cả năm", annual(AnnualTaxView::tax)),
            new Column("Thuế đã khấu trừ", IncomeTaxSummaryView::taxWithheld),
            new Column("Còn phải nộp (âm: nộp thừa)", annual(AnnualTaxView::difference)));

    private IncomeTaxSummaryXlsxWriter() {}

    private interface Value extends Function<IncomeTaxSummaryView, @Nullable BigDecimal> {}

    private record Column(String title, Value value) {}

    private static Value annual(Function<AnnualTaxView, BigDecimal> value) {
        return person -> {
            AnnualTaxView annual = person.annual();
            return annual == null ? null : value.apply(annual);
        };
    }

    static byte[] write(int year, List<IncomeTaxSummaryView> people) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Workbook workbook = new Workbook(out, "MEP", "1.0")) {
            Worksheet sheet = workbook.newWorksheet("Năm " + year);
            sheet.width(1, 14);
            sheet.width(2, 28);
            sheet.width(3, 20);
            sheet.value(0, 0, "Tổng hợp thuế thu nhập cá nhân năm " + year);
            sheet.style(0, 0).bold().fontSize(13).set();
            sheet.value(1, 0, "Theo ngày trả lương; gồm số lũy kế đầu kỳ");
            int row = 3;
            title(sheet, row, 0, "STT");
            title(sheet, row, 1, "Mã nhân viên");
            title(sheet, row, 2, "Họ tên");
            title(sheet, row, 3, "Cách khấu trừ");
            for (int c = 0; c < COLUMNS.size(); c++) {
                title(sheet, row, FIRST_NUMBER + c, COLUMNS.get(c).title());
                sheet.width(FIRST_NUMBER + c, 16);
            }
            for (IncomeTaxSummaryView person : people) {
                row++;
                sheet.value(row, 0, row - 3);
                sheet.value(row, 1, person.employeeCode());
                sheet.value(row, 2, person.employeeName());
                sheet.value(
                        row,
                        3,
                        person.taxMethods().stream()
                                .map(IncomeTaxSummaryXlsxWriter::name)
                                .collect(Collectors.joining(", ")));
                for (int c = 0; c < COLUMNS.size(); c++) {
                    BigDecimal value = COLUMNS.get(c).value().apply(person);
                    if (value != null) {
                        sheet.value(row, FIRST_NUMBER + c, value);
                        sheet.style(row, FIRST_NUMBER + c).format(NUMBER).set();
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    private static void title(Worksheet sheet, int row, int column, String text) {
        sheet.value(row, column, text);
        sheet.style(row, column).bold().borderStyle("thin").wrapText(true).set();
    }

    private static String name(TaxMethod method) {
        return switch (method) {
            case PROGRESSIVE -> "Lũy tiến";
            case FLAT -> "Tỷ lệ cố định";
            case FLAT_COMMITTED -> "Đã cam kết, không khấu trừ";
            case NON_RESIDENT -> "Không cư trú";
        };
    }
}
