package vn.mep.platform.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.ServletException;
import java.io.EOFException;
import java.io.IOException;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.List;
import java.util.stream.Stream;
import org.apache.catalina.connector.ClientAbortException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Ranh giới của advice catch-all: lỗi bảo mật không được nuốt (một nơi duy nhất tạo thân 401/403 là chuỗi bảo mật), và
 * phản hồi đã gửi đi một phần thì không ghi thêm. Phần ánh xạ ngoại lệ thành mã do {@code ApiProblemsTest} và
 * {@code ApiErrorHandlingIT} kiểm.
 */
class ApiExceptionHandlerTest {

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final ApiExceptionHandler handler =
            new ApiExceptionHandler(new ApiProblems(JsonMapper.builder().build(), meters));

    private final Logger rootLogger = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Level previousRootLevel = Level.INFO;

    @BeforeEach
    void captureLogs() {
        previousRootLevel = rootLogger.getLevel();
        rootLogger.setLevel(Level.DEBUG);
        logs.start();
        rootLogger.addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        rootLogger.detachAppender(logs);
        logs.stop();
        rootLogger.setLevel(previousRootLevel);
    }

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

    // ---- Client ngắt kết nối giữa chừng (M6): không phải lỗi hệ thống ----

    /**
     * Client đóng kết nối khi đang nhận phản hồi: {@code ClientAbortException} của Tomcat hoặc
     * {@code AsyncRequestNotUsableException} của Spring trong chuỗi nguyên nhân. Không ghi thân lỗi, không {@code ERROR}/
     * {@code WARN}, không stack, không tính vào {@code mep.api.errors}; status đặt 500 (không phải 2xx) để
     * {@code IdempotencyFilter} rollback và không lưu bản ghi phát lại rỗng.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("disconnects")
    void clientDisconnectWritesNoBodyLogsBelowWarnWithoutStackAndIsNotA2xx(String description, Exception disconnect)
            throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        ResponseEntity<?> result = handler.handleOther(disconnect, request(), response);

        assertThat(result).isNull();
        assertThat(response.getContentAsByteArray()).isEmpty();
        assertThat(response.getContentType()).isNull();
        assertThat(response.getStatus()).as("không được là 2xx").isEqualTo(500);
        assertThat(logs.list).as("log của lần ngắt kết nối").isNotEmpty();
        assertThat(logs.list).allSatisfy(event -> {
            assertThat(event.getLevel().isGreaterOrEqual(Level.WARN))
                    .as("mức %s: %s", event.getLevel(), event.getFormattedMessage())
                    .isFalse();
            assertThat(event.getThrowableProxy()).as("không stack").isNull();
        });
        assertThat(logs.list)
                .anySatisfy(
                        event -> assertThat(event.getFormattedMessage()).contains("0123456789abcdef0123456789abcdef"));
        // Không phải lỗi API: không một thân lỗi nào được dựng nên bộ đếm không có chuỗi nào.
        assertThat(meters.find(ApiProblems.METRIC_ERRORS).counters()).isEmpty();
    }

    static Stream<Arguments> disconnects() {
        return Stream.of(
                Arguments.of("ClientAbortException", new ClientAbortException(new IOException("Broken pipe"))),
                Arguments.of("AsyncRequestNotUsableException", new AsyncRequestNotUsableException("không ghi được")),
                Arguments.of(
                        "ClientAbortException bọc trong ServletException",
                        new ServletException(
                                "Request processing failed",
                                new ClientAbortException(new IOException("Broken pipe")))));
    }

    /** Phản hồi đã gửi một phần rồi client mới đi: không ghi gì thêm, không đổi được status, không log lỗi. */
    @Test
    void clientDisconnectOnACommittedResponseDoesNotWarnNorChangeTheStatus() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.getOutputStream().write("đã gửi".getBytes(StandardCharsets.UTF_8));
        response.flushBuffer();

        ResponseEntity<?> result =
                handler.handleOther(new ClientAbortException(new IOException("Broken pipe")), request(), response);

        assertThat(result).isNull();
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo("đã gửi");
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(logs.list)
                .noneSatisfy(event -> assertThat(event.getLevel().isGreaterOrEqual(Level.WARN))
                        .isTrue());
    }

    /**
     * Lỗi nói chuyện với database có dấu hiệu "đứt kết nối" ở đáy chuỗi ({@code EOFException}, "Connection reset by peer")
     * không phải client ngắt kết nối: vẫn là 503 {@code MEP-API-BUSY} kèm {@code WARN}, và được tính vào
     * {@code mep.api.errors}.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("databaseSideFailures")
    void databaseSideConnectionFailuresStayBusyEvenWithDisconnectLikeCauses(String description, Exception failure)
            throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(ApiExceptionHandler.isClientDisconnect(failure)).isFalse();
        ResponseEntity<ProblemDetail> result = handler.handleOther(failure, request(), response);

        assertThat(result).isNotNull();
        assertThat(result.getStatusCode().value()).isEqualTo(503);
        assertThat(result.getBody().getProperties()).containsEntry("code", "MEP-API-BUSY");
        assertThat(logs.list).anySatisfy(event -> assertThat(event.getLevel()).isEqualTo(Level.WARN));
        assertThat(logs.list).noneSatisfy(event -> assertThat(event.getLevel()).isEqualTo(Level.ERROR));
        assertThat(meters.counter(ApiProblems.METRIC_ERRORS, "code", "MEP-API-BUSY", "status", "503")
                        .count())
                .isEqualTo(1.0);
    }

    static Stream<Arguments> databaseSideFailures() {
        return Stream.of(
                Arguments.of(
                        "TransactionSystemException ← SQLException(08006) ← EOFException",
                        new TransactionSystemException(
                                "bí mật", new SQLException("bí mật", "08006", new EOFException("kết nối đã đóng")))),
                Arguments.of(
                        "CannotCreateTransactionException ← SQLException(08006) ← EOFException",
                        new CannotCreateTransactionException(
                                "bí mật", new SQLException("bí mật", "08006", new EOFException("kết nối đã đóng")))),
                Arguments.of(
                        "TransactionSystemException ← SQLException(08006) ← SocketException(Connection reset by peer)",
                        new TransactionSystemException(
                                "bí mật",
                                new SQLException("bí mật", "08006", new SocketException("Connection reset by peer")))),
                // Điều kiện loại trừ thắng cả khi có ClientAbortException trong cùng chuỗi.
                Arguments.of(
                        "TransactionSystemException ← SQLException(08006) ← ClientAbortException",
                        new TransactionSystemException(
                                "bí mật", new SQLException("bí mật", "08006", new ClientAbortException("đã đóng")))));
    }

    /** Chữ "Broken pipe" ở đáy chuỗi mà không có ClientAbortException hay AsyncRequestNotUsableException thì chỉ là lỗi thường. */
    @Test
    void brokenPipeMessageAloneIsNotAClientDisconnect() throws Exception {
        IllegalStateException failure = new IllegalStateException("bí mật", new IOException("Broken pipe"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(ApiExceptionHandler.isClientDisconnect(failure)).isFalse();
        assertThat(ApiExceptionHandler.isClientDisconnect(new EOFException("hết dữ liệu")))
                .isFalse();
        ResponseEntity<?> result = handler.handleOther(failure, request(), response);

        assertThat(result).isNotNull();
        assertThat(result.getStatusCode().value()).isEqualTo(500);
        assertThat(logs.list).anySatisfy(event -> assertThat(event.getLevel()).isEqualTo(Level.ERROR));
        assertThat(meters.find(ApiProblems.METRIC_ERRORS).counters()).hasSize(1);
    }

    /** Lỗi khác vẫn là lỗi: IOException không phải ngắt kết nối ra 500, log {@code ERROR} kèm {@code traceId} và stack. */
    @Test
    void otherIoFailureStaysAnErrorWithTraceIdAndStack() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        ResponseEntity<?> result = handler.handleOther(new IOException("Hết dung lượng đĩa"), request(), response);

        assertThat(result).isNotNull();
        assertThat(result.getStatusCode().value()).isEqualTo(500);
        List<ILoggingEvent> errors = logs.list.stream()
                .filter(event -> event.getLevel() == Level.ERROR)
                .toList();
        assertThat(errors).hasSize(1);
        assertThat(errors.getFirst().getFormattedMessage()).contains("traceId=0123456789abcdef0123456789abcdef");
        assertThat(errors.getFirst().getThrowableProxy()).isNotNull();
        assertThat(meters.find(ApiProblems.METRIC_ERRORS).counters()).hasSize(1);
    }

    private static MockHttpServletRequest request() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test");
        request.setAttribute(TraceIds.REQUEST_ATTRIBUTE, "0123456789abcdef0123456789abcdef");
        return request;
    }
}
