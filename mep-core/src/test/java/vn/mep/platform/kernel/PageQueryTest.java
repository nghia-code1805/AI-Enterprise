package vn.mep.platform.kernel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/**
 * Phân tích tham số phân trang offset (ADR 0014): mặc định, khoảng hợp lệ của {@code page}/{@code size}, danh sách thuộc
 * tính được phép sắp xếp và khóa phụ {@code id} để các trang không trùng, không sót khi giá trị sắp xếp bằng nhau.
 */
class PageQueryTest {

    private static final Set<String> ALLOWED = Set.of("code", "amount", "createdAt");

    @Test
    void defaultsArePageZeroSizeTwentyAndDefaultSort() {
        PageQuery query = PageQuery.parse(null, null, List.of(), ALLOWED, "code,asc");

        assertThat(query.page()).isZero();
        assertThat(query.size()).isEqualTo(20);
        assertThat(query.sort()).isEqualTo(Sort.by(Sort.Order.asc("code")));
    }

    @Test
    void acceptsExplicitPageSizeAndSort() {
        PageQuery query = PageQuery.parse("2", "50", List.of("amount,desc", "code"), ALLOWED, "code,asc");

        assertThat(query.page()).isEqualTo(2);
        assertThat(query.size()).isEqualTo(50);
        assertThat(query.sort()).isEqualTo(Sort.by(Sort.Order.desc("amount"), Sort.Order.asc("code")));
    }

    @Test
    void emptyParametersCountAsAbsent() {
        PageQuery query = PageQuery.parse("", " ", List.of(""), ALLOWED, "code,asc");

        assertThat(query.page()).isZero();
        assertThat(query.size()).isEqualTo(PageQuery.DEFAULT_SIZE);
        assertThat(query.sort()).isEqualTo(Sort.by(Sort.Order.asc("code")));
    }

    @Test
    void sizeBoundsAreInclusive() {
        assertThat(PageQuery.parse(null, "1", List.of(), ALLOWED, null).size()).isEqualTo(1);
        assertThat(PageQuery.parse(null, "200", List.of(), ALLOWED, null).size())
                .isEqualTo(PageQuery.MAX_SIZE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "201", "abc", "-5", "1.5", "99999999999"})
    void rejectsSizeOutsideOneToTwoHundred(String size) {
        assertThatThrownBy(() -> PageQuery.parse(null, size, List.of(), ALLOWED, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(CommonErrorCode.INVALID_PARAMETER);
                    assertThat(ex.violations())
                            .extracting(FieldViolation::field)
                            .containsExactly("size");
                    assertThat(ex.violations().get(0).message()).isEqualTo("phải là số nguyên từ 1 đến 200");
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "abc", "1.5", "99999999999"})
    void rejectsNegativeOrNonNumericPage(String page) {
        assertThatThrownBy(() -> PageQuery.parse(page, null, List.of(), ALLOWED, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(CommonErrorCode.INVALID_PARAMETER);
                    assertThat(ex.violations())
                            .extracting(FieldViolation::field)
                            .containsExactly("page");
                });
    }

    /**
     * {@code page × size} vượt {@code Integer.MAX_VALUE} làm Spring Data ném lỗi lúc đổi offset sang {@code int} (thành 500);
     * phải bị chặn ở đây thành 400 lỗi field {@code page}, kể cả khi {@code size} lấy mặc định.
     */
    @ParameterizedTest
    @CsvSource({"2147483647,200", "2147483647,2", "10737419,200", "107374183,"})
    void rejectsPageWhoseOffsetExceedsIntegerMax(String page, String size) {
        assertThatThrownBy(() -> PageQuery.parse(page, size, List.of(), ALLOWED, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(CommonErrorCode.INVALID_PARAMETER);
                    assertThat(ex.violations())
                            .extracting(FieldViolation::field)
                            .containsExactly("page");
                    assertThat(ex.violations().get(0).message()).contains("2147483647");
                });
    }

    /** Biên: offset đúng bằng {@code Integer.MAX_VALUE} còn chấp nhận được, và {@code toPageable} dựng được. */
    @ParameterizedTest
    @CsvSource({"2147483647,1", "10737418,200", "107374182,"})
    void acceptsPageWhoseOffsetIsAtMostIntegerMax(String page, String size) {
        PageQuery query = PageQuery.parse(page, size, List.of(), ALLOWED, null);

        assertThat(query.page()).isEqualTo(Integer.parseInt(page));
        assertThat(query.toPageable().getOffset()).isLessThanOrEqualTo(Integer.MAX_VALUE);
    }

    @Test
    void offsetLimitIsNotReportedWhenSizeItselfIsInvalid() {
        assertThatThrownBy(() -> PageQuery.parse("2147483647", "0", List.of(), ALLOWED, null))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.violations())
                                .extracting(FieldViolation::field)
                                .containsExactly("size"));
    }

    @Test
    void recordRejectsAnOffsetBeyondIntegerMax() {
        assertThatThrownBy(() -> new PageQuery(Integer.MAX_VALUE, 2, Sort.unsorted()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsSortOnPropertyNotAllowed() {
        assertThatThrownBy(() -> PageQuery.parse(null, null, List.of("tenantId,desc"), ALLOWED, "code,asc"))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.violations())
                            .extracting(FieldViolation::field)
                            .containsExactly("sort");
                    assertThat(ex.violations().get(0).message())
                            .contains("tenantId")
                            .contains("amount, code, createdAt");
                });
    }

    @Test
    void rejectsUnknownDirection() {
        assertThatThrownBy(() -> PageQuery.parse(null, null, List.of("code,up"), ALLOWED, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.violations())
                            .extracting(FieldViolation::field)
                            .containsExactly("sort");
                    assertThat(ex.violations().get(0).message()).contains("asc").contains("desc");
                });
    }

    @Test
    void directionIsCaseInsensitiveAndDefaultsToAscending() {
        PageQuery query = PageQuery.parse(null, null, List.of("amount,DESC", "code"), ALLOWED, null);

        assertThat(query.sort()).containsExactly(Sort.Order.desc("amount"), Sort.Order.asc("code"));
    }

    @Test
    void rejectsMalformedAndRepeatedSortValues() {
        for (List<String> sort : List.of(List.of("code,asc,desc"), List.of(",desc"), List.of("code,", "amount"))) {
            assertThatThrownBy(() -> PageQuery.parse(null, null, sort, ALLOWED, null))
                    .as("sort=%s", sort)
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            ex -> assertThat(ex.violations())
                                    .extracting(FieldViolation::field)
                                    .containsExactly("sort"));
        }
        assertThatThrownBy(() -> PageQuery.parse(null, null, List.of("code,asc", "code,desc"), ALLOWED, null))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.violations())
                                .extracting(FieldViolation::field)
                                .containsExactly("sort"));
    }

    @Test
    void reportsEveryProblemAtOnce() {
        assertThatThrownBy(() -> PageQuery.parse("-1", "0", List.of("x"), ALLOWED, null))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.violations())
                                .extracting(FieldViolation::field)
                                .containsExactly("page", "size", "sort"));
    }

    @Test
    void appendsIdAscAsTieBreaker() {
        Pageable pageable = PageQuery.parse("1", "10", List.of("amount,desc"), ALLOWED, null)
                .toPageable();

        assertThat(pageable.getPageNumber()).isEqualTo(1);
        assertThat(pageable.getPageSize()).isEqualTo(10);
        assertThat(pageable.getSort()).containsExactly(Sort.Order.desc("amount"), Sort.Order.asc("id"));
    }

    @Test
    void keepsAnExplicitIdOrderInsteadOfAppendingAnother() {
        Pageable pageable = PageQuery.parse(null, null, List.of("id,desc"), Set.of("id", "code"), null)
                .toPageable();

        assertThat(pageable.getSort()).containsExactly(Sort.Order.desc("id"));
    }

    @Test
    void withoutAnySortTheOrderIsByIdOnly() {
        Pageable pageable =
                PageQuery.parse(null, null, List.of(), ALLOWED, null).toPageable();

        assertThat(pageable.getSort()).containsExactly(Sort.Order.asc("id"));
    }

    @Test
    void withoutAllowedSortAnySortIsRejected() {
        assertThatThrownBy(() -> PageQuery.parse(null, null, List.of("code"), Set.of(), null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.violations())
                            .extracting(FieldViolation::field)
                            .containsExactly("sort");
                    assertThat(ex.violations().get(0).message()).contains("không hỗ trợ sắp xếp");
                });
    }

    /** Sai ở chỗ khai báo (lập trình viên), không phải lỗi của client: không thành 400. */
    @Test
    void defaultSortOutsideTheAllowedListIsAProgrammingError() {
        assertThatThrownBy(() -> PageQuery.parse(null, null, List.of(), ALLOWED, "tenantId,asc"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tenantId");
    }
}
