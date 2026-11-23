package vn.mep.platform.kernel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.domain.Limit;

/**
 * Phân trang keyset theo {@code id} (ADR 0014): cursor mờ đục là base64url không padding của 16 byte UUID (22 ký tự),
 * đi một vòng qua {@code CursorPage.of} rồi {@code CursorQuery.parse} phải ra đúng id, và mọi cursor sai dạng bị từ chối
 * thay vì bị đoán.
 */
class CursorQueryTest {

    private static final UUID FIRST = UUID.fromString("0193a000-0000-7000-8000-000000000001");
    private static final UUID SECOND = UUID.fromString("0193a000-0000-7000-8000-000000000002");
    private static final UUID THIRD = UUID.fromString("ffffffff-ffff-7fff-bfff-ffffffffffff");

    @Test
    void roundTripsAnIdThroughTheCursor() {
        CursorPage<UUID> page = CursorPage.of(List.of(FIRST, SECOND, THIRD), 2, Function.identity());

        assertThat(page.items()).containsExactly(FIRST, SECOND);
        assertThat(page.nextCursor()).hasSize(22).matches("[A-Za-z0-9_-]{22}");
        assertThat(CursorQuery.parse(page.nextCursor(), "2").after()).isEqualTo(SECOND);
    }

    @Test
    void roundTripsIdsWithTheHighBitSet() {
        CursorPage<UUID> page = CursorPage.of(List.of(THIRD, FIRST), 1, Function.identity());

        assertThat(CursorQuery.parse(page.nextCursor(), null).after()).isEqualTo(THIRD);
    }

    @Test
    void firstPageHasNoCursorAndDefaultSize() {
        CursorQuery query = CursorQuery.parse(null, null);

        assertThat(query.after()).isNull();
        assertThat(query.size()).isEqualTo(PageQuery.DEFAULT_SIZE);
        assertThat(CursorQuery.parse("", "").after()).isNull();
    }

    @Test
    void acceptsTheCanonicalCursorOfTheNilUuid() {
        assertThat(CursorQuery.parse("AAAAAAAAAAAAAAAAAAAAAA", null).after()).isEqualTo(new UUID(0L, 0L));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "!!",
                "AAAA", // 3 byte, không đủ 16
                "AAAAAAAAAAAAAAAAAAAA", // 20 ký tự → 15 byte
                "AAAAAAAAAAAAAAAAAAAAAAAA", // 24 ký tự (có padding) → 18 byte
                "AAAAAAAAAAAAAAAAAAAA!A", // đủ 22 ký tự nhưng có ký tự ngoài bảng chữ
                "AAAAAAAAAAAAAAAAAAAAA+", // '+' của base64 chuẩn, không thuộc base64url
                "AAAAAAAAAAAAAAAAAAAAAB" // 22 ký tự, bit thừa khác 0: không phải dạng chuẩn
            })
    void rejectsGarbageCursor(String cursor) {
        assertThatThrownBy(() -> CursorQuery.parse(cursor, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(CommonErrorCode.INVALID_PARAMETER);
                    assertThat(ex.violations())
                            .extracting(FieldViolation::field)
                            .containsExactly("cursor");
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "201", "abc", "-1"})
    void rejectsSizeOutsideOneToTwoHundred(String size) {
        assertThatThrownBy(() -> CursorQuery.parse(null, size))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.violations())
                                .extracting(FieldViolation::field)
                                .containsExactly("size"));
    }

    @Test
    void reportsCursorAndSizeProblemsTogether() {
        assertThatThrownBy(() -> CursorQuery.parse("!!", "0"))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.violations())
                                .extracting(FieldViolation::field)
                                .containsExactly("cursor", "size"));
    }

    @Test
    void nextCursorIsNullOnLastPage() {
        assertThat(CursorPage.of(List.of(FIRST, SECOND), 2, Function.identity()).nextCursor())
                .isNull();
        assertThat(CursorPage.of(List.of(FIRST), 2, Function.identity()).nextCursor())
                .isNull();
        assertThat(CursorPage.<UUID>of(List.of(), 2, Function.identity()).nextCursor())
                .isNull();
    }

    @Test
    void lastPageKeepsEveryRow() {
        CursorPage<UUID> page = CursorPage.of(List.of(FIRST, SECOND), 2, Function.identity());

        assertThat(page.items()).containsExactly(FIRST, SECOND);
    }

    @Test
    void limitPlusOneAsksForOneRowMoreThanThePageSize() {
        assertThat(CursorQuery.parse(null, "2").limitPlusOne()).isEqualTo(Limit.of(3));
        assertThat(CursorQuery.parse(null, "200").limitPlusOne()).isEqualTo(Limit.of(201));
    }
}
