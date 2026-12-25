package vn.mep.hr.internal.payroll;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import vn.mep.hr.internal.paycomponent.PayComponentKind;
import vn.mep.hr.internal.payroll.PayslipQueries.PayslipDetailView;
import vn.mep.hr.internal.payroll.PayslipQueries.PayslipView;
import vn.mep.hr.internal.payroll.PayslipQueries.PrintedSlip;

/** Phiếu lương một người, khổ A4 (PDFBox, phông Liberation Sans đi kèm thư viện). Các dòng cùng khoản gộp thành một. */
final class PayslipPdfWriter {

    static final String CONTENT_TYPE = "application/pdf";

    private static final String FONT = "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf";

    // Tọa độ và cỡ chữ là điểm nguyên: quy tắc kiến trúc cấm số thực ở field và chữ ký.
    private static final int PAGE_WIDTH = 595;
    private static final int TOP = 800;
    private static final int BOTTOM = 50;
    private static final int LEFT = 50;
    private static final int RIGHT = 545;
    private static final int SIZE = 10;
    private static final int HEADING = 12;
    private static final int TITLE = 14;
    private static final int LEADING = 16;

    private final PDDocument document;
    private final PDType0Font font;
    private PDPageContentStream stream;
    private int y;

    private PayslipPdfWriter(PDDocument document, PDType0Font font) throws IOException {
        this.document = document;
        this.font = font;
        this.stream = page();
    }

    static byte[] write(PrintedSlip slip) {
        try (PDDocument document = new PDDocument();
                InputStream fontData = Objects.requireNonNull(
                        PayslipPdfWriter.class.getResourceAsStream(FONT), "Thiếu phông " + FONT)) {
            PayslipPdfWriter writer = new PayslipPdfWriter(document, PDType0Font.load(document, fontData));
            writer.content(slip);
            writer.stream.close();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void content(PrintedSlip printed) throws IOException {
        PayslipDetailView detail = printed.detail();
        PayslipView slip = detail.payslip();
        line(printed.head().company(), "");
        y -= LEADING;
        centered("PHIẾU LƯƠNG", TITLE);
        centered(PayrollFiles.period(printed.head()), SIZE);
        centered(PayrollFiles.status(printed.head()), SIZE);
        y -= LEADING;
        line("Mã nhân viên", slip.employeeCode());
        line("Họ tên", slip.employeeName());
        line("Công làm việc", PayrollFiles.number(slip.workedDays()));
        line("Công hưởng lương", PayrollFiles.number(slip.paidDays()));
        line("Giờ làm thêm", PayrollFiles.number(slip.overtimeHours()));
        line("Giờ làm ban đêm", PayrollFiles.number(slip.nightHours()));
        section("Thu nhập", detail, PayComponentKind.EARNING);
        line("Tổng thu nhập", PayrollFiles.number(slip.gross()));
        section("Khấu trừ", detail, PayComponentKind.DEDUCTION);
        heading("Thực lĩnh", PayrollFiles.number(slip.net()));
        y -= LEADING;
        line("Thu nhập không chịu thuế", PayrollFiles.number(slip.exempt()));
        line("Số người phụ thuộc", String.valueOf(slip.dependents()));
        line("Thu nhập tính thuế", PayrollFiles.number(slip.taxable()));
        section("Doanh nghiệp đóng thêm", detail, PayComponentKind.EMPLOYER_COST);
        line("Đơn vị tính: VND", "");
    }

    private void section(String title, PayslipDetailView detail, PayComponentKind kind) throws IOException {
        Map<String, BigDecimal> amounts = new LinkedHashMap<>();
        detail.lines().stream()
                .filter(line -> line.kind() == kind)
                .forEach(line -> amounts.merge(line.name(), line.amount(), BigDecimal::add));
        y -= LEADING / 2;
        heading(title, "");
        for (Map.Entry<String, BigDecimal> entry : amounts.entrySet()) {
            line(entry.getKey(), PayrollFiles.number(entry.getValue()));
        }
    }

    private void heading(String label, String value) throws IOException {
        room();
        text(LEFT, label, HEADING);
        text(RIGHT - width(value, HEADING), value, HEADING);
        y -= LEADING;
    }

    private void line(String label, String value) throws IOException {
        room();
        text(LEFT, label, SIZE);
        text(RIGHT - width(value, SIZE), value, SIZE);
        y -= LEADING;
    }

    private void centered(String text, int size) throws IOException {
        room();
        text((PAGE_WIDTH - width(text, size)) / 2, text, size);
        y -= LEADING;
    }

    private void room() throws IOException {
        if (y < BOTTOM) {
            stream.close();
            stream = page();
        }
    }

    private PDPageContentStream page() throws IOException {
        PDPage page = new PDPage(PDRectangle.A4);
        document.addPage(page);
        y = TOP;
        return new PDPageContentStream(document, page);
    }

    private void text(int x, String text, int size) throws IOException {
        if (text.isEmpty()) {
            return;
        }
        stream.beginText();
        stream.setFont(font, size);
        stream.newLineAtOffset(x, y);
        stream.showText(printable(text));
        stream.endText();
    }

    private int width(String text, int size) throws IOException {
        return (int) Math.ceil(font.getStringWidth(printable(text)) / 1000.0 * size);
    }

    /** Tên người dùng nhập có thể chứa ký tự mà phông không có; thay bằng dấu hỏi để phiếu vẫn in được. */
    private String printable(String text) {
        StringBuilder result = new StringBuilder();
        text.codePoints().forEach(point -> {
            boolean known;
            try {
                known = font.getStringWidth(Character.toString(point)) >= 0;
            } catch (IOException | IllegalArgumentException e) {
                known = false;
            }
            result.appendCodePoint(known ? point : '?');
        });
        return result.toString();
    }
}
