package vn.mep.platform.internal.print;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDPageContentStream.AppendMode;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.PdfText;
import vn.mep.platform.kernel.PrintedDocument;
import vn.mep.platform.kernel.PrintedDocument.Column;
import vn.mep.platform.kernel.PrintedDocument.Field;
import vn.mep.platform.kernel.PrintedDocument.Issuer;
import vn.mep.platform.kernel.PrintedDocument.Signature;
import vn.mep.platform.kernel.PrintedDocument.Table;

/**
 * Vẽ một chứng từ lên khổ A4 đứng. Bảng dài thì sang trang và nhắc lại tên cột; phần cộng và ô ký không bị cắt đôi. Tọa độ và cỡ chữ là điểm
 * nguyên, vì quy tắc kiến trúc cấm số thực ở field và chữ ký.
 */
final class PrintedDocumentPdf {

    private static final int WIDTH = 595;
    private static final int HEIGHT = 842;
    private static final int MARGIN = 36;
    private static final int CONTENT = WIDTH - 2 * MARGIN;
    /** Chừa chỗ cho dòng báo bản nháp ở đầu và số trang ở cuối. */
    private static final int TOP = HEIGHT - 44;

    private static final int BOTTOM = 44;
    private static final int SMALL = 8;
    private static final int SIZE = 9;
    private static final int BODY = 10;
    private static final int TITLE = 16;
    private static final int LINE = 12;
    private static final int PADDING = 3;
    private static final int GAP = 10;
    /** Khoảng trống để ký tay dưới tên ô. */
    private static final int SIGNING = 60;

    private static final String BLANK = "........................................";

    private final PDDocument document;
    private final PdfText text;
    private final PrintedDocument content;
    private final List<Column> columns;
    private final int[] widths;
    private PDPageContentStream stream;
    private int y;

    private PrintedDocumentPdf(PDDocument document, PrintedDocument content) throws IOException {
        this.document = document;
        this.text = new PdfText(document);
        this.content = content;
        Table table = content.table();
        this.columns = table == null ? List.of() : table.columns();
        this.widths = widths(columns);
        this.stream = page();
    }

    /**
     * @param banner dòng in ở đầu mọi trang; trống là không có
     * @param trail  các dòng nhỏ ở cuối chứng từ
     */
    static byte[] write(
            PrintedDocument content,
            @Nullable String docNo,
            LocalDate docDate,
            @Nullable String banner,
            List<String> trail) {
        try (PDDocument document = new PDDocument()) {
            PrintedDocumentPdf pdf = new PrintedDocumentPdf(document, content);
            pdf.render(docNo, docDate, trail);
            pdf.stream.close();
            pdf.decorate(banner);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static int[] widths(List<Column> columns) {
        int fixed = columns.stream().mapToInt(Column::width).sum();
        return columns.stream()
                .mapToInt(column -> column.width() == 0 ? CONTENT - fixed : column.width())
                .toArray();
    }

    private void render(@Nullable String docNo, LocalDate docDate, List<String> trail) throws IOException {
        letterhead();
        centered(content.title(), TITLE);
        centered(
                "Ngày " + docDate.getDayOfMonth() + " tháng " + docDate.getMonthValue() + " năm " + docDate.getYear(),
                BODY);
        for (String subtitle : content.subtitles()) {
            centered(subtitle, BODY);
        }
        List<String> corner = new ArrayList<>();
        corner.add("Số: " + (docNo == null ? "(cấp khi duyệt)" : docNo));
        corner.addAll(content.cornerLines());
        for (String line : corner) {
            y -= LINE;
            text.draw(stream, WIDTH - MARGIN - 150, y, line, BODY);
        }
        y -= GAP / 2;
        for (Field field : content.fields()) {
            field(field);
        }
        Table table = content.table();
        if (table != null) {
            y -= GAP;
            header();
            for (List<String> row : table.rows()) {
                row(row);
            }
            List<String> totalRow = table.totalRow();
            if (totalRow != null) {
                row(totalRow);
            }
            totals();
        }
        for (Field remark : content.remarks()) {
            field(remark);
        }
        signatures();
        trail(trail);
    }

    private void letterhead() throws IOException {
        Issuer issuer = content.issuer();
        int half = content.formLines().isEmpty() ? CONTENT : CONTENT / 2 - GAP;
        List<String> left = new ArrayList<>(text.wrap(issuer.name(), BODY, half));
        detail(left, "Địa chỉ: ", issuer.address(), half);
        detail(left, "Mã số thuế: ", issuer.taxCode(), half);
        detail(left, "Điện thoại: ", issuer.phone(), half);
        detail(left, "Bộ phận: ", issuer.department(), half);
        List<String> right = new ArrayList<>();
        for (String line : content.formLines()) {
            right.addAll(text.wrap(line, SMALL, half));
        }
        int start = y;
        for (String line : left) {
            y -= LINE;
            text.draw(stream, MARGIN, y, line, BODY);
        }
        int rightY = start;
        for (String line : right) {
            rightY -= LINE;
            int x = WIDTH - MARGIN - half + (half - text.width(line, SMALL)) / 2;
            text.draw(stream, x, rightY, line, SMALL);
        }
        y = Math.min(y, rightY) - GAP;
    }

    private void detail(List<String> lines, String label, @Nullable String value, int width) {
        if (value != null && !value.isBlank()) {
            lines.addAll(text.wrap(label + value, BODY, width));
        }
    }

    private void centered(String line, int size) throws IOException {
        for (String part : text.wrap(line, size, CONTENT)) {
            y -= size + PADDING;
            text.draw(stream, (WIDTH - text.width(part, size)) / 2, y, part, size);
        }
    }

    private void field(Field field) throws IOException {
        String value = field.value();
        String line = field.label() + ": " + (value == null || value.isBlank() ? BLANK : value);
        for (String part : text.wrap(line, BODY, CONTENT)) {
            room(LINE + PADDING);
            y -= LINE + PADDING;
            text.draw(stream, MARGIN, y, part, BODY);
        }
    }

    /** Hàng tên chung (nếu có cột gộp), hàng tên cột và hàng ký hiệu của mẫu biểu. */
    private void header() throws IOException {
        boolean grouped = columns.stream().anyMatch(column -> column.group() != null);
        List<List<String>> names = new ArrayList<>();
        int most = 1;
        for (int c = 0; c < columns.size(); c++) {
            List<String> parts = text.wrap(columns.get(c).title(), SIZE, widths[c] - 2 * PADDING);
            names.add(parts);
            most = Math.max(most, parts.size());
        }
        int upper = grouped ? LINE + PADDING : 0;
        int height = upper + most * LINE + PADDING;
        room(height + 3 * LINE);
        int x = MARGIN;
        for (int c = 0; c < columns.size(); c++) {
            String group = columns.get(c).group();
            int top = group == null ? y : y - upper;
            box(x, top, widths[c], height - (y - top));
            if (group != null && (c == 0 || !group.equals(columns.get(c - 1).group()))) {
                int span = 0;
                for (int next = c;
                        next < columns.size() && group.equals(columns.get(next).group());
                        next++) {
                    span += widths[next];
                }
                box(x, y, span, upper);
                text.draw(stream, x + (span - text.width(group, SIZE)) / 2, y - LINE, group, SIZE);
            }
            int free = height - (y - top) - names.get(c).size() * LINE - PADDING;
            int line = top - free / 2 - LINE;
            for (String part : names.get(c)) {
                text.draw(stream, x + (widths[c] - text.width(part, SIZE)) / 2, line, part, SIZE);
                line -= LINE;
            }
            x += widths[c];
        }
        y -= height;
        if (columns.stream().anyMatch(column -> column.mark() != null)) {
            x = MARGIN;
            for (int c = 0; c < columns.size(); c++) {
                String mark = Objects.requireNonNullElse(columns.get(c).mark(), "");
                box(x, y, widths[c], LINE + PADDING);
                text.draw(stream, x + (widths[c] - text.width(mark, SMALL)) / 2, y - LINE + 1, mark, SMALL);
                x += widths[c];
            }
            y -= LINE + PADDING;
        }
    }

    private void row(List<String> cells) throws IOException {
        List<List<String>> wrapped = new ArrayList<>();
        int most = 1;
        for (int c = 0; c < cells.size(); c++) {
            List<String> parts = text.wrap(cells.get(c), SIZE, widths[c] - 2 * PADDING);
            wrapped.add(parts);
            most = Math.max(most, parts.size());
        }
        int height = most * LINE + PADDING;
        if (y - height < BOTTOM) {
            nextPage();
            header();
        }
        int x = MARGIN;
        for (int c = 0; c < wrapped.size(); c++) {
            box(x, y, widths[c], height);
            boolean right = columns.get(c).number();
            int line = y - LINE;
            for (String part : wrapped.get(c)) {
                int left = right ? x + widths[c] - PADDING - text.width(part, SIZE) : x + PADDING;
                text.draw(stream, left, line, part, SIZE);
                line -= LINE;
            }
            x += widths[c];
        }
        y -= height;
    }

    private void totals() throws IOException {
        if (content.totals().isEmpty()) {
            y -= PADDING;
            return;
        }
        room(content.totals().size() * (LINE + PADDING) + PADDING);
        y -= PADDING;
        for (Field total : content.totals()) {
            y -= LINE + PADDING;
            String value = Objects.requireNonNullElse(total.value(), "");
            text.draw(stream, WIDTH - MARGIN - PADDING - text.width(value, BODY), y, value, BODY);
            text.draw(stream, WIDTH - MARGIN - 110 - text.width(total.label(), BODY), y, total.label(), BODY);
        }
    }

    private void signatures() throws IOException {
        List<Signature> signatures = content.signatures();
        if (signatures.isEmpty()) {
            return;
        }
        int each = CONTENT / signatures.size();
        List<List<String>> blocks = new ArrayList<>();
        int most = 0;
        for (Signature signature : signatures) {
            List<String> lines = new ArrayList<>(text.wrap(signature.title(), BODY, each - PADDING));
            for (String hint : signature.hints()) {
                lines.addAll(text.wrap(hint, BODY, each - PADDING));
            }
            blocks.add(lines);
            most = Math.max(most, lines.size());
        }
        room(GAP + (most + 1) * LINE + SIGNING);
        y -= GAP + LINE;
        String date = "Ngày ...... tháng ...... năm ..........";
        text.draw(stream, WIDTH - MARGIN - text.width(date, BODY), y, date, BODY);
        for (int s = 0; s < blocks.size(); s++) {
            int line = y - LINE - PADDING;
            for (String part : blocks.get(s)) {
                text.draw(stream, MARGIN + s * each + (each - text.width(part, BODY)) / 2, line, part, BODY);
                line -= LINE;
            }
        }
        y -= most * LINE + SIGNING;
    }

    private void trail(List<String> trail) throws IOException {
        for (String entry : trail) {
            for (String part : text.wrap(entry, SMALL, CONTENT)) {
                room(LINE);
                y -= LINE;
                text.draw(stream, MARGIN, y, part, SMALL);
            }
        }
    }

    /** Vẽ sau cùng vì tới đây mới biết chứng từ có mấy trang. */
    private void decorate(@Nullable String banner) throws IOException {
        int pages = document.getNumberOfPages();
        for (int p = 0; p < pages; p++) {
            try (PDPageContentStream over =
                    new PDPageContentStream(document, document.getPage(p), AppendMode.APPEND, true, true)) {
                if (banner != null) {
                    text.draw(over, (WIDTH - text.width(banner, BODY)) / 2, HEIGHT - 30, banner, BODY);
                }
                String number = "Trang " + (p + 1) + "/" + pages;
                text.draw(over, WIDTH - MARGIN - text.width(number, SMALL), 26, number, SMALL);
            }
        }
    }

    private void room(int height) throws IOException {
        if (y - height < BOTTOM) {
            nextPage();
        }
    }

    private void nextPage() throws IOException {
        stream.close();
        stream = page();
    }

    private PDPageContentStream page() throws IOException {
        PDPage added = new PDPage(new PDRectangle(WIDTH, HEIGHT));
        document.addPage(added);
        y = TOP;
        PDPageContentStream opened = new PDPageContentStream(document, added);
        opened.setLineWidth(0.5f);
        return opened;
    }

    private void box(int x, int top, int width, int height) throws IOException {
        stream.addRect(x, top - height, width, height);
        stream.stroke();
    }
}
