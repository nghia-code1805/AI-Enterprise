package vn.mep.platform.kernel;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType0Font;

/**
 * Phông và phép đo chữ của một tài liệu PDF. Dùng Liberation Sans đi kèm PDFBox (SIL OFL, đủ dấu tiếng Việt, chỉ có kiểu thường). Tọa độ và
 * cỡ chữ là điểm nguyên (1/72 inch): đủ chính xác cho bố cục, và quy tắc kiến trúc cấm số thực ở field và chữ ký.
 */
public final class PdfText {

    /** Phông TrueType nằm trong JAR của PDFBox (PDFBox dùng nó làm phông dự phòng). */
    private static final String FONT = "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf";

    private static final int UNPRINTABLE = -1;

    private final PDType0Font font;

    /** Bề rộng từng ký tự, phần nghìn của cỡ chữ; {@link #UNPRINTABLE} khi phông không có ký tự đó. */
    private final Map<Integer, Integer> advances = new HashMap<>();

    public PdfText(PDDocument document) throws IOException {
        try (InputStream data =
                Objects.requireNonNull(PdfText.class.getResourceAsStream(FONT), "Thiếu phông " + FONT)) {
            this.font = PDType0Font.load(document, data);
        }
    }

    /** Bề rộng của chuỗi, làm tròn lên điểm nguyên. */
    public int width(String text, int size) {
        int total = printable(text).codePoints().map(this::advance).sum();
        return Math.ceilDiv(total * size, 1000);
    }

    /** Ngắt dòng ở khoảng trắng; từ dài hơn cả dòng thì cắt giữa từ. Luôn có ít nhất một dòng. */
    public List<String> wrap(String text, int size, int maxWidth) {
        List<String> lines = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String word : text.split("\\s+")) {
            String candidate = current.isEmpty() ? word : current + " " + word;
            if (width(candidate, size) <= maxWidth) {
                current = new StringBuilder(candidate);
                continue;
            }
            if (!current.isEmpty()) {
                lines.add(current.toString());
            }
            String rest = word;
            while (width(rest, size) > maxWidth && rest.length() > 1) {
                int end = 1;
                while (end < rest.length() && width(rest.substring(0, end + 1), size) <= maxWidth) {
                    end++;
                }
                lines.add(rest.substring(0, end));
                rest = rest.substring(end);
            }
            current = new StringBuilder(rest);
        }
        lines.add(current.toString());
        return lines;
    }

    public void draw(PDPageContentStream stream, int x, int y, String text, int size) throws IOException {
        if (text.isEmpty()) {
            return;
        }
        stream.beginText();
        stream.setFont(font, size);
        stream.newLineAtOffset(x, y);
        stream.showText(printable(text));
        stream.endText();
    }

    /** Diễn giải do người dùng nhập có thể chứa ký tự phông không có: thay bằng dấu hỏi thay vì làm hỏng cả tệp. */
    private String printable(String text) {
        if (text.codePoints().allMatch(c -> advance(c) != UNPRINTABLE)) {
            return text;
        }
        StringBuilder clean = new StringBuilder();
        text.codePoints().forEach(c -> clean.appendCodePoint(advance(c) == UNPRINTABLE ? '?' : c));
        return clean.toString();
    }

    private int advance(int codePoint) {
        return advances.computeIfAbsent(codePoint, c -> {
            try {
                return (int) Math.ceil(font.getStringWidth(Character.toString(c)));
            } catch (IllegalArgumentException e) {
                return UNPRINTABLE;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }
}
