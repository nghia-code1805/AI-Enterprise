package vn.mep.finance.internal.bank;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Tìm số phiếu trong nội dung giao dịch: nhận các cách viết ngân hàng hay đổi, không nhận mã trông giống. */
class DocumentNumbersTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "PC-2027-000001",
                "tt tien hang pc-2027-000001",
                "PC2027000001 TT",
                "MBVCB.123.PC 2027 000001.CT tu 001",
                "PC.2027.000001-TRA TIEN"
            })
    void recognizesTheNumberHoweverTheBankWritesIt(String text) {
        assertThat(DocumentNumbers.in(text)).containsExactly("PC-2027-000001");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "PC-2027-0000012",
                "XPC-2027-000001",
                "PC-2027-00001",
                "XLCT-2027-000001",
                "2027000001",
                "ĐPC2027000001"
            })
    void ignoresCodesThatOnlyLookSimilar(String text) {
        assertThat(DocumentNumbers.in(text)).isEmpty();
    }

    @Test
    void listsEachDifferentNumberOnce() {
        assertThat(DocumentNumbers.in("PC-2027-000001 PC2027000001 LCT 2027 000009"))
                .containsExactly("PC-2027-000001", "LCT-2027-000009");
    }
}
