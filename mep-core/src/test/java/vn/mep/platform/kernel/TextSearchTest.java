package vn.mep.platform.kernel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Giới hạn của chữ tìm; cách khớp kiểm trên PostgreSQL thật ở {@code TextSearchIT}. */
class TextSearchTest {

    @Test
    void blankTextMeansNoSearchAndTheLimitsAreInclusive() {
        assertThatCode(() -> TextSearch.of(null)).doesNotThrowAnyException();
        assertThatCode(() -> TextSearch.of("   ")).doesNotThrowAnyException();
        assertThatCode(() -> TextSearch.of(" một  hai ba bốn năm ")).doesNotThrowAnyException();
        assertThatCode(() -> TextSearch.of("a".repeat(TextSearch.MAX_LENGTH))).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1 2 3 4 5 6", "a\0b"})
    void tooManyWordsOrAnUnstorableCharacterIsRejected(String q) {
        assertRejected(q);
    }

    @Test
    void tooLongTextIsRejected() {
        assertRejected("a".repeat(TextSearch.MAX_LENGTH + 1));
    }

    private static void assertRejected(String q) {
        assertThatThrownBy(() -> TextSearch.of(q)).isInstanceOfSatisfying(BusinessException.class, ex -> {
            assertThat(ex.errorCode()).isEqualTo(CommonErrorCode.INVALID_PARAMETER);
            assertThat(ex.violations()).extracting(FieldViolation::field).containsExactly("q");
        });
    }
}
