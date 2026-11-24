package vn.mep.platform.internal.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import org.junit.jupiter.api.Test;

/** {@link AuditOrigin}: phạm vi theo luồng, lồng nhau, khôi phục khi xong hay khi lỗi, và cắt {@code source} theo cột. */
class AuditOriginTest {

    private static final AuditOrigin OUTER = new AuditOrigin("HTTP GET /api/a", "10.0.0.1");
    private static final AuditOrigin INNER = new AuditOrigin("job:x", null);

    @Test
    void isEmptyOutsideAnyScope() {
        assertThat(AuditOrigin.current()).isEmpty();
    }

    @Test
    void callWithSetsTheOriginAndReturnsTheResult() {
        String result = AuditOrigin.callWith(OUTER, () -> {
            assertThat(AuditOrigin.current()).contains(OUTER);
            return "kết quả";
        });

        assertThat(result).isEqualTo("kết quả");
        assertThat(AuditOrigin.current()).isEmpty();
    }

    @Test
    void nestedScopeRestoresTheOuterOneWhenDone() {
        AuditOrigin.callWith(OUTER, () -> {
            AuditOrigin.callWith(INNER, () -> {
                assertThat(AuditOrigin.current()).contains(INNER);
                return null;
            });
            assertThat(AuditOrigin.current()).contains(OUTER);
            return null;
        });

        assertThat(AuditOrigin.current()).isEmpty();
    }

    @Test
    void scopeIsRestoredEvenWhenTheActionThrows() {
        IllegalStateException failure = new IllegalStateException("hỏng giữa chừng");

        Throwable thrown = catchThrowable(() -> AuditOrigin.callWith(OUTER, () -> {
            AuditOrigin.callWith(INNER, () -> {
                throw failure;
            });
            return null;
        }));

        assertThat(thrown).isSameAs(failure);
        assertThat(AuditOrigin.current()).isEmpty();
    }

    @Test
    void longSourceIsCutToTheColumnWidth() {
        AuditOrigin origin = new AuditOrigin("x".repeat(500), null);

        assertThat(origin.source()).hasSize(AuditOrigin.MAX_SOURCE_LENGTH);
    }

    @Test
    void cuttingNeverSplitsASurrogatePair() {
        String emoji = new String(Character.toChars(0x1F600));
        // Ký tự thứ 200 là nửa đầu của một cặp thay thế: cắt giữa cặp sẽ để lại nửa cặp không hợp lệ UTF-8.
        String source = "x".repeat(AuditOrigin.MAX_SOURCE_LENGTH - 1) + emoji;

        AuditOrigin origin = new AuditOrigin(source, null);

        assertThat(origin.source()).isEqualTo("x".repeat(AuditOrigin.MAX_SOURCE_LENGTH - 1));
    }
}
