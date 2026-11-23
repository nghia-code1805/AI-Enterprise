package vn.mep.platform.internal.web;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.ElementKind;
import jakarta.validation.Path;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Dựng thân lỗi {@code ProblemDetail} (RFC 9457) theo quy ước của ADR 0014 và ghi nó ra phản hồi. Mọi nơi trả lỗi của
 * lõi đi qua lớp này: advice của Spring MVC ({@code ApiExceptionHandler}), {@code /error} ({@code ApiErrorController})
 * và hai điểm từ chối của chuỗi bảo mật ({@code ProblemAuthenticationEntryPoint} cho 401,
 * {@code ProblemAccessDeniedHandler} cho 403). Filter nào cần trả lỗi thì ghi bằng {@link #write}, không ném ngoại
 * lệ: ngoại lệ thoát khỏi filter không qua advice nào, container chuyển nó sang {@code /error} và thành 500.
 * <p>
 * Thân lỗi có {@code type} = {@code urn:mep:problem:<code>}, {@code title} của mã, {@code status}, {@code detail} tiếng
 * Việt, {@code instance} = đường dẫn request (không kèm query; ở lần chuyển {@code /error} là đường dẫn gốc), cùng ba
 * member mở rộng {@code code}, {@code traceId} và {@code errors} (luôn có, rỗng khi không có lỗi theo field). Không bao
 * giờ chép tên lớp, stack, thông điệp gốc của ngoại lệ, tên ràng buộc database hay câu SQL vào thân lỗi.
 * <p>
 * {@link #fromException} là <b>bảng ánh xạ duy nhất</b> cho ngoại lệ không thuộc Spring MVC:
 * <table>
 *   <caption>Ngoại lệ → mã lỗi</caption>
 *   <tr><th>Ngoại lệ</th><th>Mã</th></tr>
 *   <tr><td>{@link BusinessException}</td><td>mã, {@code detail} và lỗi theo field của nó</td></tr>
 *   <tr><td>{@link OptimisticLockingFailureException}</td><td>{@code CONFLICT}</td></tr>
 *   <tr><td>{@link PessimisticLockingFailureException}, {@link QueryTimeoutException}</td><td>{@code BUSY}</td></tr>
 *   <tr><td>{@link DataIntegrityViolationException}</td><td>{@code DATA_INTEGRITY}</td></tr>
 *   <tr><td>{@link AccessDeniedException}</td><td>{@code FORBIDDEN}</td></tr>
 *   <tr><td>{@link AuthenticationException}</td><td>{@code UNAUTHENTICATED}</td></tr>
 *   <tr><td>{@link ConstraintViolationException}</td><td>{@code VALIDATION}, {@code errors[]} theo property path</td></tr>
 *   <tr><td>mọi ngoại lệ khác</td><td>{@code INTERNAL} 500, ghi log {@code ERROR} kèm {@code traceId} và stack</td></tr>
 * </table>
 * Ngoại lệ bị bọc trong {@link ServletException} (container và {@code DispatcherServlet} bọc lỗi chưa xử lý như vậy)
 * được gỡ theo chuỗi {@code getCause()} trước khi tra bảng.
 * <p>
 * Hai dòng {@link AccessDeniedException} và {@link AuthenticationException} phục vụ {@code /error}. Lỗi bảo mật ném từ
 * trong Spring MVC (như {@code @PreAuthorize} ở service) không đi qua advice mà tới chuỗi bảo mật, nơi hai lớp
 * {@code Problem...} ở trên dựng thân lỗi, để chỉ có một nơi tạo thân 401/403 và header {@code WWW-Authenticate} của
 * resource server còn nguyên.
 */
@Component
public class ApiProblems {

    private static final Logger log = LoggerFactory.getLogger(ApiProblems.class);

    private static final String TYPE_PREFIX = "urn:mep:problem:";

    /** Message của {@code errors[]} khi Bean Validation không trả câu nào (không xảy ra với ràng buộc chuẩn). */
    private static final String INVALID_VALUE = "không hợp lệ";

    private final JsonMapper jsonMapper;

    public ApiProblems(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    /** Thân lỗi với status của chính mã lỗi ({@link ErrorCode#httpStatus()}). */
    public ProblemDetail of(
            ErrorCode code, String detail, List<FieldViolation> violations, HttpServletRequest request) {
        return of(code, code.httpStatus(), detail, violations, request);
    }

    /**
     * Thân lỗi với status khác status danh nghĩa của mã: dùng cho mã dự phòng ({@code REQUEST_REJECTED} cho 4xx,
     * {@code INTERNAL} cho 5xx chưa có mã riêng) để {@code status} của thân lỗi là status thật của phản hồi.
     */
    public ProblemDetail of(
            ErrorCode code, int status, String detail, List<FieldViolation> violations, HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(status), detail);
        problem.setType(URI.create(TYPE_PREFIX + code.code()));
        problem.setTitle(code.title());
        problem.setInstance(instanceOf(request));
        problem.setProperty("code", code.code());
        problem.setProperty("traceId", TraceIds.current(request));
        problem.setProperty("errors", List.copyOf(violations));
        return problem;
    }

    /** Thân lỗi cho một ngoại lệ không thuộc Spring MVC, theo bảng ở Javadoc của lớp. */
    public ProblemDetail fromException(Throwable ex, HttpServletRequest request) {
        Throwable cause = unwrapServletException(ex);
        if (cause instanceof BusinessException business) {
            return of(business.errorCode(), business.detail(), business.violations(), request);
        }
        if (cause instanceof OptimisticLockingFailureException) {
            return withDefaultDetail(CommonErrorCode.CONFLICT, request);
        }
        if (cause instanceof PessimisticLockingFailureException || cause instanceof QueryTimeoutException) {
            log.warn(
                    "Hết thời gian chờ khóa hoặc câu lệnh, traceId={}: {}",
                    TraceIds.current(request),
                    cause.toString());
            return withDefaultDetail(CommonErrorCode.BUSY, request);
        }
        if (cause instanceof DataIntegrityViolationException) {
            // Thông điệp gốc có tên ràng buộc và giá trị vi phạm: chỉ ghi log, không đưa vào thân lỗi.
            log.warn("Vi phạm ràng buộc database, traceId={}: {}", TraceIds.current(request), cause.toString());
            return withDefaultDetail(CommonErrorCode.DATA_INTEGRITY, request);
        }
        if (cause instanceof AccessDeniedException) {
            return withDefaultDetail(CommonErrorCode.FORBIDDEN, request);
        }
        if (cause instanceof AuthenticationException) {
            return withDefaultDetail(CommonErrorCode.UNAUTHENTICATED, request);
        }
        if (cause instanceof ConstraintViolationException violations) {
            return validation(fieldViolations(violations.getConstraintViolations()), request);
        }
        return internalError(cause, CommonErrorCode.INTERNAL.httpStatus(), request);
    }

    /**
     * Mã cho một status HTTP chưa có ngoại lệ cụ thể: 401, 403, 404, 405, 406, 409, 413, 415, 428, 503 có mã riêng; 4xx
     * khác là {@code REQUEST_REJECTED}, 5xx khác là {@code INTERNAL}. Đi kèm {@link #of(ErrorCode, int, String, List,
     * HttpServletRequest)} để thân lỗi giữ status thật.
     */
    public static ErrorCode codeForStatus(int status) {
        return switch (status) {
            case 401 -> CommonErrorCode.UNAUTHENTICATED;
            case 403 -> CommonErrorCode.FORBIDDEN;
            case 404 -> CommonErrorCode.NOT_FOUND;
            case 405 -> CommonErrorCode.METHOD_NOT_ALLOWED;
            case 406 -> CommonErrorCode.NOT_ACCEPTABLE;
            case 409 -> CommonErrorCode.CONFLICT;
            case 413 -> CommonErrorCode.PAYLOAD_TOO_LARGE;
            case 415 -> CommonErrorCode.UNSUPPORTED_MEDIA_TYPE;
            case 428 -> CommonErrorCode.PRECONDITION_REQUIRED;
            case 503 -> CommonErrorCode.BUSY;
            default -> status >= 400 && status < 500 ? CommonErrorCode.REQUEST_REJECTED : CommonErrorCode.INTERNAL;
        };
    }

    /**
     * Ghi thân lỗi ra phản hồi: đặt status, {@code Content-Type: application/problem+json} và ghi JSON bằng
     * {@link JsonMapper} của Spring Boot (cùng cấu hình với Spring MVC). Filter, entry point và {@code /error} dùng hàm
     * này.
     * <p>
     * Phản hồi đã gửi đi một phần thì không còn đổi được status hay thân: chỉ ghi log WARN rồi bỏ qua. Chưa gửi thì xóa
     * bộ đệm thân trước khi ghi ({@code resetBuffer}), để chữ mà delegate hay code chạy trước đã ghi không đứng trước
     * JSON; header và status đã đặt (như {@code WWW-Authenticate} của resource server) được giữ, nên không dùng
     * {@code reset()}.
     */
    public void write(HttpServletResponse response, ProblemDetail problem) throws IOException {
        if (response.isCommitted()) {
            Map<String, Object> properties = problem.getProperties();
            log.warn(
                    "Phản hồi đã gửi đi, không ghi được thân lỗi {} (traceId={})",
                    properties == null ? null : properties.get("code"),
                    properties == null ? null : properties.get("traceId"));
            return;
        }
        response.resetBuffer();
        response.setStatus(problem.getStatus());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        jsonMapper.writeValue(response.getOutputStream(), problem);
    }

    /** Thân lỗi {@code VALIDATION}; {@code detail} nói số lỗi, chi tiết ở {@code errors[]}. */
    ProblemDetail validation(List<FieldViolation> violations, HttpServletRequest request) {
        String detail = violations.isEmpty()
                ? "Dữ liệu gửi lên không hợp lệ."
                : "Dữ liệu gửi lên có " + violations.size() + " lỗi, xem chi tiết ở từng ô.";
        return of(CommonErrorCode.VALIDATION, detail, violations, request);
    }

    /**
     * Thân lỗi {@code INTERNAL} cho lỗi không lường trước: ghi log {@code ERROR} kèm {@code traceId} và stack, thân lỗi
     * chỉ có câu chung và {@code traceId}. {@code status} là status thật (500, hoặc 5xx khác chưa có mã riêng).
     */
    ProblemDetail internalError(Throwable ex, int status, HttpServletRequest request) {
        String traceId = TraceIds.current(request);
        log.error(
                "Lỗi không lường trước khi xử lý {} {}, traceId={}",
                request.getMethod(),
                instanceOf(request),
                traceId,
                ex);
        return of(CommonErrorCode.INTERNAL, status, defaultDetail(CommonErrorCode.INTERNAL), List.of(), request);
    }

    /**
     * Thân lỗi với câu chung của mã ({@link #defaultDetail}). Công khai trong gói nội bộ của module để chuỗi bảo mật
     * ({@code vn.mep.platform.internal.security}) dựng thân 401/403 mà không chép lại câu tiếng Việt.
     */
    public ProblemDetail withDefaultDetail(ErrorCode code, HttpServletRequest request) {
        return of(code, defaultDetail(code), List.of(), request);
    }

    /**
     * Câu {@code detail} chung của một mã, dùng khi không có câu cụ thể hơn (lỗi của container, của Spring MVC, lỗi kỹ
     * thuật). Mã của module nghiệp vụ không có câu chung: dùng {@code title} của mã.
     */
    static String defaultDetail(ErrorCode code) {
        if (!(code instanceof CommonErrorCode common)) {
            return code.title();
        }
        return switch (common) {
            case VALIDATION -> "Dữ liệu gửi lên không hợp lệ.";
            case MALFORMED_BODY -> "Nội dung gửi lên không phải JSON hợp lệ hoặc không đọc được.";
            case INVALID_PARAMETER -> "Tham số của yêu cầu không hợp lệ.";
            case IDEMPOTENCY_KEY_INVALID ->
                "Thiếu header Idempotency-Key hoặc khóa không phải 1–128 ký tự chữ, số, dấu chấm, gạch dưới, hai chấm"
                        + " hoặc gạch ngang.";
            case REQUEST_REJECTED -> "Yêu cầu bị từ chối.";
            case UNAUTHENTICATED -> "Thiếu token, token không hợp lệ hoặc đã hết hạn. Hãy đăng nhập lại.";
            case FORBIDDEN -> "Bạn không có quyền thực hiện thao tác này.";
            case NOT_FOUND -> "Không tìm thấy dữ liệu hoặc đường dẫn được yêu cầu.";
            case METHOD_NOT_ALLOWED -> "Đường dẫn này không hỗ trợ phương thức HTTP đã gửi.";
            case NOT_ACCEPTABLE -> "Không trả được dữ liệu theo định dạng mà header Accept yêu cầu.";
            case CONFLICT -> "Dữ liệu đã bị người khác sửa. Hãy tải lại rồi thử lại.";
            case DATA_INTEGRITY ->
                "Dữ liệu vi phạm ràng buộc toàn vẹn (ví dụ trùng mã hoặc đang được dữ liệu khác tham chiếu).";
            case IDEMPOTENCY_IN_PROGRESS ->
                "Yêu cầu cùng khóa chống gửi trùng đang được xử lý. Hãy thử lại sau ít giây.";
            case PAYLOAD_TOO_LARGE -> "Nội dung gửi lên vượt quá giới hạn cho phép.";
            case UNSUPPORTED_MEDIA_TYPE -> "Kiểu nội dung (Content-Type) của yêu cầu không được hỗ trợ.";
            case IDEMPOTENCY_KEY_REUSED -> "Khóa chống gửi trùng này đã được dùng cho một yêu cầu có nội dung khác.";
            case PRECONDITION_REQUIRED -> "Thiếu header If-Match mang phiên bản dữ liệu đã đọc trước đó.";
            case INTERNAL -> "Đã xảy ra lỗi hệ thống. Hãy báo bộ phận hỗ trợ kèm mã traceId.";
            case BUSY -> "Hệ thống đang bận. Hãy thử lại sau ít phút.";
        };
    }

    /** Gỡ các lớp {@link ServletException} bọc ngoài theo chuỗi {@code getCause()}. */
    static Throwable unwrapServletException(Throwable ex) {
        Throwable current = ex;
        while (current instanceof ServletException && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    /**
     * Lỗi theo field từ {@code ConstraintViolationException}, sắp theo field để thứ tự ổn định. Đường dẫn tính từ trong
     * đối tượng được kiểm (như {@code errors[]} của lỗi kiểm tra ở web, ví dụ {@code lines[0].quantity}): với kiểm tra
     * phương thức, bỏ tên phương thức, và bỏ tên tham số khi tham số là một đối tượng có field vi phạm.
     */
    private static List<FieldViolation> fieldViolations(Set<ConstraintViolation<?>> violations) {
        List<FieldViolation> result = new ArrayList<>();
        for (ConstraintViolation<?> violation : violations) {
            String message = violation.getMessage();
            result.add(new FieldViolation(
                    fieldOf(violation.getPropertyPath()),
                    message == null || message.isBlank() ? INVALID_VALUE : message));
        }
        result.sort(Comparator.comparing(FieldViolation::field).thenComparing(FieldViolation::message));
        return result;
    }

    private static String fieldOf(Path path) {
        List<Path.Node> nodes = new ArrayList<>();
        for (Path.Node node : path) {
            ElementKind kind = node.getKind();
            if (kind != ElementKind.METHOD
                    && kind != ElementKind.CONSTRUCTOR
                    && kind != ElementKind.CROSS_PARAMETER
                    && kind != ElementKind.RETURN_VALUE) {
                nodes.add(node);
            }
        }
        if (nodes.size() > 1
                && nodes.get(0).getKind() == ElementKind.PARAMETER
                && nodes.get(1).getKind() == ElementKind.PROPERTY) {
            nodes = nodes.subList(1, nodes.size());
        }
        StringBuilder field = new StringBuilder();
        for (Path.Node node : nodes) {
            if (node.isInIterable()) {
                Object key = node.getIndex() != null ? node.getIndex() : node.getKey();
                field.append('[').append(key == null ? "" : key).append(']');
            }
            String name = node.getName();
            if (name != null && (node.getKind() == ElementKind.PROPERTY || node.getKind() == ElementKind.PARAMETER)) {
                if (!field.isEmpty()) {
                    field.append('.');
                }
                field.append(name);
            }
        }
        return field.toString();
    }

    /**
     * {@code instance} của thân lỗi: đường dẫn request không kèm query. Ở lần chuyển ERROR, {@code getRequestURI()} là
     * {@code /error}, nên lấy đường dẫn gốc mà container giữ ở attribute {@link RequestDispatcher#ERROR_REQUEST_URI}.
     */
    private static @Nullable URI instanceOf(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (request.getDispatcherType() == DispatcherType.ERROR
                && request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI) instanceof String original) {
            path = original;
        }
        try {
            return URI.create(path);
        } catch (IllegalArgumentException malformed) {
            try {
                // Đường dẫn có ký tự không hợp lệ trong URI: để java.net.URI tự mã hóa thay vì bỏ trống instance.
                return new URI(null, null, path, null);
            } catch (URISyntaxException unusable) {
                return null;
            }
        }
    }
}
