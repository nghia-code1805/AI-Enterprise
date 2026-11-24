package vn.mep.platform.kernel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * {@code ETag} mạnh theo {@code version} và đọc {@code If-Match} (ADR 0014): chỉ nhận đúng một giá trị dạng
 * {@code "<số không âm>"} (hoặc dạng yếu {@code W/"<số không âm>"} mà proxy nén đổi ra); thiếu là 428, sai dạng là 400,
 * lệch phiên bản là 409.
 */
class ETagsTest {

    @Test
    void formatsStrongETag() {
        assertThat(ETags.of(3L)).isEqualTo("\"3\"");
        assertThat(ETags.of(0L)).isEqualTo("\"0\"");
    }

    @Test
    void formatsETagOfEntityFromItsVersion() {
        assertThat(ETags.of(entityWithVersion(7L))).isEqualTo("\"7\"");
    }

    @Test
    void refusesETagOfAnEntityThatIsNotSavedYet() {
        assertThatThrownBy(() -> ETags.of(entityWithVersion(null)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("chưa được lưu");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"3\"", "\"0\"", "\"41\"", " \"3\" "})
    void parsesQuotedNumber(String ifMatch) {
        assertThat(ETags.parseIfMatch(ifMatch))
                .isEqualTo(Long.parseLong(ifMatch.replace("\"", "").strip()));
    }

    /**
     * Proxy nén (nginx gzip, Cloudflare) đổi ETag mạnh "3" thành yếu W/"3". Lõi chỉ phát ETag là số version nên dạng yếu
     * vẫn xác định đúng phiên bản: nhận như "3" (lệch so với plan ban đầu của M4, ADR 0014).
     */
    @ParameterizedTest
    @ValueSource(strings = {"W/\"3\"", "W/\"0\"", " W/\"41\" "})
    void parsesWeakETagLikeTheStrongOne(String ifMatch) {
        assertThat(ETags.parseIfMatch(ifMatch))
                .isEqualTo(Long.parseLong(
                        ifMatch.replace("W/", "").replace("\"", "").strip()));
    }

    @Test
    void roundTripsWhatItFormats() {
        assertThat(ETags.parseIfMatch(ETags.of(12345L))).isEqualTo(12345L);
        assertThat(ETags.parseIfMatch(ETags.of(Long.MAX_VALUE))).isEqualTo(Long.MAX_VALUE);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void missingIfMatchIsPreconditionRequired(@Nullable String ifMatch) {
        assertThatThrownBy(() -> ETags.parseIfMatch(ifMatch)).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.errorCode()).isEqualTo(CommonErrorCode.PRECONDITION_REQUIRED);
            assertThat(e.detail()).contains("If-Match");
        });
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "*",
                "W/*",
                "W/3",
                "w/\"3\"",
                "W/\"\"",
                "W/\"abc\"",
                "W/\"3\", W/\"4\"",
                "\"3\", \"4\"",
                "3",
                "\"abc\"",
                "\"-1\"",
                "\"03\"",
                "\"3",
                "\"\"",
                "\"99999999999999999999\""
            })
    void malformedIfMatchIsInvalidParameter(String ifMatch) {
        assertThatThrownBy(() -> ETags.parseIfMatch(ifMatch)).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.errorCode()).isEqualTo(CommonErrorCode.INVALID_PARAMETER);
            assertThat(e.violations()).extracting(FieldViolation::field).containsExactly("If-Match");
        });
    }

    @Test
    void sameVersionPassesTheCheck() {
        ETags.requireVersion(entityWithVersion(3L), 3L);
    }

    @Test
    void versionMismatchIsConflict() {
        assertThatThrownBy(() -> ETags.requireVersion(entityWithVersion(4L), 3L))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.errorCode()).isEqualTo(CommonErrorCode.CONFLICT);
                    assertThat(e.detail()).contains("\"3\"").contains("\"4\"");
                });
    }

    private static BaseEntity entityWithVersion(@Nullable Long version) {
        BaseEntity entity = mock(BaseEntity.class);
        when(entity.getVersion()).thenReturn(version);
        return entity;
    }
}
