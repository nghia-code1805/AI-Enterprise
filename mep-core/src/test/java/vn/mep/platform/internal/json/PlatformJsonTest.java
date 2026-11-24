package vn.mep.platform.internal.json;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * {@link PlatformJson}: mapper JSON của payload sự kiện (ADR 0017). Cùng quy ước số và ngày với JSON của API, nhưng ghi
 * ổn định (khóa sắp theo chữ cái, không thụt dòng) và đọc khoan dung (field lạ bị bỏ qua) để sự kiện cũ nằm trong hàng đợi
 * vẫn đọc được sau khi lớp payload thêm field. Unit test thuần, không Spring.
 */
class PlatformJsonTest {

    private final PlatformJson json = new PlatformJson();

    record Money(BigDecimal amount) {}

    record Dated(Instant at, LocalDate on) {}

    /** Khai báo field không theo chữ cái để thấy thứ tự ghi là do mapper sắp xếp, không phải thứ tự khai báo. */
    record Unsorted(String zeta, String alpha, String mid) {}

    record Voucher(UUID id, BigDecimal amount, List<Line> lines) {}

    record Line(String sku, BigDecimal quantity) {}

    /** Bản cũ của lớp payload: chưa có field {@code note} mà sự kiện ghi sau này mang theo. */
    record VoucherV1(UUID id, BigDecimal amount) {}

    @Test
    void mapKeysAreWrittenInSortedOrder() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("b", 1);
        map.put("a", "x");

        assertThat(json.write(map)).isEqualTo("{\"a\":\"x\",\"b\":1}");
    }

    @Test
    void recordPropertiesAreWrittenInAlphabeticalOrder() {
        assertThat(json.write(new Unsorted("z", "a", "m"))).isEqualTo("{\"alpha\":\"a\",\"mid\":\"m\",\"zeta\":\"z\"}");
    }

    @Test
    void outputIsCompact() {
        String written = json.write(new Voucher(
                UUID.fromString("0193a000-0000-7000-8000-000000000001"),
                new BigDecimal("10"),
                List.of(new Line("G01", new BigDecimal("2.5000")))));

        assertThat(written).doesNotContain("\n").doesNotContain(" ");
        assertThat(written)
                .isEqualTo("{\"amount\":\"10\",\"id\":\"0193a000-0000-7000-8000-000000000001\","
                        + "\"lines\":[{\"quantity\":\"2.5000\",\"sku\":\"G01\"}]}");
    }

    @Test
    void bigDecimalIsWrittenAsPlainString() {
        assertThat(json.write(new Money(new BigDecimal("1500000.00")))).isEqualTo("{\"amount\":\"1500000.00\"}");
        assertThat(json.write(new Money(new BigDecimal("1E+3")))).isEqualTo("{\"amount\":\"1000\"}");
        assertThat(json.write(new Money(new BigDecimal("12345678901234567890.1234"))))
                .isEqualTo("{\"amount\":\"12345678901234567890.1234\"}");
    }

    @Test
    void instantsAndDatesAreIso8601() {
        Dated dated = new Dated(Instant.parse("2026-11-24T03:04:05Z"), LocalDate.of(2026, 11, 24));

        String written = json.write(dated);

        assertThat(written).isEqualTo("{\"at\":\"2026-11-24T03:04:05Z\",\"on\":\"2026-11-24\"}");
        assertThat(json.read(written, Dated.class)).isEqualTo(dated);
    }

    @Test
    void bigDecimalIsReadExactlyFromStringOrNumber() {
        assertThat(json.read("{\"amount\":\"0.1\"}", Money.class).amount()).isEqualByComparingTo("0.1");
        assertThat(json.read("{\"amount\":0.1}", Money.class).amount()).isEqualByComparingTo("0.1");
        assertThat(json.read("{\"amount\":9007199254740993}", Money.class).amount())
                .isEqualByComparingTo("9007199254740993");
    }

    @Test
    void floatsInUntypedPayloadBecomeBigDecimal() {
        Map<?, ?> payload = json.read("{\"x\":1.1}", Map.class);

        assertThat(payload.get("x")).isInstanceOf(BigDecimal.class);
    }

    @Test
    void unknownPropertiesAreIgnoredWhenReading() {
        UUID id = UUID.fromString("0193a000-0000-7000-8000-000000000002");

        VoucherV1 read = json.read(
                "{\"amount\":\"1500000.00\",\"id\":\"" + id + "\",\"note\":\"field mới\",\"extra\":{\"a\":[1,2]}}",
                VoucherV1.class);

        assertThat(read.id()).isEqualTo(id);
        assertThat(read.amount()).isEqualByComparingTo("1500000.00");
    }

    @Test
    void writtenPayloadReadsBackEqual() {
        Voucher voucher = new Voucher(
                UUID.fromString("0193a000-0000-7000-8000-000000000003"),
                new BigDecimal("1500000"),
                List.of(new Line("G01", new BigDecimal("2.5000")), new Line("G02", new BigDecimal("10.0000"))));

        assertThat(json.read(json.write(voucher), Voucher.class)).isEqualTo(voucher);
    }
}
