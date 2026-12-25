package vn.mep.accounting.internal.report;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import vn.mep.platform.kernel.PdfText;

/**
 * Bản PDF khổ A4 của báo cáo tài chính (ADR 0043, mục 9), dựng bằng Apache PDFBox với {@link PdfText}. Phông chỉ có kiểu
 * thường nên dòng phần và nhóm in cỡ lớn hơn thay cho chữ đậm.
 */
final class StatementPdfWriter {

    static final String CONTENT_TYPE = "application/pdf";

    private static final int PAGE_WIDTH = 595;
    private static final int PAGE_HEIGHT = 842;
    private static final int MARGIN = 40;
    private static final int SIZE = 8;
    private static final int TITLE_SIZE = 12;
    private static final int LEADING = 12;
    // Hai cột số rộng khoảng 105 điểm, đủ cho số mười lăm chữ số có ngoặc ở cỡ chữ 8.
    private static final int NAME_WIDTH = 260;
    private static final int CODE_X = MARGIN + NAME_WIDTH + 6;
    private static final int CURRENT_RIGHT = 450;
    private static final int PREVIOUS_RIGHT = 555;

    private StatementPdfWriter() {}

    static byte[] write(FinancialStatement statement) {
        try (PDDocument document = new PDDocument()) {
            PdfText font = new PdfText(document);
            Pages pages = new Pages(
                    document, font, shorten(font, statement.currentLabel()), shorten(font, statement.previousLabel()));
            pages.text(MARGIN, StatementFiles.company(statement), SIZE);
            pages.text(
                    PREVIOUS_RIGHT - font.width("Mẫu số " + statement.formCode(), SIZE),
                    "Mẫu số " + statement.formCode(),
                    SIZE);
            pages.next();
            pages.next();
            pages.centered(statement.title(), TITLE_SIZE);
            pages.next();
            pages.centered(StatementFiles.period(statement), SIZE);
            pages.next();
            pages.centered(StatementFiles.status(statement), SIZE);
            pages.next();
            pages.text(PREVIOUS_RIGHT - font.width("Đơn vị tính: VND", SIZE), "Đơn vị tính: VND", SIZE);
            pages.next();
            pages.columnHeader();
            for (FinancialStatement.FinancialStatementLine line : statement.lines()) {
                int size = line.level() == 0 ? SIZE + 1 : SIZE;
                int indent = MARGIN + 8 * Math.max(0, line.level() - 1);
                List<String> wrapped = font.wrap(line.name(), size, NAME_WIDTH - (indent - MARGIN));
                for (int i = 0; i < wrapped.size(); i++) {
                    pages.ensureRoom(1);
                    pages.text(indent, wrapped.get(i), size);
                    if (i == wrapped.size() - 1) {
                        pages.text(CODE_X, line.code(), size);
                        pages.right(CURRENT_RIGHT, StatementFiles.amount(line.current()), size);
                        pages.right(PREVIOUS_RIGHT, StatementFiles.amount(line.previous()), size);
                    }
                    pages.next();
                }
            }
            pages.rule();
            if (!statement.warnings().isEmpty()) {
                pages.ensureRoom(2);
                pages.text(MARGIN, "Ghi chú:", SIZE);
                pages.next();
                for (FinancialStatement.FinancialStatementWarning warning : statement.warnings()) {
                    for (String part : font.wrap("- " + warning.message(), SIZE, PREVIOUS_RIGHT - MARGIN)) {
                        pages.ensureRoom(1);
                        pages.text(MARGIN, part, SIZE);
                        pages.next();
                    }
                }
            }
            pages.ensureRoom(6);
            pages.next();
            pages.right(PREVIOUS_RIGHT, "Lập, ngày ..... tháng ..... năm .......", SIZE);
            pages.next();
            pages.text(MARGIN + 20, "Người lập biểu", SIZE);
            pages.text(250, "Kế toán trưởng", SIZE);
            pages.text(460, "Giám đốc", SIZE);
            pages.next();
            pages.text(MARGIN + 20, "(Ký, họ tên)", SIZE);
            pages.text(250, "(Ký, họ tên)", SIZE);
            pages.text(460, "(Ký, họ tên, đóng dấu)", SIZE);
            pages.close();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Nhãn cột dài (có ngày) cắt phần trong ngoặc để vừa cột số. */
    private static String shorten(PdfText font, String label) {
        return font.width(label, SIZE) <= 100 || label.indexOf(" (") < 0
                ? label
                : label.substring(0, label.indexOf(" ("));
    }

    /** Con trỏ dòng qua các trang A4. */
    private static final class Pages {

        private final PDDocument document;
        private final PdfText font;
        private final String currentLabel;
        private final String previousLabel;
        private PDPageContentStream stream;
        private int y;
        private boolean tableStarted;

        Pages(PDDocument document, PdfText font, String currentLabel, String previousLabel) throws IOException {
            this.document = document;
            this.font = font;
            this.currentLabel = currentLabel;
            this.previousLabel = previousLabel;
            this.stream = newPage();
        }

        /** Dòng tiêu đề cột của bảng chỉ tiêu; in lại ở đầu mỗi trang sau khi bảng đã bắt đầu. */
        void columnHeader() throws IOException {
            tableStarted = true;
            rule();
            text(MARGIN, "Chỉ tiêu", SIZE);
            text(CODE_X, "Mã số", SIZE);
            right(CURRENT_RIGHT, currentLabel, SIZE);
            right(PREVIOUS_RIGHT, previousLabel, SIZE);
            next();
            rule();
        }

        private PDPageContentStream newPage() throws IOException {
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            y = PAGE_HEIGHT - MARGIN;
            return new PDPageContentStream(document, page);
        }

        void ensureRoom(int lines) throws IOException {
            if (y - lines * LEADING < MARGIN) {
                stream.close();
                stream = newPage();
                if (tableStarted) {
                    columnHeader();
                }
            }
        }

        void next() {
            y -= LEADING;
        }

        void text(int x, String text, int size) throws IOException {
            font.draw(stream, x, y, text, size);
        }

        void right(int rightX, String text, int size) throws IOException {
            text(rightX - font.width(text, size), text, size);
        }

        void centered(String text, int size) throws IOException {
            text((PAGE_WIDTH - font.width(text, size)) / 2, text, size);
        }

        void rule() throws IOException {
            int lineY = y + LEADING - 3;
            // Toán tử trạng thái đồ họa phải đứng trước khi mở đường vẽ (chuẩn PDF).
            stream.setLineWidth(0.5f);
            stream.moveTo(MARGIN, lineY);
            stream.lineTo(PREVIOUS_RIGHT, lineY);
            stream.stroke();
            y -= 3;
        }

        void close() throws IOException {
            stream.close();
        }
    }
}
