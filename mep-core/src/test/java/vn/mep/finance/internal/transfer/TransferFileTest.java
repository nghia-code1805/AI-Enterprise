package vn.mep.finance.internal.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Year;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;

/** Chữ trong tệp chuyển tiền: chỉ ký tự ngân hàng nhận, số phiếu chi không bao giờ bị cắt. */
class TransferFileTest {

    @Test
    void textLosesDiacriticsAndUnsupportedCharacters() {
        assertThat(TransferFile.plain("CÔNG TY THÉP ĐÔNG Á")).isEqualTo("CONG TY THEP DONG A");
        assertThat(TransferFile.plain("Trả tiền sơn/dung môi & keo, đợt 1"))
                .isEqualTo("Tra tien son dung moi keo dot 1");
        assertThat(TransferFile.plain("a(b)_?;:.=-c")).isEqualTo("a(b)_?;:.=-c");
        assertThat(TransferFile.plain("=1+1")).as("không thành công thức").isEqualTo("1 1");
        assertThat(TransferFile.plain("-@")).isEmpty();
    }

    @Test
    void contentIsCutFromTheEnd() {
        assertThat(TransferFile.content("PC-2027-000003", "LCT-2027-000001", "Trả tiền thép tấm đợt 1", 200))
                .isEqualTo("PC-2027-000003 LCT-2027-000001 Tra tien thep tam dot 1");
        assertThat(TransferFile.content("PC-2027-000003", "LCT-2027-000001", "Trả tiền thép tấm đợt 1", 20))
                .isEqualTo("PC-2027-000003 LCT-2");
    }

    @Test
    void csvFollowsTheDeclaredColumns() {
        TransferFormat format = new TransferFormat(
                TransferFormat.FileFormat.CSV,
                List.of(
                        new TransferFormat.Column("Ma \"NH\", so", TransferField.BANK_CODE),
                        new TransferFormat.Column("TK", TransferField.ACCOUNT_NO),
                        new TransferFormat.Column("Tien", TransferField.AMOUNT),
                        new TransferFormat.Column("STT", TransferField.STT)),
                200,
                10,
                Map.of("Vietcombank", "VCB"));
        TransferFile file = new TransferFile(format, List.of(row("0071", "VIETCOMBANK", "18000000")));
        assertThat(new String(file.bytes(), StandardCharsets.UTF_8))
                .isEqualTo("\"Ma \"\"NH\"\", so\",TK,Tien,STT\r\nVCB,0071,18000000,1\r\n");
        assertThat(file.total()).isEqualByComparingTo("18000000");
    }

    @Test
    void theWorkbookCarriesNoTimeOfWritingSoItCanBeRebuiltByteForByte() throws IOException {
        TransferFile file = new TransferFile(TransferFormat.DEFAULT, List.of(row("0071", "VCB", "1")));
        assertThat(file.sha256())
                .hasSize(64)
                .isNotEqualTo(new TransferFile(TransferFormat.DEFAULT, List.of(row("0072", "VCB", "1"))).sha256());
        String thisYear = Integer.toString(Year.now(ZoneOffset.UTC).getValue());
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(file.bytes()))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                assertThat(entry.getTimeLocal().getYear()).as(entry.getName()).isEqualTo(2000);
                assertThat(new String(zip.readAllBytes(), StandardCharsets.UTF_8))
                        .as(entry.getName())
                        .doesNotContain(thisYear + "-");
            }
        }
        assertThat(row("0071", "VCB", "1").toString()).doesNotContain("0071");
    }

    private static TransferFile.Row row(String account, String bank, String amount) {
        return new TransferFile.Row(account, "CONG TY A", bank, new BigDecimal(amount), "PC-2027-000001");
    }
}
