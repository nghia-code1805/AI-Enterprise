package vn.mep.inventory.internal.placement;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;
import vn.mep.inventory.MoveDirection;
import vn.mep.inventory.internal.placement.PickingList.PickingLine;
import vn.mep.inventory.internal.placement.PickingList.PickingMove;
import vn.mep.inventory.internal.placement.PickingList.PickingPart;
import vn.mep.platform.kernel.PdfText;

/** Bản in của danh sách đi lấy hàng: PDF khổ A4 có cột trống để đánh dấu, và Excel có số lượng là ô số thật. */
final class PickingListFiles {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final String TITLE = "DANH SÁCH LẤY HÀNG";
    private static final String UNPLACED = "Chưa xếp ô";
    private static final int QUANTITY_COLUMN = 4;

    private record Column(String name, int width) {}

    /** Tổng bề rộng 535 điểm: khổ A4 đứng trừ hai lề. */
    private static final List<Column> COLUMNS = List.of(
            new Column("Ô", 65),
            new Column("Mặt hàng", 150),
            new Column("Lô", 75),
            new Column("Hạn dùng", 52),
            new Column("Số lượng", 55),
            new Column("ĐVT", 38),
            new Column("Chia theo phiếu", 65),
            new Column("Đã lấy", 35));

    private PickingListFiles() {}

    static byte[] pdf(PickingList list) {
        try (PDDocument document = new PDDocument()) {
            new Pdf(document).render(list);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static byte[] xlsx(PickingList list) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Workbook workbook = new Workbook(out, "MEP", "1.0")) {
            Worksheet sheet = workbook.newWorksheet("Lay hang");
            for (int c = 0; c < COLUMNS.size(); c++) {
                sheet.width(c, Math.max(10, COLUMNS.get(c).width() / 5));
            }
            int row = 0;
            sheet.value(row, 0, TITLE + " - KHO " + list.warehouseCode());
            sheet.style(row++, 0).bold().fontSize(13).set();
            for (PickingMove move : list.moves()) {
                sheet.value(row++, 0, describe(move));
            }
            row++;
            for (int c = 0; c < COLUMNS.size(); c++) {
                sheet.value(row, c, COLUMNS.get(c).name());
            }
            sheet.range(row, 0, row, COLUMNS.size() - 1)
                    .style()
                    .bold()
                    .borderStyle("thin")
                    .set();
            sheet.freezePane(0, row + 1);
            row++;
            for (PickingLine line : list.lines()) {
                List<String> cells = cells(line);
                for (int c = 0; c < cells.size(); c++) {
                    if (c == QUANTITY_COLUMN) {
                        BigDecimal quantity = line.quantity().stripTrailingZeros();
                        sheet.value(row, c, quantity);
                        // Số nguyên mà dùng phần lẻ tùy chọn thì Excel hiện dấu phẩy thừa ở cuối.
                        sheet.style(row, c)
                                .format(quantity.scale() > 0 ? "#,##0.####" : "#,##0")
                                .set();
                    } else if (!cells.get(c).isEmpty()) {
                        sheet.value(row, c, cells.get(c));
                    }
                }
                row++;
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    private static String describe(PickingMove move) {
        StringBuilder text = new StringBuilder("(" + move.sequence() + ") ")
                .append(move.direction() == MoveDirection.TRANSFER ? "Phiếu chuyển" : "Phiếu xuất")
                .append(" ngày ")
                .append(DAY.format(move.docDate()));
        for (String part : new String[] {
            move.partnerName(), move.toWarehouseCode() == null ? null : "đến kho " + move.toWarehouseCode(), move.note()
        }) {
            if (part != null && !part.isBlank()) {
                text.append(" - ").append(part.strip());
            }
        }
        return text.toString();
    }

    private static List<String> cells(PickingLine line) {
        List<String> shares = new ArrayList<>();
        for (PickingPart part : line.parts()) {
            shares.add("(" + part.sequence() + ")\u00a0" + number(part.quantity()));
        }
        return List.of(
                line.locationId() == null ? UNPLACED : String.valueOf(line.locationCode()),
                line.itemCode() + " - " + line.itemName(),
                line.lotNo() == null ? "" : line.lotNo(),
                line.expiryDate() == null ? "" : DAY.format(line.expiryDate()),
                number(line.quantity()),
                line.uomName(),
                String.join(" ", shares),
                "");
    }

    /** Số kiểu Việt Nam, bỏ số 0 thừa sau dấu phẩy. */
    private static String number(BigDecimal value) {
        DecimalFormatSymbols symbols = new DecimalFormatSymbols(Locale.ROOT);
        symbols.setGroupingSeparator('.');
        symbols.setDecimalSeparator(',');
        return new DecimalFormat("#,##0.####", symbols).format(value);
    }

    private static final class Pdf {

        private static final int WIDTH = 595;
        private static final int HEIGHT = 842;
        private static final int MARGIN = 30;
        private static final int SIZE = 8;
        private static final int LINE_HEIGHT = 10;
        private static final int PADDING = 3;

        private final PDDocument document;
        private final PdfText text;
        private PDPageContentStream stream;
        private int y;
        private int page;

        Pdf(PDDocument document) throws IOException {
            this.document = document;
            this.text = new PdfText(document);
            this.stream = addPage();
        }

        void render(PickingList list) throws IOException {
            write(TITLE + " - KHO " + list.warehouseCode(), SIZE + 5);
            y -= PADDING;
            for (PickingMove move : list.moves()) {
                for (String part : text.wrap(describe(move), SIZE + 1, WIDTH - 2 * MARGIN)) {
                    if (y < MARGIN + 3 * LINE_HEIGHT) {
                        nextPage();
                    }
                    write(part, SIZE + 1);
                }
            }
            y -= LINE_HEIGHT;
            header();
            for (PickingLine line : list.lines()) {
                row(cells(line));
            }
            stream.close();
        }

        private PDPageContentStream addPage() throws IOException {
            PDPage added = new PDPage(new PDRectangle(WIDTH, HEIGHT));
            document.addPage(added);
            page++;
            y = HEIGHT - MARGIN;
            PDPageContentStream opened = new PDPageContentStream(document, added);
            opened.setLineWidth(0.5f);
            text.draw(opened, WIDTH - MARGIN - 40, MARGIN - LINE_HEIGHT, "Trang " + page, SIZE);
            return opened;
        }

        private void nextPage() throws IOException {
            stream.close();
            stream = addPage();
        }

        private void write(String line, int size) throws IOException {
            y -= size + PADDING;
            text.draw(stream, MARGIN, y, line, size);
        }

        private void header() throws IOException {
            row(COLUMNS.stream().map(Column::name).toList(), false);
        }

        private void row(List<String> cells) throws IOException {
            row(cells, true);
        }

        private void row(List<String> cells, boolean repeatHeader) throws IOException {
            List<List<String>> wrapped = new ArrayList<>();
            int most = 1;
            for (int c = 0; c < cells.size(); c++) {
                List<String> parts =
                        text.wrap(cells.get(c), SIZE, COLUMNS.get(c).width() - 2 * PADDING);
                wrapped.add(parts);
                most = Math.max(most, parts.size());
            }
            int height = most * LINE_HEIGHT + PADDING;
            if (y - height < MARGIN) {
                nextPage();
                if (repeatHeader) {
                    header();
                }
            }
            int x = MARGIN;
            for (int c = 0; c < wrapped.size(); c++) {
                int width = COLUMNS.get(c).width();
                stream.addRect(x, y - height, width, height);
                stream.stroke();
                int line = y - LINE_HEIGHT;
                for (String part : wrapped.get(c)) {
                    int left = repeatHeader && c == QUANTITY_COLUMN
                            ? x + width - PADDING - text.width(part, SIZE)
                            : x + PADDING;
                    text.draw(stream, left, line, part, SIZE);
                    line -= LINE_HEIGHT;
                }
                x += width;
            }
            y -= height;
        }
    }
}
