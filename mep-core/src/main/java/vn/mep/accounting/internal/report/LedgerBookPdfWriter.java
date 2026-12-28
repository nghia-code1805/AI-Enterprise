package vn.mep.accounting.internal.report;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.jspecify.annotations.Nullable;
import vn.mep.accounting.internal.report.LedgerBookLayout.Column;
import vn.mep.accounting.internal.report.LedgerBookLayout.Row;
import vn.mep.platform.kernel.PdfText;

/** Bản PDF khổ A4 của sổ kế toán, bảng có kẻ ô và tiêu đề cột lặp lại ở mỗi trang. */
final class LedgerBookPdfWriter {

    private static final int SHORT_EDGE = 595;
    private static final int LONG_EDGE = 842;
    private static final int MARGIN = 30;
    private static final int SIZE = 8;
    private static final int LINE_HEIGHT = 10;
    private static final int PADDING = 3;
    private static final int HEADER_LINES = 3;

    /** Cột hẹp hơn mức này (số trang, STT dòng) canh giữa. */
    private static final int NARROW = 35;

    private final PDDocument document;
    private final LedgerBookLayout layout;
    private final PdfText text;
    private final int pageWidth;
    private final int pageHeight;
    private PDPageContentStream stream;
    private int y;
    private int pageCount;
    private int firstPage;
    private int lastPage;

    private LedgerBookPdfWriter(PDDocument document, LedgerBookLayout layout) throws IOException {
        this.document = document;
        this.layout = layout;
        this.text = new PdfText(document);
        this.pageWidth = layout.landscape() ? LONG_EDGE : SHORT_EDGE;
        this.pageHeight = layout.landscape() ? SHORT_EDGE : LONG_EDGE;
        this.stream = addPage();
    }

    static byte[] write(LedgerBookLayout layout) {
        try (PDDocument document = new PDDocument()) {
            new LedgerBookPdfWriter(document, layout).render();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void render() throws IOException {
        heading();
        Long bookPage =
                layout.rows().isEmpty() ? null : layout.rows().getFirst().page();
        startPage(bookPage);
        for (Row row : layout.rows()) {
            List<List<String>> cells = wrap(row);
            int height = cells.stream().mapToInt(List::size).max().orElse(1) * LINE_HEIGHT + PADDING;
            boolean nextBookPage = row.page() != null && !row.page().equals(bookPage);
            if (nextBookPage || y - height < MARGIN + LINE_HEIGHT) {
                bookPage = row.page();
                stream.close();
                stream = addPage();
                startPage(bookPage);
            }
            row(row, cells, height);
        }
        footer();
        stream.close();
    }

    private PDPageContentStream addPage() throws IOException {
        PDPage page = new PDPage(new PDRectangle(pageWidth, pageHeight));
        document.addPage(page);
        pageCount++;
        y = pageHeight - MARGIN;
        PDPageContentStream added = new PDPageContentStream(document, page);
        added.setLineWidth(0.5f);
        return added;
    }

    /** Số trang ở chân trang và hàng tiêu đề cột. Sổ Nhật ký chung mang số trang của cả năm, sổ khác đánh từ 1. */
    private void startPage(@Nullable Long bookPage) throws IOException {
        lastPage = bookPage == null ? pageCount : Math.toIntExact(bookPage);
        if (firstPage == 0) {
            firstPage = lastPage;
        }
        centered(0, pageWidth, MARGIN - LINE_HEIGHT, "Trang " + lastPage, SIZE);
        columnHeader();
    }

    private void heading() throws IOException {
        int half = pageWidth / 2;
        text.draw(stream, MARGIN, y - LINE_HEIGHT, layout.company(), SIZE + 1);
        centered(half, pageWidth - half - MARGIN, y - LINE_HEIGHT, layout.formCode(), SIZE + 1);
        y -= LINE_HEIGHT + 2;
        List<String> address = text.wrap(layout.address(), SIZE + 1, half - 2 * MARGIN);
        List<String> basis = text.wrap(LedgerBookLayout.BASIS, SIZE, pageWidth - half - MARGIN);
        for (int i = 0; i < Math.max(address.size(), basis.size()); i++) {
            if (i < address.size()) {
                text.draw(stream, MARGIN, y - LINE_HEIGHT, address.get(i), SIZE + 1);
            }
            if (i < basis.size()) {
                centered(half, pageWidth - half - MARGIN, y - LINE_HEIGHT, basis.get(i), SIZE);
            }
            y -= LINE_HEIGHT;
        }
        y -= LINE_HEIGHT;
        centered(0, pageWidth, y - LINE_HEIGHT, layout.book().title(), SIZE + 5);
        y -= LINE_HEIGHT + 6;
        List<String> lines = new ArrayList<>(layout.header());
        if (!layout.status().isEmpty()) {
            lines.add(layout.status());
        }
        for (String line : lines) {
            for (String part : text.wrap(line, SIZE + 1, pageWidth - 2 * MARGIN)) {
                centered(0, pageWidth, y - LINE_HEIGHT, part, SIZE + 1);
                y -= LINE_HEIGHT + 2;
            }
        }
        text.draw(
                stream,
                pageWidth - MARGIN - text.width(LedgerBookLayout.UNIT, SIZE),
                y - LINE_HEIGHT,
                LedgerBookLayout.UNIT,
                SIZE);
        y -= LINE_HEIGHT + 4;
    }

    private void columnHeader() throws IOException {
        int height = (HEADER_LINES + 1) * LINE_HEIGHT + PADDING;
        int bottom = y - height;
        int groupBottom = y - LINE_HEIGHT - PADDING;
        List<Column> columns = layout.columns();
        int x = MARGIN;
        int i = 0;
        while (i < columns.size()) {
            Column column = columns.get(i);
            int end = i + 1;
            if (!column.group().isEmpty()) {
                while (end < columns.size() && columns.get(end).group().equals(column.group())) {
                    end++;
                }
            }
            int span = columns.subList(i, end).stream().mapToInt(Column::width).sum();
            box(x, y, span, height);
            if (column.group().isEmpty()) {
                lines(x, span, y, column.name(), HEADER_LINES + 1);
            } else {
                centered(x, span, y - LINE_HEIGHT, column.group(), SIZE);
                int left = x;
                for (Column member : columns.subList(i, end)) {
                    box(left, groupBottom, member.width(), groupBottom - bottom);
                    lines(left, member.width(), groupBottom, member.name(), HEADER_LINES);
                    left += member.width();
                }
            }
            x += span;
            i = end;
        }
        y = bottom;
        x = MARGIN;
        for (Column column : columns) {
            box(x, y, column.width(), LINE_HEIGHT + PADDING);
            centered(x, column.width(), y - LINE_HEIGHT, column.key(), SIZE);
            x += column.width();
        }
        y -= LINE_HEIGHT + PADDING;
    }

    private void lines(int x, int width, int top, String value, int available) throws IOException {
        List<String> parts = text.wrap(value, SIZE, width - 2 * PADDING);
        int start = top - Math.max(0, available - parts.size()) * LINE_HEIGHT / 2;
        for (String part : parts) {
            start -= LINE_HEIGHT;
            centered(x, width, start, part, SIZE);
        }
    }

    private List<List<String>> wrap(Row row) {
        List<List<String>> cells = new ArrayList<>();
        for (int i = 0; i < row.cells().size(); i++) {
            Object cell = row.cells().get(i);
            cells.add(
                    cell instanceof BigDecimal amount
                            ? List.of(StatementFiles.amount(amount))
                            : text.wrap(
                                    cell.toString(),
                                    SIZE,
                                    layout.columns().get(i).width() - 2 * PADDING));
        }
        return cells;
    }

    private void row(Row row, List<List<String>> cells, int height) throws IOException {
        int x = MARGIN;
        for (int i = 0; i < cells.size(); i++) {
            int width = layout.columns().get(i).width();
            box(x, y, width, height);
            int baseline = y - LINE_HEIGHT + 1;
            for (String part : cells.get(i)) {
                if (row.cells().get(i) instanceof BigDecimal) {
                    text.draw(stream, x + width - PADDING - text.width(part, SIZE), baseline, part, SIZE);
                } else if (part.length() == 1 || width <= NARROW) {
                    centered(x, width, baseline, part, SIZE);
                } else {
                    text.draw(stream, x + PADDING, baseline, part, SIZE);
                }
                baseline -= LINE_HEIGHT;
            }
            x += width;
        }
        y -= height;
    }

    private void footer() throws IOException {
        if (y - 9 * LINE_HEIGHT < MARGIN) {
            stream.close();
            stream = addPage();
            // Trang chữ ký tràn ra thuộc cùng trang sổ cuối của Nhật ký chung.
            lastPage = layout.book().form() == LedgerBookForm.S03A ? lastPage : pageCount;
            centered(0, pageWidth, MARGIN - LINE_HEIGHT, "Trang " + lastPage, SIZE);
        }
        y -= LINE_HEIGHT;
        if (layout.numbered()) {
            text.draw(
                    stream,
                    MARGIN,
                    y - LINE_HEIGHT,
                    "- Sổ này có " + (lastPage - firstPage + 1) + " trang, đánh số từ trang " + twoDigits(firstPage)
                            + " đến trang " + twoDigits(lastPage),
                    SIZE + 1);
            y -= LINE_HEIGHT + 2;
            text.draw(stream, MARGIN, y - LINE_HEIGHT, layout.openedOn(), SIZE + 1);
            y -= LINE_HEIGHT + 2;
        }
        int third = pageWidth / 3;
        centered(2 * third, third, y - LINE_HEIGHT, "Ngày ..... tháng ..... năm .......", SIZE + 1);
        y -= LINE_HEIGHT + 2;
        centered(0, third, y - LINE_HEIGHT, "Người ghi sổ", SIZE + 1);
        centered(third, third, y - LINE_HEIGHT, "Kế toán trưởng", SIZE + 1);
        centered(2 * third, third, y - LINE_HEIGHT, "Người đại diện theo pháp luật", SIZE + 1);
        y -= LINE_HEIGHT + 2;
        centered(0, third, y - LINE_HEIGHT, "(Ký, họ tên)", SIZE);
        centered(third, third, y - LINE_HEIGHT, "(Ký, họ tên)", SIZE);
        centered(2 * third, third, y - LINE_HEIGHT, "(Ký, họ tên, đóng dấu)", SIZE);
    }

    private static String twoDigits(int page) {
        return page < 10 ? "0" + page : String.valueOf(page);
    }

    private void centered(int x, int width, int baseline, String value, int size) throws IOException {
        text.draw(stream, x + (width - text.width(value, size)) / 2, baseline, value, size);
    }

    private void box(int x, int top, int width, int height) throws IOException {
        stream.addRect(x, top - height, width, height);
        stream.stroke();
    }
}
