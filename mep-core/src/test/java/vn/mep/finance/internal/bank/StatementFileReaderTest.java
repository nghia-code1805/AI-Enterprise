package vn.mep.finance.internal.bank;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import vn.mep.finance.internal.bank.StatementFileReader.Balances;
import vn.mep.finance.internal.bank.StatementFileReader.Problem;
import vn.mep.finance.internal.bank.StatementFileReader.Result;
import vn.mep.platform.kernel.SheetReader;

/** Đọc tệp sao kê. Tệp mẫu và số đúng lấy từ {@code docs/phases/gd5/data} mục 7, tính tay. */
class StatementFileReaderTest {

    private static final StatementColumns SAMPLE = columns("Số dư", StatementColumns.ThousandsSeparator.COMMA);

    private static final StatementColumns SIGNED = new StatementColumns(
            "Ngày",
            List.of("Nội dung"),
            null,
            "Số dư",
            null,
            null,
            "Số tiền",
            StatementColumns.DateFormat.YMD_DASH,
            StatementColumns.ThousandsSeparator.DOT,
            StatementColumns.CsvDelimiter.SEMICOLON);

    private static StatementColumns columns(@Nullable String balance, StatementColumns.ThousandsSeparator thousands) {
        return new StatementColumns(
                "ngày  giao dịch",
                List.of("Diễn giải"),
                "SỐ THAM CHIẾU",
                balance,
                "Ghi nợ",
                "Ghi có",
                null,
                StatementColumns.DateFormat.DMY_SLASH,
                thousands,
                StatementColumns.CsvDelimiter.COMMA);
    }

    private static String sample() throws IOException {
        return Files.readString(Path.of("..", "docs", "phases", "gd5", "data", "sao-ke-mau.csv"));
    }

    private static Result csv(String text, StatementColumns columns) {
        return StatementFileReader.read(text.getBytes(StandardCharsets.UTF_8), SheetReader.Format.CSV, columns);
    }

    private static Balances balances(String opening, String closing) {
        return new Balances(new BigDecimal(opening), new BigDecimal(closing));
    }

    @Test
    void readsTheSampleFileToTheHandComputedTotals() throws IOException {
        Result result = csv(sample(), SAMPLE);

        assertThat(result.problems()).isEmpty();
        assertThat(result.transactions()).hasSize(8);
        assertThat(result.skippedRows()).isEqualTo(1);
        assertThat(result.total(BankDirection.IN)).isEqualByComparingTo("22015000");
        assertThat(result.total(BankDirection.OUT)).isEqualByComparingTo("156211000");
        assertThat(result.balances()).containsExactly(balances("500000000", "365804000"));
        assertThat(result.transactions().get(1).row()).isEqualTo(6);
        assertThat(result.transactions().get(1).line())
                .isEqualTo(new BankStatementImport.Line(
                        LocalDate.of(2027, 2, 2),
                        BankDirection.OUT,
                        new BigDecimal("55000000"),
                        "PC 2027 000001 TT TIEN HANG NCC1",
                        "FT002"));
    }

    @Test
    void aMissingTransactionBreaksTheRunningBalance() throws IOException {
        String text =
                sample().lines().filter(line -> !line.contains("FT003")).reduce("", (all, line) -> all + line + "\n");

        Result result = csv(text, SAMPLE);

        assertThat(result.balances()).isEmpty();
        assertThat(result.problems())
                .containsExactly(new Problem(7, "số dư không nối tiếp dòng 6; tệp có thể thiếu giao dịch ở giữa."));
    }

    @Test
    void newestFirstFilesAreAccepted() {
        Result result = csv(
                "Ngày;Số tiền;Số dư;Nội dung\n2027-02-03;-1.500.000;8.500.000;B\n2027-02-02;+2.000.000;10.000.000;A\n",
                SIGNED);

        assertThat(result.problems()).isEmpty();
        assertThat(result.balances()).containsExactly(balances("8000000", "8500000"));
        assertThat(result.transactions())
                .extracting(transaction -> transaction.line().direction())
                .containsExactly(BankDirection.OUT, BankDirection.IN);
    }

    @Test
    void twoTransactionsThatCancelOutFitBothOrders() {
        Result result = csv("Ngày;Số tiền;Số dư;Nội dung\n2027-02-02;-100;900;B\n2027-02-02;100;1.000;A\n", SIGNED);

        assertThat(result.problems()).isEmpty();
        assertThat(result.balances()).containsExactly(balances("1000", "1000"), balances("900", "900"));
    }

    @Test
    void everyProblemIsReportedAtOnceWithItsRow() {
        Result result = csv("""
                Ngày giao dịch,Số tham chiếu,Ghi nợ,Ghi có,Diễn giải
                01/02/2027,A1,"1,000","2,000",cả hai
                01/02/2027,A2,,,không có số
                01/02/2027,A3,"1,000.50",,số lẻ
                31/02/2027,A4,"1,000",,ngày sai
                2027-02-01,A5,"1,000",,dạng ngày khác
                01/02/2027,A6,"1.000,00",,dấu hàng nghìn khác
                01/02/2027,A7,"1,000.00",,đúng
                01/02/2027,A7,"2,000",,trùng tham chiếu
                """, columns(null, StatementColumns.ThousandsSeparator.COMMA));

        assertThat(result.problems()).extracting(Problem::row).containsExactly(2, 3, 4, 5, 6, 7, 9);
        assertThat(result.transactions()).hasSize(2);
        assertThat(result.transactions().get(0).line().amount()).isEqualTo(new BigDecimal("1000"));
    }

    @Test
    void aTransactionBelowARowWithoutADateIsNeverDroppedSilently() {
        Result result = csv("""
                Ngày giao dịch,Số tham chiếu,Ghi nợ,Ghi có,Diễn giải
                ,,,,Số dư đầu kỳ
                01/02/2027,A1,"1,000",,một
                ,,,,Trang 1/2
                02/02/2027,A2,"1,000",,hai
                """, columns(null, StatementColumns.ThousandsSeparator.COMMA));

        assertThat(result.problems()).hasSize(1);
        assertThat(result.problems().get(0).row()).isEqualTo(5);
        assertThat(result.problems().get(0).message()).contains("sau dòng 4 không có ngày");
    }

    @Test
    void aFileWithoutTheDeclaredHeadersNamesThem() {
        Result result = csv("a,b\n1,2\n", SAMPLE);

        assertThat(result.transactions()).isEmpty();
        assertThat(result.problems()).hasSize(1);
        assertThat(result.problems().get(0).row()).isZero();
        assertThat(result.problems().get(0).message()).contains("ngày  giao dịch", "Số dư");
    }

    @Test
    void excelDatesAndNumbersAreReadFromTypedCells() throws IOException {
        byte[] body = workbook(sheet -> {
            sheet.value(0, 0, "NGÂN HÀNG");
            for (String[] cell : new String[][] {
                {"0", "Ngày\ngiao dịch"}, {"1", "Số tham chiếu"}, {"2", "Ghi nợ"}, {"3", "Ghi có"}, {"4", "Diễn giải"}
            }) {
                sheet.value(2, Integer.parseInt(cell[0]), cell[1]);
            }
            sheet.value(3, 0, LocalDateTime.of(2027, 2, 1, 23, 30));
            sheet.style(3, 0).format("dd/MM/yyyy HH:mm").set();
            sheet.value(3, 1, "FT1");
            sheet.value(3, 3, 22_000_000);
            sheet.value(3, 4, "thu");
            sheet.value(4, 0, "02/02/2027 08:00:00");
            sheet.value(4, 2, "1.500.000");
            sheet.value(4, 4, "chi");
        });

        Result result = StatementFileReader.read(
                body, SheetReader.Format.XLSX, columns(null, StatementColumns.ThousandsSeparator.DOT));

        assertThat(result.problems()).isEmpty();
        assertThat(result.transactions())
                .extracting(transaction -> transaction.line().txDate())
                .containsExactly(LocalDate.of(2027, 2, 1), LocalDate.of(2027, 2, 2));
        assertThat(result.transactions())
                .extracting(transaction -> transaction.line().amount())
                .containsExactly(new BigDecimal("22000000"), new BigDecimal("1500000"));
        assertThat(result.transactions().get(1).line().bankRef()).isNull();
    }

    private static byte[] workbook(java.util.function.Consumer<Worksheet> fill) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Workbook workbook = new Workbook(out, "test", "1.0")) {
            fill.accept(workbook.newWorksheet("Sao kê"));
        }
        return out.toByteArray();
    }
}
