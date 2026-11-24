package vn.mep.platform.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.exc.UnrecognizedPropertyException;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.platform.internal.json.PlatformJson;

/**
 * Kiểm quy ước JSON của lõi ({@link JacksonConfiguration}) trên {@link JsonMapper} do Spring Boot dựng, tức là
 * đúng cái mà Spring MVC dùng. Quy ước đặt hết bằng code (không có {@code spring.jackson.*} trong yml) nên test
 * này chạy cấu hình thật, không phải bản sao.
 */
class JacksonConventionsTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
            .withUserConfiguration(JacksonConfiguration.class);

    /** Thân có một số tiền, dùng cho mọi test về {@code BigDecimal}. */
    record Money(BigDecimal amount) {}

    /** Thân có một thời điểm và một ngày. */
    record Dated(Instant at, LocalDate on) {}

    /** Thân có một số nguyên. */
    record Counter(long count) {}

    private void withMapper(Consumer<JsonMapper> assertions) {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertions.accept(context.getBean(JsonMapper.class));
        });
    }

    @Test
    void bigDecimalIsWrittenAsPlainString() {
        withMapper(mapper -> {
            assertThat(mapper.writeValueAsString(new Money(new BigDecimal("1E+3"))))
                    .isEqualTo("{\"amount\":\"1000\"}");
            assertThat(mapper.writeValueAsString(new Money(new BigDecimal("12345678901234567890.1234"))))
                    .isEqualTo("{\"amount\":\"12345678901234567890.1234\"}");
            assertThat(mapper.writeValueAsString(new Money(new BigDecimal("0.10"))))
                    .isEqualTo("{\"amount\":\"0.10\"}");
        });
    }

    @Test
    void bigDecimalIsStringInsideCollectionsAndUntypedMaps() {
        withMapper(mapper -> {
            assertThat(mapper.writeValueAsString(List.of(new BigDecimal("1E+3"), new BigDecimal("2.50"))))
                    .isEqualTo("[\"1000\",\"2.50\"]");
            assertThat(mapper.writeValueAsString(Map.of("amount", new BigDecimal("1E+3"))))
                    .isEqualTo("{\"amount\":\"1000\"}");
        });
    }

    @Test
    void bigDecimalIsReadExactlyFromStringOrNumber() {
        withMapper(mapper -> {
            assertThat(mapper.readValue("{\"amount\":\"0.1\"}", Money.class).amount())
                    .isEqualByComparingTo("0.1");
            assertThat(mapper.readValue("{\"amount\":0.1}", Money.class).amount())
                    .isEqualByComparingTo("0.1");
            assertThat(mapper.readValue("{\"amount\":9007199254740993}", Money.class)
                            .amount())
                    .isEqualByComparingTo("9007199254740993");
        });
    }

    @Test
    void floatsInUntypedPayloadBecomeBigDecimal() {
        withMapper(mapper -> {
            Map<?, ?> payload = mapper.readValue("{\"x\":1.1}", Map.class);
            assertThat(payload.get("x")).isInstanceOf(BigDecimal.class);
        });
    }

    @Test
    void unknownPropertyIsRejected() {
        withMapper(mapper -> assertThatThrownBy(
                        () -> mapper.readValue("{\"amount\":\"1\",\"tenantId\":\"x\"}", Money.class))
                .isInstanceOf(UnrecognizedPropertyException.class));
    }

    @Test
    void instantsAndDatesAreIso8601() {
        withMapper(mapper -> {
            Dated dated = new Dated(Instant.parse("2026-11-23T03:04:05Z"), LocalDate.of(2026, 11, 23));

            String json = mapper.writeValueAsString(dated);

            assertThat(json).isEqualTo("{\"at\":\"2026-11-23T03:04:05Z\",\"on\":\"2026-11-23\"}");
            assertThat(mapper.readValue(json, Dated.class)).isEqualTo(dated);
        });
    }

    @Test
    void integersStayJsonNumbers() {
        withMapper(
                mapper -> assertThat(mapper.writeValueAsString(new Counter(5))).isEqualTo("{\"count\":5}"));
    }

    /**
     * {@code PlatformJson} (payload sự kiện) và mapper của web dùng chung một hàm cấu hình số và ngày: cùng một giá trị
     * ra cùng một chuỗi. Chỉ khác ở độ khoan dung khi đọc và thứ tự khóa (xem {@code PlatformJsonTest}).
     */
    @Test
    void webMapperAndPlatformJsonShareNumberAndDateConventions() {
        PlatformJson platformJson = new PlatformJson();
        withMapper(mapper -> {
            Money money = new Money(new BigDecimal("1E+3"));
            Dated dated = new Dated(Instant.parse("2026-11-23T03:04:05Z"), LocalDate.of(2026, 11, 23));

            assertThat(platformJson.write(money)).isEqualTo(mapper.writeValueAsString(money));
            assertThat(platformJson.write(dated)).isEqualTo(mapper.writeValueAsString(dated));
            assertThat(platformJson.read("{\"x\":1.1}", Map.class).get("x")).isInstanceOf(BigDecimal.class);
        });
    }
}
