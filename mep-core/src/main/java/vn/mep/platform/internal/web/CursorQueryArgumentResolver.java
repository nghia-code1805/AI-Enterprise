package vn.mep.platform.internal.web;

import org.jspecify.annotations.Nullable;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import vn.mep.platform.kernel.CursorQuery;

/**
 * Đọc {@code cursor} và {@code size} của query thành {@link CursorQuery} cho tham số controller (ADR 0014). Cursor hoặc
 * size sai thì {@link CursorQuery#parse} ném {@code BusinessException}, {@code ApiExceptionHandler} đổi thành 400
 * {@code MEP-API-INVALID-PARAMETER}.
 */
final class CursorQueryArgumentResolver implements HandlerMethodArgumentResolver {

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return CursorQuery.class.equals(parameter.getParameterType());
    }

    @Override
    public @Nullable Object resolveArgument(
            MethodParameter parameter,
            @Nullable ModelAndViewContainer mavContainer,
            NativeWebRequest webRequest,
            @Nullable WebDataBinderFactory binderFactory) {
        return CursorQuery.parse(webRequest.getParameter("cursor"), webRequest.getParameter("size"));
    }
}
