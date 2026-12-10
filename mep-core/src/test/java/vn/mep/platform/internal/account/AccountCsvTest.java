package vn.mep.platform.internal.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;

/** Đọc thân CSV nhập yêu cầu tài khoản (ADR 0024): tiêu đề, ô có dấu nháy, xuống dòng, BOM, UTF-8, trần số dòng. */
class AccountCsvTest {

    private static List<AccountCsv.Row> parse(String text) {
        return AccountCsv.parse(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void readsRowsWithLineNumbersAndSkipsBlankLinesAndBom() {
        List<AccountCsv.Row> rows = parse(
                "\uFEFFusername,email,display_name\r\nhoa.nguyen,hoa@x.vn,Nguyễn Thị Hoa\r\n\r\nminh,minh@x.vn,Lê Minh");

        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).line()).isEqualTo(2);
        assertThat(rows.get(0).cells()).containsExactly("hoa.nguyen", "hoa@x.vn", "Nguyễn Thị Hoa");
        assertThat(rows.get(1).line()).isEqualTo(4);
    }

    @Test
    void quotedCellsMayHoldCommasQuotesAndNewlines() {
        List<AccountCsv.Row> rows = parse(
                "username,email,display_name\nhoa,hoa@x.vn,\"Nguyễn, \"\"Hoa\"\"\nPhòng KT\"\nminh,m@x.vn,Minh\n");

        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).cells().get(2)).isEqualTo("Nguyễn, \"Hoa\"\nPhòng KT");
        assertThat(rows.get(1).line()).as("dòng đếm cả xuống dòng trong ô").isEqualTo(4);
    }

    @Test
    void headerIsRequiredAndCaseInsensitive() {
        assertThat(parse(" Username , EMAIL ,Display_Name\na,a@x.vn,A")).hasSize(1);

        assertThatThrownBy(() -> parse("")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> parse("hoa,hoa@x.vn,Hoa\nminh,m@x.vn,Minh"))
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(CommonErrorCode.VALIDATION));
        assertThatThrownBy(() -> parse("email,username,display_name\n")).isInstanceOf(BusinessException.class);
    }

    @Test
    void rejectsUnclosedQuoteAndInvalidUtf8AndTooManyRows() {
        assertThatThrownBy(() -> parse("username,email,display_name\na,a@x.vn,\"Hoa"))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> AccountCsv.parse(new byte[] {'u', (byte) 0xC3, 0x28}))
                .isInstanceOf(BusinessException.class);

        StringBuilder many = new StringBuilder("username,email,display_name\n");
        for (int i = 0; i <= AccountCsv.MAX_ROWS; i++) {
            many.append("u").append(i).append(",u").append(i).append("@x.vn,U\n");
        }
        assertThatThrownBy(() -> parse(many.toString())).isInstanceOf(BusinessException.class);
    }
}
