package vn.mep.platform.internal.print;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import vn.mep.platform.kernel.PrintedDocument;
import vn.mep.platform.kernel.PrintedDocument.Column;
import vn.mep.platform.kernel.PrintedDocument.Field;
import vn.mep.platform.kernel.PrintedDocument.Issuer;
import vn.mep.platform.kernel.PrintedDocument.Signature;
import vn.mep.platform.kernel.PrintedDocument.Table;

class PrintedDocumentPdfTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 30);
    private static final String BANNER = "BẢN NHÁP, CHƯA CÓ HIỆU LỰC";

    @Test
    void printsEveryPartWithVietnameseMarks() throws IOException {
        byte[] pdf = PrintedDocumentPdf.write(
                voucher(3), "PNK-2026-000012", DAY, null, List.of("Lập trên hệ thống: Trần Thị Mua, 08:15"));
        keep("phieu-nhap.pdf", pdf);

        String text = text(pdf, 1);
        assertThat(text)
                .contains(
                        "Công ty Cổ phần Nội thất Phương Đông",
                        "Mẫu số: 01 - VT",
                        "PHIẾU NHẬP KHO",
                        "Ngày 30 tháng 12 năm 2026",
                        "Số: PNK-2026-000012",
                        "Nợ: ........",
                        "Họ và tên người giao: ........",
                        "Thực nhập",
                        "Gỗ sồi xẻ sấy; lô GS-01",
                        "Một trăm hai mươi nghìn đồng",
                        "Người giao hàng",
                        "Lập trên hệ thống: Trần Thị Mua, 08:15",
                        "Trang 1/1")
                .doesNotContain("BẢN NHÁP");
        assertThat(text.split("Số lượng", -1)).as("tên chung chỉ in một lần").hasSize(2);
    }

    @Test
    void longTablesRepeatTheHeaderAndTheBannerOnEveryPage() throws IOException {
        byte[] pdf = PrintedDocumentPdf.write(voucher(200), null, DAY, BANNER, List.of());
        keep("phieu-nhap-dai.pdf", pdf);

        int pages = pages(pdf);
        assertThat(pages).isGreaterThan(4);
        for (int page = 1; page <= pages; page++) {
            assertThat(text(pdf, page)).as("trang " + page).contains(BANNER, "Trang " + page + "/" + pages);
        }
        assertThat(text(pdf, 1)).contains("Số: (cấp khi duyệt)");
        assertThat(text(pdf, 2)).contains("Thực nhập", "Thành tiền");
        String last = text(pdf, pages);
        assertThat(last).contains("Người lập phiếu", "Thủ kho", "Kế toán trưởng");
    }

    @Test
    void signaturesStayTogetherWhateverTheLengthOfTheTable() throws IOException {
        for (int lines = 14; lines < 34; lines++) {
            byte[] pdf = PrintedDocumentPdf.write(voucher(lines), "PNK-2026-000001", DAY, null, List.of());
            String last = text(pdf, pages(pdf));
            assertThat(last)
                    .as(lines + " dòng")
                    .contains("Ngày ...... tháng ......", "Người lập phiếu", "(Ký, họ tên)");
        }
    }

    @Test
    void charactersTheFontLacksDoNotBreakTheFile() throws IOException {
        PrintedDocument content = new PrintedDocument(
                new Issuer("Cửa hàng 你好", null, null, null, null),
                List.of(),
                "BÁO GIÁ",
                List.of(),
                List.of(),
                List.of(),
                new Table(List.of(Column.text("Tên", 0)), List.of(List.of("Ghế 😀")), null),
                List.of(),
                List.of(),
                List.of());
        assertThat(text(PrintedDocumentPdf.write(content, null, DAY, null, List.of()), 1))
                .contains("Cửa hàng ??", "Ghế ?");
    }

    @Test
    void tableMustHaveOneFlexibleColumnAndFullRows() {
        assertThatThrownBy(() -> new Table(List.of(Column.text("A", 10)), List.of(), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Table(List.of(Column.text("A", 0)), List.of(List.of("1", "2")), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static PrintedDocument voucher(int lines) {
        List<List<String>> rows = new ArrayList<>();
        for (int i = 1; i <= lines; i++) {
            rows.add(List.of(
                    String.valueOf(i),
                    "Gỗ sồi xẻ sấy; lô GS-01",
                    "GO-SOI-" + i,
                    "Mét khối",
                    "12,5",
                    "12",
                    "10.000",
                    "120.000"));
        }
        return new PrintedDocument(
                new Issuer(
                        "Công ty Cổ phần Nội thất Phương Đông",
                        "0101234567",
                        "Số 12 đường Lê Lợi, phường Bến Nghé, Thành phố Hồ Chí Minh",
                        "028 3822 1234",
                        "Chi nhánh Bình Dương"),
                List.of(
                        "Mẫu số: 01 - VT",
                        "(Kèm theo Thông tư số 99/2025/TT-BTC ngày 27 tháng 10 năm 2025 của Bộ trưởng Bộ Tài chính)"),
                "PHIẾU NHẬP KHO",
                List.of(),
                List.of("Nợ: ........................", "Có: ........................"),
                List.of(
                        field("Họ và tên người giao", null),
                        field("Theo", "đơn mua số DMH-2026-000012, của Công ty Gỗ Hòa Phát"),
                        field("Nhập tại kho", "Kho nguyên liệu. Địa điểm: Khu công nghiệp Sóng Thần, Bình Dương")),
                new Table(
                        List.of(
                                Column.number("STT", 26).marked("A"),
                                Column.text(
                                                "Tên, nhãn hiệu, quy cách, phẩm chất vật tư, dụng cụ, sản phẩm, hàng hóa",
                                                0)
                                        .marked("B"),
                                Column.text("Mã số", 72).marked("C"),
                                Column.text("Đơn vị tính", 42).marked("D"),
                                Column.number("Theo chứng từ", 52)
                                        .under("Số lượng")
                                        .marked("1"),
                                Column.number("Thực nhập", 52).under("Số lượng").marked("2"),
                                Column.number("Đơn giá", 62).marked("3"),
                                Column.number("Thành tiền", 72).marked("4")),
                        rows,
                        List.of("", "Cộng", "x", "x", "x", "x", "x", "120.000")),
                List.of(),
                List.of(
                        field("Tổng số tiền (viết bằng chữ)", "Một trăm hai mươi nghìn đồng"),
                        field("Số chứng từ gốc kèm theo", null)),
                List.of(
                        Signature.of("Người lập phiếu"),
                        Signature.of("Người giao hàng"),
                        Signature.of("Thủ kho"),
                        new Signature("Kế toán trưởng", List.of("(Hoặc bộ phận có", "nhu cầu nhập)", "(Ký, họ tên)"))));
    }

    private static Field field(String label, @Nullable String value) {
        return new Field(label, value);
    }

    /** Để người sửa bố cục mở ra xem. */
    private static void keep(String name, byte[] pdf) throws IOException {
        Path folder = Files.createDirectories(Path.of("target", "printed"));
        Files.write(folder.resolve(name), pdf);
    }

    private static int pages(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return document.getNumberOfPages();
        }
    }

    private static String text(byte[] pdf, int page) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            stripper.setStartPage(page);
            stripper.setEndPage(page);
            return stripper.getText(document);
        }
    }
}
