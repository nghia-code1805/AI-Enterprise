package vn.mep.inventory.internal.label;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import vn.mep.inventory.internal.label.LabelCode.ItemLabel;
import vn.mep.inventory.internal.label.LabelCode.LocationLabel;
import vn.mep.inventory.internal.label.LabelCode.LotLabel;
import vn.mep.inventory.internal.label.StockLabelPdfWriter.LabelSize;

/** Tem in ra phải đọc lại được đúng nội dung (thiết kế GĐ 5 lát 5 mục 10). */
class StockLabelPdfWriterTest {

    @Test
    void everyLabelOnTheSheetReadsBackInOrder() throws IOException {
        List<StockLabel> labels = new ArrayList<>();
        List<String> expected = new ArrayList<>();
        for (int i = 1; i <= 13; i++) {
            LabelCode code = new LocationLabel("KHO1", "A-" + i);
            labels.add(new StockLabel(code, "A-" + i, List.of("Kho KHO1", "Ô thứ " + i)));
            expected.add("V|KHO1|A-" + i);
            expected.add("V|KHO1|A-" + i);
        }
        byte[] pdf = StockLabelPdfWriter.write(labels, LabelSize.A4_24, 2);

        assertThat(QrReader.read(pdf, 3, 8)).containsExactlyElementsOf(expected);
        try (PDDocument document = Loader.loadPDF(pdf)) {
            assertThat(document.getNumberOfPages()).isEqualTo(2);
            assertThat(new PDFTextStripper().getText(document)).contains("A-13", "Ô thứ 13");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"L-01", "Lô số 7|đợt 2", "LÔ-Ữ-ẵ/2027 | Hải Phòng"})
    void aLotNumberKeepsItsBarsAndVietnameseLetters(String lotNo) throws IOException {
        LabelCode code = new LotLabel("SUA-01", lotNo);
        byte[] pdf = StockLabelPdfWriter.write(
                List.of(new StockLabel(code, lotNo, List.of("HSD 15/03/2027", "SUA-01", "Sữa tươi tiệt trùng"))),
                LabelSize.ROLL_50X30,
                1);

        List<String> read = QrReader.read(pdf, 1, 1);
        assertThat(read).containsExactly("L|SUA-01|" + lotNo);
        assertThat(LabelCode.parse(read.get(0))).contains(code);
    }

    @Test
    void theLongestCodesStillFitTheSmallestLabel() throws IOException {
        LabelCode code = new LotLabel("M".repeat(50), "ữ".repeat(100));
        byte[] pdf = StockLabelPdfWriter.write(
                List.of(new StockLabel(
                        code, "ữ".repeat(100), List.of("HSD 15/03/2027", "M".repeat(50), "x".repeat(200)))),
                LabelSize.ROLL_50X30,
                1);

        assertThat(QrReader.read(pdf, 1, 1)).containsExactly(code.text());
    }

    @Test
    void onlyOurOwnShapeIsReadAsALabel() {
        assertThat(LabelCode.parse("I|VT-01")).contains(new ItemLabel("VT-01"));
        assertThat(LabelCode.parse("V|K1|A-01")).contains(new LocationLabel("K1", "A-01"));
        assertThat(LabelCode.parse("L|VT-01|a|b")).contains(new LotLabel("VT-01", "a|b"));
        assertThat(LabelCode.parse("L|VT-01")).isEmpty();
        assertThat(LabelCode.parse("X|1")).isEmpty();
        assertThat(LabelCode.parse("8934567890123")).isEmpty();
        assertThat(LabelCode.parse("I|")).isEmpty();
    }
}
