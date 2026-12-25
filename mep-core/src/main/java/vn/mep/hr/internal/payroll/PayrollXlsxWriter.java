package vn.mep.hr.internal.payroll;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;
import vn.mep.hr.internal.calendar.DayType;
import vn.mep.hr.internal.paycomponent.PayComponentKind;
import vn.mep.hr.internal.paycomponent.SystemPayComponent;
import vn.mep.hr.internal.payroll.PayslipQueries.Export;
import vn.mep.hr.internal.payroll.PayslipQueries.Hours;
import vn.mep.hr.internal.payroll.PayslipQueries.PayslipLineView;
import vn.mep.hr.internal.payroll.PayslipQueries.PayslipView;

/** Bảng kê Excel của bảng lương, mỗi người một dòng và dòng tổng ở cuối. */
final class PayrollXlsxWriter {

    static final String CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String MONEY = "#,##0;-#,##0;\"\"";
    private static final String QUANTITY = "#,##0.####;-#,##0.####;\"\"";
    private static final int FIRST_NUMBER = 3;

    private PayrollXlsxWriter() {}

    private record Column(String title, String format, Function<PayslipView, BigDecimal> value) {}

    static byte[] write(Export export, PayrollExportKind kind) {
        List<Column> columns = switch (kind) {
            case PAYROLL -> payroll(export);
            case INSURANCE -> insurance(export);
            case INCOME_TAX -> incomeTax();
            case OVERTIME -> overtime(export);
        };
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Workbook workbook = new Workbook(out, "MEP", "1.0")) {
            Worksheet sheet = workbook.newWorksheet("Tháng " + export.head().month());
            sheet.width(1, 14);
            sheet.width(2, 28);
            sheet.value(0, 0, export.head().company());
            sheet.value(1, 0, kind.title());
            sheet.style(1, 0).bold().fontSize(13).set();
            sheet.value(2, 0, PayrollFiles.period(export.head()));
            sheet.value(3, 0, PayrollFiles.status(export.head()));
            int row = 5;
            List<String> titles = new ArrayList<>(List.of("STT", "Mã nhân viên", "Họ tên"));
            columns.forEach(column -> titles.add(column.title()));
            for (int c = 0; c < titles.size(); c++) {
                sheet.value(row, c, titles.get(c));
                sheet.style(row, c).bold().borderStyle("thin").wrapText(true).set();
                if (c >= FIRST_NUMBER) {
                    sheet.width(c, 16);
                }
            }
            row++;
            BigDecimal[] totals = new BigDecimal[columns.size()];
            java.util.Arrays.fill(totals, BigDecimal.ZERO);
            int order = 1;
            for (PayslipView slip : export.slips()) {
                sheet.value(row, 0, order++);
                sheet.value(row, 1, slip.employeeCode());
                sheet.value(row, 2, slip.employeeName());
                for (int c = 0; c < columns.size(); c++) {
                    BigDecimal value = columns.get(c).value().apply(slip);
                    totals[c] = totals[c].add(value);
                    number(sheet, row, c, columns.get(c), value);
                }
                row++;
            }
            sheet.value(row, 2, "Tổng cộng");
            sheet.style(row, 2).bold().set();
            for (int c = 0; c < columns.size(); c++) {
                number(sheet, row, c, columns.get(c), totals[c]);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    private static void number(Worksheet sheet, int row, int index, Column column, BigDecimal value) {
        sheet.value(row, FIRST_NUMBER + index, value);
        sheet.style(row, FIRST_NUMBER + index).format(column.format()).set();
    }

    private static List<Column> payroll(Export export) {
        List<Column> columns = new ArrayList<>(List.of(
                new Column("Công làm việc", QUANTITY, PayslipView::workedDays),
                new Column("Công hưởng lương", QUANTITY, PayslipView::paidDays)));
        columns.addAll(components(export, PayComponentKind.EARNING));
        columns.add(new Column("Tổng thu nhập", MONEY, PayslipView::gross));
        columns.addAll(components(export, PayComponentKind.DEDUCTION));
        columns.add(new Column("Thực lĩnh", MONEY, PayslipView::net));
        return columns;
    }

    private static List<Column> insurance(Export export) {
        List<Column> columns = new ArrayList<>(List.of(
                new Column("Lương đóng BHXH, BHYT", MONEY, PayslipView::socialBase),
                new Column("Lương đóng BHTN", MONEY, PayslipView::unemploymentBase)));
        for (SystemPayComponent component : SystemPayComponent.values()) {
            boolean employeeFund = component == SystemPayComponent.SI_EMPLOYEE
                    || component == SystemPayComponent.HI_EMPLOYEE
                    || component == SystemPayComponent.UI_EMPLOYEE;
            if (employeeFund || component.kind() == PayComponentKind.EMPLOYER_COST) {
                columns.add(component(export, component.name(), component.displayName()));
            }
        }
        return columns;
    }

    private static List<Column> incomeTax() {
        return List.of(
                new Column("Tổng thu nhập", MONEY, PayslipView::gross),
                new Column("Thu nhập không chịu thuế", MONEY, PayslipView::exempt),
                new Column("Bảo hiểm được trừ", MONEY, PayslipView::employeeInsurance),
                new Column("Số người phụ thuộc", QUANTITY, slip -> BigDecimal.valueOf(slip.dependents())),
                new Column("Thu nhập tính thuế", MONEY, PayslipView::taxable),
                new Column("Thuế khấu trừ", MONEY, PayslipView::incomeTax));
    }

    private static List<Column> overtime(Export export) {
        List<Column> columns = new ArrayList<>();
        columns.add(hours(export, "Giờ thường ban đêm", hours -> true, Hours::night));
        for (DayType type : DayType.values()) {
            String day = switch (type) {
                case NORMAL -> "ngày thường";
                case REST -> "ngày nghỉ";
                case HOLIDAY -> "ngày lễ";
            };
            Predicate<Hours> ofType = hours -> type.name().equals(hours.dayType());
            columns.add(hours(export, "Giờ làm thêm " + day + ", ban ngày", ofType, Hours::overtimeDay));
            columns.add(hours(export, "Giờ làm thêm " + day + ", ban đêm", ofType, Hours::overtimeNight));
        }
        for (SystemPayComponent component : List.of(SystemPayComponent.NIGHT_ALLOWANCE, SystemPayComponent.OVERTIME)) {
            columns.add(component(export, component.name(), component.displayName()));
            columns.add(new Column(
                    component.displayName() + ", phần miễn thuế",
                    MONEY,
                    slip -> sum(export, slip, component.name(), PayslipLineView::exempt)));
        }
        return columns;
    }

    private static Column hours(
            Export export, String title, Predicate<Hours> filter, Function<Hours, BigDecimal> value) {
        return new Column(
                title,
                QUANTITY,
                slip -> export.hours().stream()
                        .filter(hours -> hours.payslipId().equals(slip.id()))
                        .filter(filter)
                        .map(value)
                        .reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    /** Mỗi khoản có mặt trong bảng lương một cột, theo thứ tự in trên phiếu lương. */
    private static List<Column> components(Export export, PayComponentKind kind) {
        Map<String, String> names = new LinkedHashMap<>();
        export.slips()
                .forEach(slip -> export.lines().getOrDefault(slip.id(), List.of()).stream()
                        .filter(line -> line.kind() == kind)
                        .forEach(line -> names.putIfAbsent(line.componentCode(), line.name())));
        return names.entrySet().stream()
                .map(entry -> component(export, entry.getKey(), entry.getValue()))
                .toList();
    }

    private static Column component(Export export, String code, String name) {
        return new Column(name, MONEY, slip -> sum(export, slip, code, PayslipLineView::amount));
    }

    private static BigDecimal sum(
            Export export, PayslipView slip, String code, Function<PayslipLineView, BigDecimal> value) {
        return export.lines().getOrDefault(slip.id(), List.of()).stream()
                .filter(line -> line.componentCode().equals(code))
                .map(value)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
