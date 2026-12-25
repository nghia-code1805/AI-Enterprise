package vn.mep.inventory.internal.label;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;

/** Đọc mã QR trên bản in tem như một đầu đọc: dựng trang ở độ phân giải máy in tem (203 dpi) rồi đọc từng tem. */
final class QrReader {

    private static final int DPI = 203;

    private QrReader() {}

    /** Nội dung mọi mã QR trong tệp, theo thứ tự trang, hàng, cột; ô tem trống thì bỏ qua. */
    static List<String> read(byte[] pdf, int columns, int rows) throws IOException {
        List<String> codes = new ArrayList<>();
        try (PDDocument document = Loader.loadPDF(pdf)) {
            PDFRenderer renderer = new PDFRenderer(document);
            for (int page = 0; page < document.getNumberOfPages(); page++) {
                BufferedImage image = renderer.renderImageWithDPI(page, DPI);
                int width = image.getWidth() / columns;
                int height = image.getHeight() / rows;
                for (int row = 0; row < rows; row++) {
                    for (int column = 0; column < columns; column++) {
                        int[] pixels = image.getRGB(column * width, row * height, width, height, null, 0, width);
                        if (!blank(pixels)) {
                            codes.add(decode(pixels, width, height));
                        }
                    }
                }
            }
        }
        return codes;
    }

    private static boolean blank(int[] pixels) {
        for (int pixel : pixels) {
            if ((pixel & 0xFFFFFF) != 0xFFFFFF) {
                return false;
            }
        }
        return true;
    }

    private static String decode(int[] pixels, int width, int height) {
        try {
            return new QRCodeReader()
                    .decode(new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(width, height, pixels))))
                    .getText();
        } catch (ReaderException e) {
            throw new AssertionError("Tem không đọc lại được", e);
        }
    }
}
