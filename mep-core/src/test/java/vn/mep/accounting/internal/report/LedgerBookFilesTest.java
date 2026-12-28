package vn.mep.accounting.internal.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import vn.mep.accounting.internal.report.LedgerBook.LedgerBookAccount;
import vn.mep.accounting.internal.report.LedgerBook.LedgerBookAmounts;
import vn.mep.accounting.internal.report.LedgerBook.LedgerBookLine;
import vn.mep.platform.kernel.CursorPage;

/** Quy tắc tài khoản đối ứng và bản PDF nhiều trang của sổ kế toán (thiết kế GĐ 5 mục 10.2). */
class LedgerBookFilesTest {

    @Test
    void lineAloneOnItsSideIsSplitByCounterAccount() {
        List<LedgerBookLine> lines = LedgerBookService.split(
                LedgerBookForm.S38, line(1, "111", 0, 110, 1, List.of("6421", "1331"), 100, 10), amount(500));

        assertThat(lines).extracting(LedgerBookLine::counterAccounts).containsExactly(List.of("6421"), List.of("1331"));
        assertThat(lines).extracting(LedgerBookLine::credit).containsExactly(amount(100), amount(10));
        assertThat(lines).extracting(l -> l.balance().net()).containsExactly(amount(400), amount(390));
        assertThat(lines).allMatch(l -> l.journalNo() == null && l.journalPage() == null);
    }

    @Test
    void severalLinesOnBothSidesKeepTheAmountWhole() {
        List<LedgerBookLine> lines = LedgerBookService.split(
                LedgerBookForm.S03B, line(31, "111", 0, 60, 2, List.of("6421", "1331"), 100, 10), BigDecimal.ZERO);

        assertThat(lines).singleElement().satisfies(only -> {
            assertThat(only.counterAccounts()).containsExactly("6421", "1331");
            assertThat(only.credit()).isEqualByComparingTo("60");
            assertThat(only.journalPage()).isEqualTo(2);
            assertThat(only.balance()).isNull();
        });
    }

    @Test
    void journalPdfBreaksEveryThirtyLinesAndCarriesTheTotalForward() throws IOException {
        List<String> pages = pages(journal(65, 1));

        assertThat(pages).hasSize(3);
        assertThat(pages.get(0)).contains("Trang 1", "Cộng chuyển sang trang sau", "30.000");
        assertThat(pages.get(1)).contains("Trang 2", "Số trang trước chuyển sang", "60.000");
        assertThat(pages.get(2))
                .contains(
                        "Trang 3",
                        "Cộng lũy kế từ đầu năm",
                        "65.000",
                        "Sổ này có 3 trang, đánh số từ trang 01 đến trang 03");
    }

    @Test
    void theAddressWrapsBesideTheLegalBasisAndIsLeftBlankWhenUnknown() throws IOException {
        LedgerBook book = journal(1, 1);
        assertThat(pages(book).getFirst()).contains("Địa chỉ: Số 1 đường Sản Xuất, Hà Nội");
        assertThat(pages(withAddress(book, null)).getFirst()).contains("Địa chỉ: ....");

        String longAddress = "Lô A2, Khu công nghiệp Bắc Thăng Long, xã Kim Chung, ".repeat(9) + "Hà Nội";
        String page = String.join("", pages(withAddress(book, longAddress))).replaceAll("\\s", "");
        assertThat(page).contains("99/2025/TT-BTC", "HàNội");
    }

    private static LedgerBook withAddress(LedgerBook b, @Nullable String address) {
        return new LedgerBook(
                b.form(),
                b.formCode(),
                b.title(),
                b.companyName(),
                address,
                b.from(),
                b.to(),
                b.official(),
                b.account(),
                b.partner(),
                b.opening(),
                b.turnover(),
                b.closing(),
                b.carriedForward(),
                b.quarterToDate(),
                b.lines(),
                b.accounts());
    }

    @Test
    void journalStartingInsideAPageKeepsTheYearPageNumber() throws IOException {
        List<String> pages = pages(journal(2, 41));

        assertThat(pages).hasSize(1);
        assertThat(pages.getFirst())
                .contains("Trang 2", "Cộng từ đầu năm", "Sổ này có 1 trang, đánh số từ trang 02 đến trang 02");
    }

    @Test
    void longDescriptionWrapsAndUnknownCharactersDoNotBreakTheFile() throws IOException {
        String description = "Thu tiền 😀 bán hàng " + "x".repeat(300);
        LedgerBook book = book(
                LedgerBookForm.S38,
                LedgerBookService.split(
                        LedgerBookForm.S38,
                        new LedgerBookReader.Line(
                                UUID.randomUUID(),
                                UUID.randomUUID(),
                                LocalDate.parse("2027-01-05"),
                                "TEST",
                                UUID.randomUUID(),
                                "PT-2027-000001",
                                description,
                                "112",
                                amount(1000),
                                BigDecimal.ZERO,
                                1,
                                BigDecimal.ZERO,
                                List.of("511"),
                                List.of(amount(1000)),
                                1),
                        BigDecimal.ZERO),
                LedgerBookAmounts.ZERO);

        assertThat(String.join("", pages(book)).replaceAll("\\s", "")).contains("Thutiền?bánhàng");
    }

    private static List<String> pages(LedgerBook book) throws IOException {
        List<String> pages = new ArrayList<>();
        try (PDDocument document = Loader.loadPDF(LedgerBookPdfWriter.write(LedgerBookLayout.of(book)))) {
            PDFTextStripper stripper = new PDFTextStripper();
            for (int page = 1; page <= document.getNumberOfPages(); page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                pages.add(stripper.getText(document));
            }
        }
        return pages;
    }

    private static LedgerBook journal(int count, int firstNo) {
        List<LedgerBookLine> lines = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            lines.addAll(LedgerBookService.split(
                    LedgerBookForm.S03A, line(firstNo + i, "112", 1000, 0, 0, List.of()), BigDecimal.ZERO));
        }
        return book(LedgerBookForm.S03A, lines, new LedgerBookAmounts(amount((firstNo - 1) * 1000L), BigDecimal.ZERO));
    }

    private static LedgerBook book(LedgerBookForm form, List<LedgerBookLine> lines, LedgerBookAmounts carriedForward) {
        LedgerBookAmounts turnover = lines.stream()
                .map(l -> new LedgerBookAmounts(l.debit(), l.credit()))
                .reduce(LedgerBookAmounts.ZERO, LedgerBookAmounts::plus);
        return new LedgerBook(
                form,
                form.formCode(),
                form.title(),
                "Công ty Cổ phần Ghế Việt",
                "Số 1 đường Sản Xuất, Hà Nội",
                LocalDate.parse("2027-01-01"),
                LocalDate.parse("2027-03-31"),
                true,
                new LedgerBookAccount("112", "Tiền gửi không kỳ hạn"),
                null,
                LedgerBookAmounts.ZERO,
                turnover,
                LedgerBookAmounts.ofNet(turnover.net()),
                carriedForward,
                turnover,
                new CursorPage<>(lines, null),
                List.of());
    }

    private static LedgerBookReader.Line line(
            long no, String account, long debit, long credit, long sameSide, List<String> counters, long... amounts) {
        List<BigDecimal> counterAmounts = new ArrayList<>();
        for (long value : amounts) {
            counterAmounts.add(amount(value));
        }
        return new LedgerBookReader.Line(
                UUID.randomUUID(),
                UUID.randomUUID(),
                LocalDate.parse("2027-01-05"),
                "TEST",
                UUID.randomUUID(),
                "PKT-2027-000123",
                "Diễn giải của bút toán số " + no,
                account,
                amount(debit),
                amount(credit),
                no,
                BigDecimal.ZERO,
                counters,
                counterAmounts,
                sameSide);
    }

    private static BigDecimal amount(long value) {
        return BigDecimal.valueOf(value);
    }
}
