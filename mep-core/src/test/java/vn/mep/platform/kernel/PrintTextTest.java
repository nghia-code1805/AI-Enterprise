package vn.mep.platform.kernel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PrintTextTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            0 | Không đồng
            5 | Năm đồng
            10 | Mười đồng
            15 | Mười lăm đồng
            21 | Hai mươi mốt đồng
            55 | Năm mươi lăm đồng
            101 | Một trăm lẻ một đồng
            110 | Một trăm mười đồng
            1000 | Một nghìn đồng
            1005 | Một nghìn không trăm lẻ năm đồng
            396000 | Ba trăm chín mươi sáu nghìn đồng
            1050000 | Một triệu không trăm năm mươi nghìn đồng
            12345678 | Mười hai triệu ba trăm bốn mươi lăm nghìn sáu trăm bảy mươi tám đồng
            1000000000 | Một tỷ đồng
            1000005000 | Một tỷ không trăm lẻ năm nghìn đồng
            25300000001 | Hai mươi lăm tỷ ba trăm triệu không trăm lẻ một đồng
            1000000000000 | Một nghìn tỷ đồng
            2000000000000000 | Hai triệu tỷ đồng
            """)
    void readsAmountsInWords(BigDecimal amount, String words) {
        assertThat(PrintText.dong(amount)).isEqualTo(words);
    }

    @Test
    void amountInWordsNeedsAWholeNonNegativeNumber() {
        assertThatThrownBy(() -> PrintText.dong(new BigDecimal("-1"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PrintText.dong(new BigDecimal("1.5"))).isInstanceOf(ArithmeticException.class);
        assertThat(PrintText.dong(new BigDecimal("7.0000"))).isEqualTo("Bảy đồng");
    }

    @Test
    void numbersAndDatesFollowVietnameseStyle() {
        assertThat(PrintText.number(new BigDecimal("1234567.5000"))).isEqualTo("1.234.567,5");
        assertThat(PrintText.number(new BigDecimal("0.0001"))).isEqualTo("0,0001");
        assertThat(PrintText.number(new BigDecimal("1000.0000"))).isEqualTo("1.000");
        assertThat(PrintText.day(LocalDate.of(2027, 1, 5))).isEqualTo("05/01/2027");
    }
}
