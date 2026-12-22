package vn.mep.accounting.internal.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.dhatim.fastexcel.reader.ReadableWorkbook;
import org.dhatim.fastexcel.reader.Row;
import org.dhatim.fastexcel.reader.Sheet;
import org.junit.jupiter.api.Test;

/** Bản PDF và Excel của báo cáo tài chính (ADR 0043, mục 9): đủ dấu tiếng Việt, số đúng chỗ. */
class StatementFilesTest {

    @Test
    void amountsUseVietnameseGroupingAndParenthesesForNegatives() {
        assertThat(StatementFiles.amount(new BigDecimal("1418500000"))).isEqualTo("1.418.500.000");
        assertThat(StatementFiles.amount(new BigDecimal("-4000000"))).isEqualTo("(4.000.000)");
        assertThat(StatementFiles.amount(new BigDecimal("999"))).isEqualTo("999");
        assertThat(StatementFiles.amount(BigDecimal.ZERO)).isEmpty();
        assertThat(StatementFiles.amount(null)).isEmpty();
    }

    @Test
    void pdfRendersEveryLineOfEveryFormWithVietnameseText() throws IOException {
        for (FinancialStatementForm form : FinancialStatementForm.values()) {
            byte[] pdf = StatementPdfWriter.write(statement(form));
            assertThat(new String(pdf, 0, 5, java.nio.charset.StandardCharsets.US_ASCII))
                    .isEqualTo("%PDF-");
            try (PDDocument document = Loader.loadPDF(pdf)) {
                String text = new PDFTextStripper().getText(document);
                assertThat(text)
                        .contains(form.title(), "Công ty Cổ phần Ghế Việt", "Kế toán trưởng", "Đơn vị tính: VND");
                for (StatementLine line : StatementTemplates.of(form)) {
                    // Tên dài bị xuống dòng: kiểm từ đầu tiên của tên.
                    assertThat(text)
                            .as(form + " " + line.code())
                            .contains(line.name().split(" ")[0]);
                }
                assertThat(text).contains("1.234.567").contains("(89.000)");
            }
        }
    }

    @Test
    void xlsxKeepsAmountsAsNumbers() throws IOException {
        byte[] xlsx = StatementXlsxWriter.write(statement(FinancialStatementForm.B01));
        try (ReadableWorkbook workbook = new ReadableWorkbook(new ByteArrayInputStream(xlsx))) {
            Sheet sheet = workbook.getFirstSheet();
            assertThat(sheet.getName()).isEqualTo("B01-DN");
            List<Row> rows = sheet.read();
            Row first = rows.stream()
                    .filter(r -> r.getCellText(1).equals("100"))
                    .findFirst()
                    .orElseThrow();
            assertThat(first.getCellAsNumber(2).orElseThrow()).isEqualByComparingTo("1234567");
            assertThat(first.getCellAsNumber(3).orElseThrow()).isEqualByComparingTo("-89000");
            assertThat(rows.get(1).getCellText(0)).isEqualTo("BÁO CÁO TÌNH HÌNH TÀI CHÍNH");
        }
    }

    private static FinancialStatement statement(FinancialStatementForm form) {
        List<FinancialStatement.FinancialStatementLine> lines = new ArrayList<>();
        for (StatementLine line : StatementTemplates.of(form)) {
            boolean heading = line.isHeading();
            lines.add(new FinancialStatement.FinancialStatementLine(
                    line.code(),
                    line.name(),
                    line.level(),
                    heading ? null : new BigDecimal("1234567"),
                    heading ? null : new BigDecimal("-89000")));
        }
        return new FinancialStatement(
                form,
                form.formCode(),
                form.title(),
                "Công ty Cổ phần Ghế Việt",
                LocalDate.of(2027, 1, 1),
                LocalDate.of(2027, 3, 31),
                form.currentLabel() + " (31/03/2027)",
                form.previousLabel(),
                false,
                lines,
                List.of(new FinancialStatement.FinancialStatementWarning(
                        "UNCLASSIFIED_CASH_FLOW",
                        "Một bút toán có dòng tiền chưa phân loại được",
                        List.of(UUID.randomUUID()))));
    }
}
