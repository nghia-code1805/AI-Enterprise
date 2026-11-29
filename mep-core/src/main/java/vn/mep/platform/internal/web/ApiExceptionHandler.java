package vn.mep.platform.internal.web;

import jakarta.persistence.PersistenceException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.catalina.connector.ClientAbortException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.transaction.TransactionException;
import org.springframework.validation.Errors;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingPathVariableException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingRequestValueException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.exc.PropertyBindingException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Đổi mọi lỗi nổi lên từ controller thành thân {@code ProblemDetail} của ADR 0014. Ngoại lệ chuẩn của Spring MVC đi
 * qua các hook của {@link ResponseEntityExceptionHandler} rồi hội tụ ở {@link #handleExceptionInternal}; ngoại lệ còn
 * lại (lỗi nghiệp vụ, lỗi database, lỗi không lường) đi qua {@link ApiProblems#fromException}. Lỗi bảo mật
 * ({@link AccessDeniedException}, {@link AuthenticationException}) không xử lý ở đây mà đi tiếp tới chuỗi bảo mật.
 * <p>
 * Ánh xạ ngoại lệ của Spring MVC:
 * <table>
 *   <caption>Ngoại lệ MVC → mã lỗi</caption>
 *   <tr><th>Ngoại lệ</th><th>Mã</th></tr>
 *   <tr><td>{@code MethodArgumentNotValidException}, {@code HandlerMethodValidationException}</td>
 *       <td>{@code VALIDATION}, {@code errors[]} theo đường dẫn field ({@code lines[0].quantity}) hoặc tên tham số</td></tr>
 *   <tr><td>{@code HttpMessageNotReadableException}</td>
 *       <td>{@code MALFORMED_BODY}; field lạ → "Trường không được hỗ trợ", sai kiểu → "Sai kiểu dữ liệu", field lấy từ
 *       đường dẫn của lỗi Jackson; JSON sai cú pháp → câu chung, không chép thông điệp của parser</td></tr>
 *   <tr><td>thiếu hoặc sai kiểu tham số ({@code ServletRequestBindingException}, {@code TypeMismatchException},
 *       {@code MissingServletRequestPartException})</td><td>{@code INVALID_PARAMETER}, {@code errors[]} theo tên tham
 *       số</td></tr>
 *   <tr><td>{@code HttpRequestMethodNotSupportedException}</td><td>{@code METHOD_NOT_ALLOWED}, giữ header
 *       {@code Allow}</td></tr>
 *   <tr><td>{@code NoResourceFoundException}, {@code HttpMediaTypeNotAcceptableException},
 *       {@code HttpMediaTypeNotSupportedException}, {@code MaxUploadSizeExceededException} và mọi
 *       {@code ErrorResponseException} khác</td><td>{@link ApiProblems#codeForStatus} theo status của ngoại lệ
 *       ({@code NOT_FOUND}, {@code NOT_ACCEPTABLE}, {@code UNSUPPORTED_MEDIA_TYPE}, {@code PAYLOAD_TOO_LARGE}…)</td></tr>
 *   <tr><td>bất kỳ ngoại lệ MVC nào mang status 5xx (lỗi cấu hình phía server)</td><td>{@code INTERNAL}, ghi log
 *       {@code ERROR}; riêng 503 là {@code BUSY}</td></tr>
 * </table>
 * Không gắn profile, nên advice cũng có ở worker và lỗi nào đi qua Spring MVC của actuator (như 404, 405) cùng dạng
 * với api. Lỗi không qua Spring MVC thì không: dưới profile {@code worker} trang {@code /error} vẫn là
 * {@code BasicErrorController} của Spring Boot ({@code ApiErrorController} chỉ có ở api).
 */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final String UNSUPPORTED_FIELD = "Trường không được hỗ trợ";
    private static final String WRONG_TYPE = "Sai kiểu dữ liệu";
    private static final String MISSING_PARAMETER = "Thiếu tham số bắt buộc";
    private static final String INVALID_VALUE = "không hợp lệ";

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    private final ApiProblems problems;

    ApiExceptionHandler(ApiProblems problems) {
        this.problems = problems;
    }

    /**
     * Mọi ngoại lệ không thuộc Spring MVC: một bảng ánh xạ duy nhất ở {@link ApiProblems#fromException}. Phản hồi luôn
     * là {@code application/problem+json}, không phụ thuộc header {@code Accept} của client.
     * <p>
     * Hai ngoại lệ không xử lý ở đây mà ném lại nguyên bản: {@link AccessDeniedException} (như {@code @PreAuthorize} ở
     * service) và {@link AuthenticationException}. Chúng thoát khỏi Spring MVC tới {@code ExceptionTranslationFilter}
     * của chuỗi bảo mật, nơi {@code ProblemAccessDeniedHandler} và {@code ProblemAuthenticationEntryPoint} dựng thân
     * lỗi: chỉ một nơi tạo thân 401/403, header {@code WWW-Authenticate} của resource server được giữ cả với lỗi từ
     * service, và người gọi chưa đăng nhập nhận 401 chứ không phải 403.
     * <p>
     * Client ngắt kết nối giữa chừng ({@link #isClientDisconnect}) không phải lỗi hệ thống: không dựng thân lỗi (kết nối đã
     * chết), log {@code DEBUG} không stack, không tính vào {@code mep.api.errors}; trả {@code null} để Spring coi như đã xử
     * lý, sau khi đặt status 500 (khi phản hồi chưa gửi) để {@code IdempotencyFilter} rollback và không lưu bản ghi phát
     * lại rỗng. Lỗi phía database có trong chuỗi nguyên nhân luôn thắng và đi qua ánh xạ thường (503 {@code BUSY}…).
     * <p>
     * Phản hồi đã gửi đi một phần (như đang xuất dữ liệu) thì không còn ghi được thân lỗi: ghi log kèm {@code traceId}
     * và stack rồi trả {@code null} để Spring coi như đã xử lý.
     */
    @ExceptionHandler(Exception.class)
    @Nullable
    ResponseEntity<ProblemDetail> handleOther(Exception ex, HttpServletRequest request, HttpServletResponse response)
            throws Exception {
        Throwable cause = ApiProblems.unwrapServletException(ex);
        if (cause instanceof AccessDeniedException || cause instanceof AuthenticationException) {
            throw ex;
        }
        if (isClientDisconnect(ex)) {
            // Client đã đóng kết nối: không ai nhận thân lỗi, ghi vào kết nối chết chỉ thêm ngoại lệ. Không phải lỗi hệ
            // thống.
            log.debug(
                    "Client đã ngắt kết nối, bỏ qua phản hồi, traceId={}: {}",
                    TraceIds.current(request),
                    ex.toString());
            if (!response.isCommitted()) {
                // Status không phải 2xx để IdempotencyFilter rollback và không lưu bản ghi phát lại nào (mọi phương
                // thức);
                // setStatus chỉ đổi status trong bộ nhớ, không ghi gì ra kết nối.
                response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
            }
            return null;
        }
        if (response.isCommitted()) {
            log.warn("Phản hồi đã gửi đi, không ghi được thân lỗi, traceId={}", TraceIds.current(request), ex);
            return null;
        }
        ProblemDetail problem = problems.fromException(ex, request);
        return ResponseEntity.status(problem.getStatus())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    /**
     * Client ngắt kết nối khi đang nhận phản hồi: trong chuỗi nguyên nhân có {@code ClientAbortException} của Tomcat hoặc
     * {@link AsyncRequestNotUsableException} của Spring (phía ghi phản hồi), <b>và không có</b> {@link TransactionException},
     * {@link SQLException}, {@link PersistenceException} hay {@link DataAccessException}: lỗi nói chuyện với database
     * (mất kết nối, hết pool…) luôn đi qua ánh xạ thường của {@link ApiProblems} dù chuỗi có {@code EOFException} hay thông
     * điệp "Broken pipe" ở đáy. Cố ý không dùng {@code DisconnectedClientHelper.isClientDisconnectedException}: nó nhận mọi
     * {@code EOFException} và mọi nguyên nhân gốc có chữ "broken pipe"/"connection reset by peer", nên nuốt cả lỗi
     * database và lỗi hạ tầng khác (log DEBUG, phản hồi rỗng) thay vì 503 {@code MEP-API-BUSY}.
     */
    static boolean isClientDisconnect(Throwable ex) {
        boolean abort = false;
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = ex; current != null && visited.add(current); current = current.getCause()) {
            if (current instanceof TransactionException
                    || current instanceof SQLException
                    || current instanceof PersistenceException
                    || current instanceof DataAccessException) {
                return false;
            }
            if (current instanceof ClientAbortException || current instanceof AsyncRequestNotUsableException) {
                abort = true;
            }
        }
        return abort;
    }

    /**
     * Mọi hook của {@link ResponseEntityExceptionHandler} hội tụ ở đây: thay thân lỗi mặc định của Spring bằng thân lỗi
     * của MEP, giữ các header mà Spring đã chuẩn bị (như {@code Allow} của 405, {@code Accept} của 415).
     */
    @Override
    protected @Nullable ResponseEntity<Object> handleExceptionInternal(
            Exception ex, @Nullable Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        HttpServletRequest servletRequest = servletRequest(request);
        if (servletRequest == null) {
            return super.handleExceptionInternal(ex, body, headers, statusCode, request);
        }
        ProblemDetail problem = problemFor(ex, statusCode.value(), servletRequest);
        HttpHeaders responseHeaders = new HttpHeaders();
        responseHeaders.putAll(headers);
        responseHeaders.setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        // Lớp cha chỉ còn bỏ qua phản hồi đã gửi đi một phần và dựng ResponseEntity; thân lỗi đã có nên giữ nguyên.
        return super.handleExceptionInternal(
                ex, problem, responseHeaders, HttpStatusCode.valueOf(problem.getStatus()), request);
    }

    private ProblemDetail problemFor(Exception ex, int status, HttpServletRequest request) {
        if (status >= 500 && status != 503) {
            return problems.internalError(ex, status, request);
        }
        if (ex instanceof MethodArgumentNotValidException invalid) {
            return problems.validation(bindingViolations(invalid.getBindingResult(), ""), request);
        }
        if (ex instanceof HandlerMethodValidationException invalid) {
            return problems.validation(methodViolations(invalid), request);
        }
        if (ex instanceof HttpMessageNotReadableException unreadable) {
            return malformedBody(unreadable, request);
        }
        if (ex instanceof ServletRequestBindingException
                || ex instanceof TypeMismatchException
                || ex instanceof MissingServletRequestPartException) {
            return invalidParameter(ex, request);
        }
        if (ex instanceof HttpRequestMethodNotSupportedException unsupported) {
            return problems.of(
                    CommonErrorCode.METHOD_NOT_ALLOWED, methodNotAllowedDetail(unsupported), List.of(), request);
        }
        ErrorCode code = ApiProblems.codeForStatus(status);
        return problems.of(code, status, ApiProblems.defaultDetail(code), List.of(), request);
    }

    /**
     * Body không đọc được. Lỗi Jackson biết field (field lạ, sai kiểu) thì có {@code errors[]}; JSON sai cú pháp hay
     * thiếu body thì chỉ có câu chung: thông điệp của parser có tên lớp Java và đoạn dữ liệu gửi lên.
     */
    private ProblemDetail malformedBody(HttpMessageNotReadableException ex, HttpServletRequest request) {
        @Nullable JacksonException jackson = jacksonCause(ex);
        if (jackson instanceof PropertyBindingException unknown) {
            String field = jsonPath(unknown);
            return problems.of(
                    CommonErrorCode.MALFORMED_BODY,
                    "Nội dung gửi lên có trường không được hỗ trợ.",
                    List.of(new FieldViolation(field.isEmpty() ? unknown.getPropertyName() : field, UNSUPPORTED_FIELD)),
                    request);
        }
        if (jackson instanceof MismatchedInputException mismatched
                && !mismatched.getPath().isEmpty()) {
            return problems.of(
                    CommonErrorCode.MALFORMED_BODY,
                    "Nội dung gửi lên có giá trị sai kiểu dữ liệu.",
                    List.of(new FieldViolation(jsonPath(mismatched), WRONG_TYPE)),
                    request);
        }
        return problems.withDefaultDetail(CommonErrorCode.MALFORMED_BODY, request);
    }

    private ProblemDetail invalidParameter(Exception ex, HttpServletRequest request) {
        List<FieldViolation> violations = new ArrayList<>();
        String name = parameterName(ex);
        if (name != null) {
            String message = ex instanceof TypeMismatchException
                    ? WRONG_TYPE
                    : ex instanceof MissingRequestValueException || ex instanceof MissingServletRequestPartException
                            ? MISSING_PARAMETER
                            : INVALID_VALUE;
            violations.add(new FieldViolation(name, message));
        }
        return problems.of(
                CommonErrorCode.INVALID_PARAMETER,
                "Yêu cầu thiếu tham số bắt buộc hoặc có tham số sai dạng.",
                violations,
                request);
    }

    private static @Nullable String parameterName(Exception ex) {
        if (ex instanceof MissingServletRequestParameterException missing) {
            return missing.getParameterName();
        }
        if (ex instanceof MissingRequestHeaderException missing) {
            return missing.getHeaderName();
        }
        if (ex instanceof MissingPathVariableException missing) {
            return missing.getVariableName();
        }
        if (ex instanceof MissingServletRequestPartException missing) {
            return missing.getRequestPartName();
        }
        if (ex instanceof MethodArgumentTypeMismatchException mismatch) {
            return mismatch.getName();
        }
        if (ex instanceof TypeMismatchException mismatch) {
            return mismatch.getPropertyName();
        }
        return null;
    }

    private static String methodNotAllowedDetail(HttpRequestMethodNotSupportedException ex) {
        Set<HttpMethod> supported = ex.getSupportedHttpMethods();
        if (supported == null || supported.isEmpty()) {
            return ApiProblems.defaultDetail(CommonErrorCode.METHOD_NOT_ALLOWED);
        }
        String methods = supported.stream().map(HttpMethod::name).sorted().collect(Collectors.joining(", "));
        return "Đường dẫn này không hỗ trợ phương thức HTTP đã gửi; phương thức được hỗ trợ: " + methods + ".";
    }

    /** Lỗi theo field của một {@code @Valid @RequestBody} (hoặc đối tượng binding), field tiền tố {@code prefix}. */
    private static List<FieldViolation> bindingViolations(Errors result, String prefix) {
        List<FieldViolation> violations = new ArrayList<>();
        for (FieldError error : result.getFieldErrors()) {
            // Lỗi binding (sai kiểu khi gán vào field) mang thông điệp tiếng Anh có tên lớp của Spring: thay câu chung.
            String message = error.isBindingFailure() ? WRONG_TYPE : messageOf(error);
            violations.add(new FieldViolation(join(prefix, error.getField()), message));
        }
        for (ObjectError error : result.getGlobalErrors()) {
            violations.add(new FieldViolation(prefix, messageOf(error)));
        }
        return violations;
    }

    /**
     * Lỗi của method validation: ràng buộc trên chính tham số ({@code @RequestParam @Min(1) int size}) cho field là tên
     * tham số; ràng buộc bên trong một đối tượng ({@code @Valid @RequestBody}) cho field theo đường dẫn trong đối tượng.
     */
    private static List<FieldViolation> methodViolations(HandlerMethodValidationException ex) {
        List<FieldViolation> violations = new ArrayList<>();
        for (ParameterValidationResult result : ex.getParameterValidationResults()) {
            String container = containerSuffix(result);
            if (result instanceof ParameterErrors errors) {
                violations.addAll(bindingViolations(errors, container));
                continue;
            }
            String field = parameterName(result.getMethodParameter()) + container;
            for (MessageSourceResolvable error : result.getResolvableErrors()) {
                violations.add(new FieldViolation(field, messageOf(error)));
            }
        }
        for (MessageSourceResolvable error : ex.getCrossParameterValidationResults()) {
            violations.add(new FieldViolation("", messageOf(error)));
        }
        return violations;
    }

    private static String containerSuffix(ParameterValidationResult result) {
        if (result.getContainerIndex() != null) {
            return "[" + result.getContainerIndex() + "]";
        }
        if (result.getContainerKey() != null) {
            return "[" + result.getContainerKey() + "]";
        }
        return "";
    }

    /** Tên tham số như client gửi: tên khai trong {@code @RequestParam}/{@code @PathVariable}/{@code @RequestHeader}. */
    private static String parameterName(MethodParameter parameter) {
        RequestParam param = parameter.getParameterAnnotation(RequestParam.class);
        if (param != null) {
            return firstNonEmpty(param.name(), param.value(), parameter);
        }
        PathVariable variable = parameter.getParameterAnnotation(PathVariable.class);
        if (variable != null) {
            return firstNonEmpty(variable.name(), variable.value(), parameter);
        }
        RequestHeader header = parameter.getParameterAnnotation(RequestHeader.class);
        if (header != null) {
            return firstNonEmpty(header.name(), header.value(), parameter);
        }
        return firstNonEmpty("", "", parameter);
    }

    private static String firstNonEmpty(String name, String value, MethodParameter parameter) {
        if (!name.isEmpty()) {
            return name;
        }
        if (!value.isEmpty()) {
            return value;
        }
        String discovered = parameter.getParameterName();
        return discovered != null ? discovered : "";
    }

    private static String join(String prefix, String field) {
        if (prefix.isEmpty()) {
            return field;
        }
        return field.isEmpty() ? prefix : prefix + "." + field;
    }

    private static String messageOf(MessageSourceResolvable error) {
        String message = error.getDefaultMessage();
        return message == null || message.isBlank() ? INVALID_VALUE : message;
    }

    /** Lỗi Jackson đầu tiên trong chuỗi nguyên nhân, hoặc {@code null} khi body hỏng không do Jackson (thiếu body). */
    private static @Nullable JacksonException jacksonCause(Throwable ex) {
        Throwable current = ex.getCause();
        while (current != null) {
            if (current instanceof JacksonException jackson) {
                return jackson;
            }
            current = current.getCause();
        }
        return null;
    }

    /** Đường dẫn field trong JSON theo lỗi Jackson, dạng {@code lines[0].quantity}. */
    private static String jsonPath(JacksonException ex) {
        StringBuilder path = new StringBuilder();
        for (JacksonException.Reference reference : ex.getPath()) {
            String name = reference.getPropertyName();
            if (name != null) {
                if (!path.isEmpty()) {
                    path.append('.');
                }
                path.append(name);
            } else if (reference.getIndex() >= 0) {
                path.append('[').append(reference.getIndex()).append(']');
            }
        }
        return path.toString();
    }

    private static @Nullable HttpServletRequest servletRequest(WebRequest request) {
        return request instanceof NativeWebRequest nativeRequest
                ? nativeRequest.getNativeRequest(HttpServletRequest.class)
                : null;
    }
}
