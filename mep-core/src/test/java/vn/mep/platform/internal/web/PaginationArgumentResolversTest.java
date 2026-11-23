package vn.mep.platform.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Method;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.data.domain.Sort;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CursorPage;
import vn.mep.platform.kernel.CursorQuery;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.SortableBy;

/**
 * Hai resolver đọc tham số phân trang từ query: {@code PageQuery} lấy danh sách sort cho phép từ {@code @SortableBy} trên
 * chính tham số (không gắn thì mọi {@code sort} đều bị từ chối), {@code CursorQuery} đọc {@code cursor} và {@code size}.
 * Lỗi là {@code BusinessException} để {@code ApiExceptionHandler} đổi thành 400.
 */
class PaginationArgumentResolversTest {

    private final PageQueryArgumentResolver pageResolver = new PageQueryArgumentResolver();
    private final CursorQueryArgumentResolver cursorResolver = new CursorQueryArgumentResolver();

    @SuppressWarnings("unused")
    void handler(
            @SortableBy(
                            value = {"code", "amount"},
                            defaultSort = "code,desc")
                    PageQuery annotated,
            PageQuery plain,
            CursorQuery cursor,
            String other) {}

    @Test
    void supportsOnlyTheTwoPagingTypes() throws Exception {
        assertThat(pageResolver.supportsParameter(parameter(0))).isTrue();
        assertThat(pageResolver.supportsParameter(parameter(2))).isFalse();
        assertThat(cursorResolver.supportsParameter(parameter(2))).isTrue();
        assertThat(cursorResolver.supportsParameter(parameter(3))).isFalse();
    }

    @Test
    void readsPageSizeAndRepeatedSortAgainstTheAnnotation() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test");
        request.setParameter("page", "3");
        request.setParameter("size", "5");
        request.setParameter("sort", "amount,desc", "code");

        PageQuery query =
                (PageQuery) pageResolver.resolveArgument(parameter(0), null, new ServletWebRequest(request), null);

        assertThat(query).isNotNull();
        assertThat(query.page()).isEqualTo(3);
        assertThat(query.size()).isEqualTo(5);
        assertThat(query.sort()).isEqualTo(Sort.by(Sort.Order.desc("amount"), Sort.Order.asc("code")));
    }

    @Test
    void usesTheDefaultSortOfTheAnnotationWhenNoSortIsGiven() throws Exception {
        PageQuery query = (PageQuery) pageResolver.resolveArgument(
                parameter(0), null, new ServletWebRequest(new MockHttpServletRequest("GET", "/api/test")), null);

        assertThat(query).isNotNull();
        assertThat(query.sort()).isEqualTo(Sort.by(Sort.Order.desc("code")));
    }

    @Test
    void rejectsSortOutsideTheAnnotationList() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test");
        request.setParameter("sort", "tenantId");

        assertThatThrownBy(() -> pageResolver.resolveArgument(parameter(0), null, new ServletWebRequest(request), null))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.violations())
                                .extracting(FieldViolation::field)
                                .containsExactly("sort"));
    }

    @Test
    void withoutSortableByAnySortIsRejectedAndOrderIsById() throws Exception {
        MockHttpServletRequest withSort = new MockHttpServletRequest("GET", "/api/test");
        withSort.setParameter("sort", "code");
        assertThatThrownBy(
                        () -> pageResolver.resolveArgument(parameter(1), null, new ServletWebRequest(withSort), null))
                .isInstanceOf(BusinessException.class);

        PageQuery query = (PageQuery) pageResolver.resolveArgument(
                parameter(1), null, new ServletWebRequest(new MockHttpServletRequest("GET", "/api/test")), null);

        assertThat(query).isNotNull();
        assertThat(query.toPageable().getSort()).containsExactly(Sort.Order.asc("id"));
    }

    @Test
    void readsCursorAndSize() throws Exception {
        UUID id = UUID.fromString("0193a000-0000-7000-8000-000000000042");
        String cursor = CursorPage.of(java.util.List.of(id, id), 1, java.util.function.Function.<UUID>identity())
                .nextCursor();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test");
        request.setParameter("cursor", cursor);
        request.setParameter("size", "7");

        CursorQuery query =
                (CursorQuery) cursorResolver.resolveArgument(parameter(2), null, new ServletWebRequest(request), null);

        assertThat(query).isNotNull();
        assertThat(query.after()).isEqualTo(id);
        assertThat(query.size()).isEqualTo(7);
    }

    @Test
    void badCursorIsRejected() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test");
        request.setParameter("cursor", "!!");

        assertThatThrownBy(
                        () -> cursorResolver.resolveArgument(parameter(2), null, new ServletWebRequest(request), null))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.violations())
                                .extracting(FieldViolation::field)
                                .containsExactly("cursor"));
    }

    private MethodParameter parameter(int index) throws NoSuchMethodException {
        Method method = getClass()
                .getDeclaredMethod("handler", PageQuery.class, PageQuery.class, CursorQuery.class, String.class);
        return new MethodParameter(method, index);
    }
}
