package vn.mep.platform.internal.web;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.SortableBy;

/**
 * Đọc {@code page}, {@code size} và các {@code sort} của query thành {@link PageQuery} cho tham số controller (ADR 0014).
 * Danh sách thuộc tính cho phép sắp xếp và thứ tự mặc định lấy từ {@link SortableBy} trên chính tham số; tham số không
 * gắn annotation thì mọi {@code sort} đều bị từ chối. Tham số sai thì {@link PageQuery#parse} ném
 * {@code BusinessException}, {@code ApiExceptionHandler} đổi thành 400 {@code MEP-API-INVALID-PARAMETER}.
 */
final class PageQueryArgumentResolver implements HandlerMethodArgumentResolver {

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return PageQuery.class.equals(parameter.getParameterType());
    }

    @Override
    public @Nullable Object resolveArgument(
            MethodParameter parameter,
            @Nullable ModelAndViewContainer mavContainer,
            NativeWebRequest webRequest,
            @Nullable WebDataBinderFactory binderFactory) {
        SortableBy sortableBy = parameter.getParameterAnnotation(SortableBy.class);
        Set<String> allowed = sortableBy == null ? Set.of() : Set.copyOf(Arrays.asList(sortableBy.value()));
        String defaultSort = sortableBy == null ? null : sortableBy.defaultSort();
        String[] sort = webRequest.getParameterValues("sort");
        return PageQuery.parse(
                webRequest.getParameter("page"),
                webRequest.getParameter("size"),
                sort == null ? List.of() : List.of(sort),
                allowed,
                defaultSort);
    }
}
