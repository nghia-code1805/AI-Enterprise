package vn.mep.platform.internal.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.ServletException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Valid;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/**
 * {@link ApiProblems}: bảng ánh xạ duy nhất từ ngoại lệ không thuộc MVC sang {@code ProblemDetail} (ADR 0014), và
 * dạng JSON của thân lỗi khi ghi bằng {@link JsonMapper} thật mà Spring Boot dựng (cùng cấu hình với Spring MVC).
 */
class ApiProblemsTest {

    private static final String TRACE_ID = "0123456789abcdef0123456789abcdef";

    private static JsonMapper jsonMapper;
    private static ApiProblems problems;
    private static ValidatorFactory validatorFactory;

    @BeforeAll
    static void realJsonMapper() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
                .withUserConfiguration(JacksonConfiguration.class)
                .run(context -> jsonMapper = context.getBean(JsonMapper.class));
        problems = new ApiProblems(jsonMapper, new SimpleMeterRegistry());
        validatorFactory = Validation.buildDefaultValidatorFactory();
    }

    @AfterAll
    static void closeValidatorFactory() {
        validatorFactory.close();
    }

    /**
     * Một thân lỗi dựng ra tăng {@code mep.api.errors} đúng một lần, nhãn là mã và status thật (mã dự phòng giữ status
     * của phản hồi), dù đi đường {@code of} hay {@code fromException}.
     */
    @Test
    void everyProblemIsCountedOnceByCodeAndStatus() {
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        ApiProblems counting = new ApiProblems(jsonMapper, meters);

        counting.withDefaultDetail(CommonErrorCode.NOT_FOUND, request());
        counting.fromException(new OptimisticLockingFailureException("bí mật"), request());
        counting.of(CommonErrorCode.REQUEST_REJECTED, 409, "Từ chối", List.of(), request());
        counting.of(CommonErrorCode.REQUEST_REJECTED, 409, "Từ chối", List.of(), request());

        assertThat(count(meters, "MEP-API-NOT-FOUND", "404")).isEqualTo(1.0);
        assertThat(count(meters, "MEP-API-CONFLICT", "409")).isEqualTo(1.0);
        assertThat(count(meters, "MEP-API-REQUEST-REJECTED", "409")).isEqualTo(2.0);
        assertThat(meters.find(ApiProblems.METRIC_ERRORS).counters()).hasSize(3);
    }

    private static double count(SimpleMeterRegistry meters, String code, String status) {
        return meters.get(ApiProblems.METRIC_ERRORS)
                .tag("code", code)
                .tag("status", status)
                .counter()
                .count();
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @MethodSource("exceptionsAndCodes")
    void mapsExceptionsToCodes(Throwable exception, CommonErrorCode expected) {
        ProblemDetail problem = problems.fromException(exception, request());

        assertThat(problem.getStatus()).isEqualTo(expected.httpStatus());
        assertThat(problem.getTitle()).isEqualTo(expected.title());
        assertThat(problem.getProperties()).containsEntry("code", expected.code());
        // Thân lỗi không chép thông điệp gốc của ngoại lệ (có thể mang SQL, tên ràng buộc, dữ liệu nội bộ).
        assertThat(problem.getDetail()).isNotBlank().doesNotContain("bí mật");
    }

    static Stream<Arguments> exceptionsAndCodes() {
        return Stream.of(
                Arguments.of(
                        new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy chứng từ"),
                        CommonErrorCode.NOT_FOUND),
                Arguments.of(new OptimisticLockingFailureException("bí mật"), CommonErrorCode.CONFLICT),
                Arguments.of(
                        new ObjectOptimisticLockingFailureException("bí mật", new IllegalStateException()),
                        CommonErrorCode.CONFLICT),
                Arguments.of(new PessimisticLockingFailureException("bí mật"), CommonErrorCode.BUSY),
                Arguments.of(new CannotAcquireLockException("bí mật"), CommonErrorCode.BUSY),
                Arguments.of(new QueryTimeoutException("bí mật select * from sal.sales_order"), CommonErrorCode.BUSY),
                Arguments.of(
                        new DataIntegrityViolationException("bí mật constraint sample_document_code_uq"),
                        CommonErrorCode.DATA_INTEGRITY),
                Arguments.of(new AccessDeniedException("bí mật"), CommonErrorCode.FORBIDDEN),
                Arguments.of(new InsufficientAuthenticationException("bí mật"), CommonErrorCode.UNAUTHENTICATED),
                Arguments.of(new ConstraintViolationException("bí mật", Set.of()), CommonErrorCode.VALIDATION),
                Arguments.of(
                        new ServletException("bí mật", new OptimisticLockingFailureException("bí mật")),
                        CommonErrorCode.CONFLICT),
                Arguments.of(new IllegalStateException("bí mật password=xyz"), CommonErrorCode.INTERNAL),
                Arguments.of(new ServletException("bí mật"), CommonErrorCode.INTERNAL),
                Arguments.of(new StackOverflowError(), CommonErrorCode.INTERNAL));
    }

    /** Lỗi lấy kết nối của Hikari: {@code SQLTransientConnectionException} không mang SQLState. */
    private static SQLTransientConnectionException hikariTimeout() {
        return new SQLTransientConnectionException("HikariPool-1 - Connection is not available, request timed out");
    }

    private static UncategorizedSQLException uncategorized(String sqlState) {
        return new UncategorizedSQLException("bí mật", "select 1", new SQLException("bí mật", sqlState));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("busyExceptions")
    @ExtendWith(OutputCaptureExtension.class)
    void databaseUnavailableOrTimedOutIsBusyAndLoggedAsWarning(Throwable exception, CapturedOutput output) {
        ProblemDetail problem = problems.fromException(exception, request());

        assertThat(problem.getStatus()).isEqualTo(503);
        assertThat(problem.getProperties()).containsEntry("code", CommonErrorCode.BUSY.code());
        assertThat(problem.getDetail()).isEqualTo("Hệ thống đang bận. Hãy thử lại sau ít phút.");
        assertThat(problem.getProperties()).containsEntry("errors", List.of());
        // Lỗi hạ tầng có thể tự khỏi: ghi WARN kèm traceId, không ERROR.
        String log = output.getOut() + output.getErr();
        assertThat(log).contains("WARN").contains(TRACE_ID).doesNotContain("ERROR");
    }

    static Stream<Arguments> busyExceptions() {
        return Stream.of(
                Arguments.of(new CannotGetJdbcConnectionException("bí mật", hikariTimeout())),
                Arguments.of(new TransientDataAccessResourceException("bí mật select 1")),
                Arguments.of(new CannotCreateTransactionException("bí mật", hikariTimeout())),
                // Hibernate bọc lỗi lấy kết nối trước khi Spring bọc thành CannotCreateTransactionException:
                // SQLTransientException nằm sâu hơn một cấp nguyên nhân.
                Arguments.of(new CannotCreateTransactionException(
                        "bí mật", new IllegalStateException("bí mật", hikariTimeout()))),
                Arguments.of(new ServletException(
                        "bí mật", new CannotCreateTransactionException("bí mật", hikariTimeout()))),
                Arguments.of(new DataAccessResourceFailureException("bí mật", new SQLException("bí mật", "08006"))),
                Arguments.of(uncategorized("55P03")),
                Arguments.of(uncategorized("57014")),
                Arguments.of(uncategorized("40001")),
                Arguments.of(uncategorized("40P01")),
                Arguments.of(uncategorized("53300")),
                Arguments.of(uncategorized("08001")),
                // SQLException nằm sâu, dưới nhiều lớp bọc không có nghĩa.
                Arguments.of(new IllegalStateException(
                        "bí mật", new RuntimeException("bí mật", new SQLException("bí mật", "55P03")))));
    }

    /**
     * Trigger chặn chứng từ của {@code plt}: SQLState {@code MEP01} (xóa chứng từ không phải nháp), {@code MEP02} (sửa chứng từ
     * hay dòng của chứng từ đã ghi sổ) và {@code MEP04} (lùi trạng thái đã duyệt) ở bất kỳ đâu trong chuỗi nguyên nhân thành 409
     * {@code MEP-PLT-DOCUMENT-INVALID-STATE}. Thân lỗi chỉ có câu cố định: thông điệp của trigger có tên bảng và id dòng.
     */
    @ParameterizedTest(name = "SQLState {0} -> DOCUMENT_INVALID_STATE")
    @ValueSource(strings = {"MEP01", "MEP02", "MEP04"})
    void documentGuardSqlStatesAreInvalidState(String sqlState) {
        String leak = "Chứng từ tst.sample_voucher id=0193a000-0000-7000-8000-000000000001 bí mật";
        List<Throwable> shapes = List.of(
                new SQLException(leak, sqlState),
                new UncategorizedSQLException(leak, "delete from tst.sample_voucher", new SQLException(leak, sqlState)),
                new TransactionSystemException(
                        "Could not commit JPA transaction",
                        new RuntimeException(leak, new ServletException(leak, new SQLException(leak, sqlState)))));

        for (Throwable shape : shapes) {
            ProblemDetail problem = problems.fromException(shape, request());

            assertThat(problem.getStatus()).isEqualTo(409);
            assertThat(problem.getTitle()).isEqualTo(DocumentErrorCode.DOCUMENT_INVALID_STATE.title());
            assertThat(problem.getProperties())
                    .containsEntry("code", "MEP-PLT-DOCUMENT-INVALID-STATE")
                    .containsEntry("errors", List.of());
            assertThat(problem.getDetail())
                    .as("câu cố định, không chép thông điệp của trigger")
                    .isEqualTo(ApiProblems.DOCUMENT_GUARD_DETAIL)
                    .doesNotContain("tst.")
                    .doesNotContain("sample_voucher")
                    .doesNotContain("id=")
                    .doesNotContain("bí mật");
        }
    }

    /**
     * {@link SQLException} không có SQLState ở giữa chuỗi nguyên nhân không làm bộ xử lý lỗi ném {@code NullPointerException}
     * (tra {@code Set.of(...)} bằng {@code null} sẽ ném): không ánh xạ nào khớp thì là lỗi hệ thống như trước.
     */
    @Test
    void sqlExceptionWithoutSqlStateIsNotMistakenForADocumentGuard() {
        ProblemDetail problem = problems.fromException(
                new IllegalStateException("bí mật", new SQLException("bí mật không có SQLState")), request());

        assertThat(problem.getStatus()).isEqualTo(500);
        assertThat(problem.getProperties()).containsEntry("code", CommonErrorCode.INTERNAL.code());
    }

    /** {@code MEP03} (bảng chỉ thêm) là lỗi lập trình, không phải trạng thái chứng từ người dùng sửa được: vẫn là lỗi hệ thống. */
    @Test
    void appendOnlyViolationIsNotADocumentState() {
        ProblemDetail problem = problems.fromException(uncategorized("MEP03"), request());

        assertThat(problem.getStatus()).isEqualTo(500);
        assertThat(problem.getProperties()).containsEntry("code", CommonErrorCode.INTERNAL.code());
    }

    /** Chỉ các SQLState trong bảng mới là BUSY; lỗi SQL khác (ví dụ 23505 trùng khóa) không bị nuốt thành BUSY. */
    @ParameterizedTest(name = "SQLState {0} -> INTERNAL")
    @ValueSource(strings = {"23505", "42P01", "42501", "22001", "XX000"})
    void otherSqlStatesAreNotBusy(String sqlState) {
        ProblemDetail problem = problems.fromException(uncategorized(sqlState), request());

        assertThat(problem.getProperties()).containsEntry("code", CommonErrorCode.INTERNAL.code());
    }

    /** Không mở được transaction vì lý do khác (không phải lỗi tạm thời của JDBC) vẫn là lỗi hệ thống. */
    @Test
    void cannotCreateTransactionWithoutTransientCauseIsInternal() {
        ProblemDetail problem = problems.fromException(
                new CannotCreateTransactionException("bí mật", new IllegalStateException("bí mật")), request());

        assertThat(problem.getProperties()).containsEntry("code", CommonErrorCode.INTERNAL.code());
    }

    /** Khóa lạc quan luôn là CONFLICT, dù nguyên nhân bên dưới mang SQLState của lỗi tuần tự hóa (40001). */
    @Test
    void optimisticLockStaysConflictEvenWithSerializationSqlState() {
        OptimisticLockingFailureException conflict =
                new OptimisticLockingFailureException("bí mật", new SQLException("bí mật", "40001"));

        ProblemDetail direct = problems.fromException(conflict, request());
        ProblemDetail wrapped = problems.fromException(new TransactionSystemException("bí mật", conflict), request());

        assertThat(direct.getProperties()).containsEntry("code", CommonErrorCode.CONFLICT.code());
        assertThat(wrapped.getProperties()).containsEntry("code", CommonErrorCode.CONFLICT.code());
    }

    /**
     * Bean Validation của JPA nổ lúc flush hoặc commit nên Spring bọc nó trong {@code TransactionSystemException}: đi hết
     * chuỗi nguyên nhân thì ra 400 {@code VALIDATION} kèm {@code errors[]} thay vì 500.
     */
    @Test
    void constraintViolationInsideTransactionSystemExceptionIsValidation() {
        Set<ConstraintViolation<Order>> violations =
                validatorFactory.getValidator().validate(new Order(List.of(new Line(BigDecimal.ZERO))));
        TransactionSystemException wrapped = new TransactionSystemException(
                "Could not commit JPA transaction",
                new RuntimeException("Error while committing", new ConstraintViolationException(violations)));

        ProblemDetail problem = problems.fromException(wrapped, request());

        assertThat(problem.getStatus()).isEqualTo(400);
        assertThat(problem.getProperties()).containsEntry("code", CommonErrorCode.VALIDATION.code());
        assertThat(problem.getProperties())
                .containsEntry("errors", List.of(new FieldViolation("lines[0].quantity", "phải lớn hơn 0")));
    }

    /** Ánh xạ đầu tiên khớp từ ngoài vào trong thắng, cho mọi dòng của bảng, không chỉ lớp bọc {@code ServletException}. */
    @Test
    void firstMatchingMappingFromOutermostWins() {
        BusinessException business = new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy chứng từ");

        assertThat(problems.fromException(new IllegalStateException("bí mật", business), request())
                        .getProperties())
                .containsEntry("code", CommonErrorCode.NOT_FOUND.code());
        assertThat(problems.fromException(
                                new RuntimeException("bí mật", new DataIntegrityViolationException("bí mật")),
                                request())
                        .getProperties())
                .containsEntry("code", CommonErrorCode.DATA_INTEGRITY.code());
        // Lớp ngoài khớp trước lớp trong: DataIntegrity bọc SQLState 40001 vẫn là DATA_INTEGRITY.
        assertThat(problems.fromException(
                                new DataIntegrityViolationException("bí mật", new SQLException("bí mật", "40001")),
                                request())
                        .getProperties())
                .containsEntry("code", CommonErrorCode.DATA_INTEGRITY.code());
    }

    /** Chuỗi nguyên nhân có vòng (A gây ra B, B gây ra A) không làm treo vòng lặp: không ánh xạ nào khớp thì INTERNAL. */
    @Test
    void causeCycleDoesNotLoopForever() {
        RuntimeException first = new RuntimeException("bí mật 1");
        RuntimeException second = new RuntimeException("bí mật 2", first);
        first.initCause(second);

        ProblemDetail problem = problems.fromException(first, request());

        assertThat(problem.getProperties()).containsEntry("code", CommonErrorCode.INTERNAL.code());
    }

    @Test
    void businessExceptionKeepsItsDetailAndViolations() {
        FieldViolation violation = new FieldViolation("lines[0].quantity", "Số lượng phải lớn hơn 0");
        ProblemDetail problem = problems.fromException(
                new BusinessException(CommonErrorCode.VALIDATION, "Đơn hàng có 1 lỗi", List.of(violation)), request());

        assertThat(problem.getDetail()).isEqualTo("Đơn hàng có 1 lỗi");
        assertThat(problem.getProperties()).containsEntry("errors", List.of(violation));
    }

    @Test
    void optimisticLockDetailAsksToReload() {
        ProblemDetail problem = problems.fromException(new OptimisticLockingFailureException("x"), request());

        assertThat(problem.getDetail()).isEqualTo("Dữ liệu đã bị người khác sửa. Hãy tải lại rồi thử lại.");
    }

    /**
     * Đường dẫn field của {@code ConstraintViolationException} tính từ trong đối tượng được kiểm, như {@code errors[]}
     * của lỗi kiểm tra ở web: với kiểm tra phương thức (service gắn {@code @Validated}) bỏ tên phương thức và tên tham
     * số khi tham số là một đối tượng, giữ tên tham số khi chính tham số vi phạm.
     */
    @Test
    void constraintViolationsBecomeFieldErrorsFromPropertyPath() throws Exception {
        Validator validator = validatorFactory.getValidator();
        Order order = new Order(List.of(new Line(BigDecimal.ONE), new Line(BigDecimal.ZERO)));
        Method create = OrderService.class.getMethod("create", String.class, Order.class);

        Set<ConstraintViolation<Order>> beanViolations = validator.validate(order);
        Set<ConstraintViolation<OrderService>> methodViolations =
                validator.forExecutables().validateParameters(new OrderService(), create, new Object[] {null, order});

        assertThat(errorsOf(new ConstraintViolationException(beanViolations)))
                .containsExactly(new FieldViolation("lines[1].quantity", "phải lớn hơn 0"));
        assertThat(errorsOf(new ConstraintViolationException(methodViolations)))
                .containsExactlyInAnyOrder(
                        new FieldViolation("code", "không được để trống"),
                        new FieldViolation("lines[1].quantity", "phải lớn hơn 0"));
    }

    @SuppressWarnings("unchecked")
    private List<FieldViolation> errorsOf(ConstraintViolationException exception) {
        ProblemDetail problem = problems.fromException(exception, request());
        assertThat(problem.getProperties()).containsEntry("code", CommonErrorCode.VALIDATION.code());
        return (List<FieldViolation>) problem.getProperties().get("errors");
    }

    @Test
    void problemCarriesTypeCodeTraceIdInstanceAndErrors() {
        MockHttpServletRequest request = request();
        request.setQueryString("page=2&tenantId=khac");

        ProblemDetail problem = problems.of(CommonErrorCode.NOT_FOUND, "Không tìm thấy chứng từ", List.of(), request);
        JsonNode json = jsonMapper.readTree(jsonMapper.writeValueAsString(problem));

        assertThat(json.get("type").asString()).isEqualTo("urn:mep:problem:MEP-API-NOT-FOUND");
        assertThat(json.get("title").asString()).isEqualTo("Không tìm thấy");
        assertThat(json.get("status").asInt()).isEqualTo(404);
        assertThat(json.get("detail").asString()).isEqualTo("Không tìm thấy chứng từ");
        assertThat(json.get("instance").asString()).isEqualTo("/api/test/documents/42");
        assertThat(json.get("code").asString()).isEqualTo("MEP-API-NOT-FOUND");
        assertThat(json.get("traceId").asString()).isEqualTo(TRACE_ID);
        assertThat(json.get("errors").isArray()).isTrue();
        assertThat(json.get("errors")).isEmpty();
    }

    @Test
    void errorsAreWrittenAsFieldAndMessage() {
        ProblemDetail problem = problems.of(
                CommonErrorCode.VALIDATION,
                "Dữ liệu gửi lên có 1 lỗi, xem chi tiết ở từng ô.",
                List.of(new FieldViolation("lines[0].quantity", "phải lớn hơn 0")),
                request());

        JsonNode error = jsonMapper
                .readTree(jsonMapper.writeValueAsString(problem))
                .get("errors")
                .get(0);

        assertThat(error.get("field").asString()).isEqualTo("lines[0].quantity");
        assertThat(error.get("message").asString()).isEqualTo("phải lớn hơn 0");
    }

    @Test
    void writeSetsProblemJsonContentType() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        problems.write(response, problems.of(CommonErrorCode.CONFLICT, "Dữ liệu đã đổi", List.of(), request()));

        assertThat(response.getStatus()).isEqualTo(409);
        assertThat(MediaType.parseMediaType(response.getContentType())).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        JsonNode json = jsonMapper.readTree(response.getContentAsString(StandardCharsets.UTF_8));
        assertThat(json.get("code").asString()).isEqualTo("MEP-API-CONFLICT");
        assertThat(json.get("detail").asString()).isEqualTo("Dữ liệu đã đổi");
    }

    /**
     * Nội dung đã nằm trong bộ đệm (do delegate hay code chạy trước ghi) không được đứng trước JSON làm hỏng thân lỗi;
     * header đã đặt (như {@code WWW-Authenticate} của resource server) thì giữ nguyên.
     */
    @Test
    void writeDiscardsBufferedContentButKeepsHeaders() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.addHeader("WWW-Authenticate", "Bearer");
        response.getOutputStream().write("rác đã ghi trước".getBytes(StandardCharsets.UTF_8));

        problems.write(response, problems.of(CommonErrorCode.FORBIDDEN, "Không có quyền", List.of(), request()));

        JsonNode json = jsonMapper.readTree(response.getContentAsString(StandardCharsets.UTF_8));
        assertThat(json.get("code").asString()).isEqualTo("MEP-API-FORBIDDEN");
        assertThat(response.getHeader("WWW-Authenticate")).isEqualTo("Bearer");
    }

    /** Phản hồi đã gửi đi một phần thì không ghi thêm gì (status, nội dung giữ nguyên), chỉ ghi log. */
    @Test
    void writeLeavesCommittedResponseUntouched() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.getOutputStream().write("đã gửi".getBytes(StandardCharsets.UTF_8));
        response.flushBuffer();

        problems.write(response, problems.of(CommonErrorCode.CONFLICT, "Dữ liệu đã đổi", List.of(), request()));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo("đã gửi");
    }

    @Test
    void codeForStatusFallsBack() {
        ErrorCode teapot = ApiProblems.codeForStatus(418);
        ProblemDetail problem = problems.of(teapot, 418, "Yêu cầu bị từ chối.", List.of(), request());

        assertThat(teapot).isEqualTo(CommonErrorCode.REQUEST_REJECTED);
        assertThat(problem.getStatus()).isEqualTo(418);
        assertThat(problem.getProperties()).containsEntry("code", "MEP-API-REQUEST-REJECTED");
        assertThat(ApiProblems.codeForStatus(502)).isEqualTo(CommonErrorCode.INTERNAL);
        assertThat(ApiProblems.codeForStatus(503)).isEqualTo(CommonErrorCode.BUSY);
        assertThat(ApiProblems.codeForStatus(428)).isEqualTo(CommonErrorCode.PRECONDITION_REQUIRED);
        // 409 chung (ví dụ ResponseStatusException(409)) không phải xung đột phiên bản: CONFLICT chỉ dành cho khóa lạc
        // quan
        // và If-Match lệch, hai chỗ đó đã ánh xạ tường minh.
        assertThat(ApiProblems.codeForStatus(409)).isEqualTo(CommonErrorCode.REQUEST_REJECTED);
        assertThat(ApiProblems.codeForStatus(404)).isEqualTo(CommonErrorCode.NOT_FOUND);
    }

    @Test
    void traceIdComesFromTheRequestAttribute() {
        ProblemDetail problem = problems.of(CommonErrorCode.BUSY, "Thử lại sau", List.of(), request());

        assertThat(problem.getProperties()).containsEntry("traceId", TRACE_ID);
    }

    private static MockHttpServletRequest request() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test/documents/42");
        request.setAttribute(TraceIds.REQUEST_ATTRIBUTE, TRACE_ID);
        return request;
    }

    /** Đối tượng có danh sách lồng nhau, để kiểm đường dẫn field dạng {@code lines[1].quantity}. */
    record Order(@Valid List<Line> lines) {}

    record Line(@Positive BigDecimal quantity) {}

    /** Service mẫu cho kiểm tra phương thức: một tham số giá trị và một tham số đối tượng. */
    static class OrderService {

        public void create(@NotNull String code, @Valid Order order) {}
    }
}
