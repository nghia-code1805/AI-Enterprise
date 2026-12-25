package vn.mep.inventory.internal.label;

import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.google.zxing.qrcode.encoder.ByteMatrix;
import com.google.zxing.qrcode.encoder.Encoder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import vn.mep.platform.kernel.PdfText;

/**
 * Bản in của tem kho: mã QR bên trái, chữ bên phải. Mã QR vẽ bằng ô vuông vector, cạnh là số điểm nguyên lớn nhất vừa chiều cao tem, nên in
 * ở độ phân giải nào cũng nét.
 */
final class StockLabelPdfWriter {

    /** Khổ giấy in tem. */
    enum LabelSize {
        /** Cuộn tem, mỗi trang một tem 50 × 30 mm. */
        ROLL_50X30(50, 30, 50, 30, 1, 1, 2),

        /** Tờ A4 chia 24 tem 70 × 37 mm. */
        A4_24(210, 297, 70, 37, 3, 8, 8);

        private final int pageWidth;
        private final int pageHeight;
        private final int width;
        private final int height;
        private final int columns;
        private final int rows;

        /** Lề trong của tem, điểm. */
        private final int padding;

        LabelSize(int pageWidth, int pageHeight, int width, int height, int columns, int rows, int padding) {
            this.pageWidth = pageWidth;
            this.pageHeight = pageHeight;
            this.width = width;
            this.height = height;
            this.columns = columns;
            this.rows = rows;
            this.padding = padding;
        }

        int perPage() {
            return columns * rows;
        }
    }

    /** Khoảng trắng bắt buộc quanh mã QR, tính bằng ô. */
    private static final int QUIET_ZONE = 4;

    private static final int TITLE_SIZE = 9;
    private static final int DETAIL_SIZE = 6;
    private static final int MAX_LINES_EACH = 4;

    private final PDDocument document;
    private final LabelSize size;
    private final PdfText text;

    private StockLabelPdfWriter(PDDocument document, LabelSize size) throws IOException {
        this.document = document;
        this.size = size;
        this.text = new PdfText(document);
    }

    static byte[] write(List<StockLabel> labels, LabelSize size, int copies) {
        try (PDDocument document = new PDDocument()) {
            new StockLabelPdfWriter(document, size).render(labels, copies);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void render(List<StockLabel> labels, int copies) throws IOException {
        int total = labels.size() * copies;
        ByteMatrix code = null;
        for (int first = 0; first < total; first += size.perPage()) {
            PDPage page = new PDPage(new PDRectangle(points(size.pageWidth), points(size.pageHeight)));
            document.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                for (int n = first; n < Math.min(total, first + size.perPage()); n++) {
                    StockLabel label = labels.get(n / copies);
                    if (code == null || n % copies == 0) {
                        code = encode(label.code().text());
                    }
                    int cell = n - first;
                    int left = points(cell % size.columns * size.width);
                    int top = points(size.pageHeight) - points(cell / size.columns * size.height);
                    label(stream, left, top, label, code);
                }
            }
        }
    }

    private void label(PDPageContentStream stream, int left, int top, StockLabel label, ByteMatrix code)
            throws IOException {
        int inner = points(size.height) - 2 * size.padding;
        int cells = code.getWidth() + 2 * QUIET_ZONE;
        int module = Math.max(1, inner / cells);
        qr(stream, left + size.padding, top - size.padding - (inner - module * cells) / 2, module, code);

        int textLeft = left + size.padding + module * cells;
        int textWidth = left + points(size.width) - size.padding - textLeft;
        int bottom = top - points(size.height) + size.padding;
        int y = write(stream, textLeft, textWidth, top - size.padding, bottom, label.title(), TITLE_SIZE);
        for (String detail : label.details()) {
            y = write(stream, textLeft, textWidth, y - 1, bottom, detail, DETAIL_SIZE);
        }
    }

    private static void qr(PDPageContentStream stream, int left, int top, int module, ByteMatrix code)
            throws IOException {
        for (int row = 0; row < code.getHeight(); row++) {
            int y = top - (QUIET_ZONE + row + 1) * module;
            int column = 0;
            while (column < code.getWidth()) {
                int end = column;
                while (end < code.getWidth() && code.get(end, row) == 1) {
                    end++;
                }
                if (end > column) {
                    stream.addRect(left + (QUIET_ZONE + column) * module, y, (end - column) * module, module);
                }
                column = end + 1;
            }
        }
        stream.fill();
    }

    /** Viết một đoạn, dừng khi hết chỗ; đoạn bị cắt kết thúc bằng dấu ba chấm. Trả về mép dưới của phần đã viết. */
    private int write(PDPageContentStream stream, int x, int width, int top, int bottom, String value, int fontSize)
            throws IOException {
        if (value.isBlank()) {
            return top;
        }
        int leading = fontSize + 2;
        int room = Math.min(MAX_LINES_EACH, (top - bottom) / leading);
        List<String> lines = text.wrap(value.strip(), fontSize, width);
        int y = top;
        for (int i = 0; i < Math.min(room, lines.size()); i++) {
            String line = lines.get(i);
            if (i == room - 1 && lines.size() > room) {
                while (line.length() > 1 && text.width(line + "…", fontSize) > width) {
                    line = line.substring(0, line.length() - 1);
                }
                line += "…";
            }
            y -= leading;
            text.draw(stream, x, y + 2, line, fontSize);
        }
        return y;
    }

    private static ByteMatrix encode(String content) {
        // Chỉ khai UTF-8 khi có chữ ngoài ASCII: có đầu đọc cũ trả thêm ký tự lạ khi mã QR khai bảng mã.
        boolean ascii = content.chars().allMatch(c -> c < 128);
        try {
            return Encoder.encode(
                            content,
                            ErrorCorrectionLevel.M,
                            ascii ? Map.of() : Map.of(EncodeHintType.CHARACTER_SET, "UTF-8"))
                    .getMatrix();
        } catch (WriterException e) {
            throw new IllegalStateException("Không tạo được mã QR", e);
        }
    }

    /** Milimét sang điểm (1/72 inch), làm tròn. */
    private static int points(int millimetres) {
        return (millimetres * 720 + 127) / 254;
    }
}
