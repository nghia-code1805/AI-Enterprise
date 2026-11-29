package vn.mep.platform.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.ServletException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Ranh giới của advice catch-all: lỗi bảo mật không được nuốt (một nơi duy nhất tạo thân 401/403 là chuỗi bảo mật), và
 * phản hồi đã gửi đi một phần thì không ghi thêm. Phần ánh xạ ngoại lệ thành mã do {@code ApiProblemsTest} và
 * {@code ApiErrorHandlingIT} kiểm.
 */
class ApiExceptionHandlerTest {

    private final ApiExceptionHandler handler =
            new ApiExceptionHandler(new ApiProblems(JsonMapper.builder().build(), new SimpleMeterRegistry()));

    @Test
    void accessDeniedIsRethrownForTheSecurityChain() {
        AccessDeniedException denied = new AccessDeniedException("Access Denied");

        assertThatThrownBy(() -> handler.handleOther(denied, request(), new MockHttpServletResponse()))
                .isSameAs(denied);
    }

    @Test
    void authenticationFailureIsRethrownForTheSecurityChain() {
        BadCredentialsException failure = new BadCredentialsException("Bad credentials");

        assertThatThrownBy(() -> handler.handleOther(failure, request(), new MockHttpServletResponse()))
                .isSameAs(failure);
    }

    /** Container hay MVC bọc lỗi chưa xử lý trong {@code ServletException}: lỗi bảo mật bên trong vẫn phải đi tiếp. */
    @Test
    void securityFailureWrappedInServletExceptionIsRethrown() {
        ServletException wrapped = new ServletException("Request processing failed", new AccessDeniedException("x"));

        assertThatThrownBy(() -> handler.handleOther(wrapped, request(), new MockHttpServletResponse()))
                .isSameAs(wrapped);
    }

    @Test
    void otherExceptionsStillGetAProblemBody() throws Exception {
        ResponseEntity<?> response =
                handler.handleOther(new IllegalStateException("bí mật"), request(), new MockHttpServletResponse());

        assertThat(response).isNotNull();
        assertThat(response.getStatusCode().value()).isEqualTo(500);
    }

    /**
     * 409 chung của {@code ResponseStatusException} không phải xung đột phiên bản: giữ status 409 nhưng mã là
     * {@code REQUEST_REJECTED}. {@code CONFLICT} chỉ dành cho khóa lạc quan và {@code If-Match} lệch.
     */
    @Test
    void genericConflictStatusIsRequestRejectedNotConflict() throws Exception {
        ResponseEntity<Object> response = handler.handleException(
                new ResponseStatusException(HttpStatus.CONFLICT, "bí mật"), new ServletWebRequest(request()));

        assertThat(response).isNotNull();
        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody()).isInstanceOfSatisfying(ProblemDetail.class, problem -> {
            assertThat(problem.getStatus()).isEqualTo(409);
            assertThat(problem.getProperties()).containsEntry("code", "MEP-API-REQUEST-REJECTED");
            assertThat(problem.getDetail()).isEqualTo("Yêu cầu bị từ chối.");
        });
    }

    /** Phản hồi đã gửi đi thì không còn chỗ cho thân lỗi: trả {@code null} để Spring coi như đã xử lý xong. */
    @Test
    void committedResponseIsNotWrittenTo() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.getOutputStream().write("đã gửi".getBytes(StandardCharsets.UTF_8));
        response.flushBuffer();

        ResponseEntity<?> result = handler.handleOther(new IllegalStateException("bí mật"), request(), response);

        assertThat(result).isNull();
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo("đã gửi");
    }

    private static MockHttpServletRequest request() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test");
        request.setAttribute(TraceIds.REQUEST_ATTRIBUTE, "0123456789abcdef0123456789abcdef");
        return request;
    }
}
