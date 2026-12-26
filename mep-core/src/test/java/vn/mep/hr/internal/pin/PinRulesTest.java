package vn.mep.hr.internal.pin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** PIN ở trạm: sáu số, không dễ đoán (ADR 0066). */
class PinRulesTest {

    @ParameterizedTest
    @ValueSource(
            strings = {"000000", "777777", "123456", "456789", "987654", "543210", "12345", "1234567", "12a456", ""})
    void easyOrMalformedPinsAreRefused(String pin) {
        assertThat(PinRules.acceptable(pin)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"123457", "112233", "890123", "010101", "482913", "000001"})
    void othersAreAccepted(String pin) {
        assertThat(PinRules.acceptable(pin)).isTrue();
    }

    @Test
    void generatedPinsAreAlwaysAcceptableAndVary() {
        assertThat(Stream.generate(PinRules::generate).limit(2000))
                .allMatch(PinRules::acceptable)
                .satisfies(pins -> assertThat(pins.stream().distinct().count()).isGreaterThan(1900));
    }
}
