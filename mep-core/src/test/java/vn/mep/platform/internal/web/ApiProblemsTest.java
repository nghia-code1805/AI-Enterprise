package vn.mep.platform.internal.web;

import static org.assertj.core.api.Assertions.assertThat;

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
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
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
        problems = new ApiProblems(jsonMapper);
        validatorFactory = Validation.buildDefaultValidatorFactory();
    }

    @AfterAll
    static void closeValidatorFactory() {
        validatorFactory.close();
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
