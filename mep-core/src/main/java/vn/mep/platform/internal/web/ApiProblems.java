package vn.mep.platform.internal.web;

import io.micrometer.core.instrument.MeterRegistry;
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
import java.sql.SQLException;
import java.sql.SQLTransientException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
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
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Dựng thân lỗi {@code ProblemDetail} (RFC 9457) theo quy ước của ADR 0014 và ghi nó ra phản hồi. Mọi nơi trả lỗi của
 * lõi đi qua lớp này: advice của Spring MVC ({@code ApiExceptionHandler}), {@code /error} ({@code ApiErrorController})
 * và hai điểm từ chối của chuỗi bảo mật ({@code ProblemAuthenticationEntryPoint} cho 401,
 * {@code ProblemAccessDeniedHandler} cho 403). Filter nào cần trả lỗi thì ghi bằng {@link #write}, không ném ngoại
 * lệ: ngoại lệ thoát khỏi filter không qua advice nào, container chuyển nó sang {@code /error} và thành 500.
 * <p>
 * Mỗi thân lỗi dựng ra tăng bộ đếm {@value #METRIC_ERRORS}{@code {code, status}} ({@code mep_api_errors_total} ở
 * Prometheus) <b>một lần, ở {@code of(code, status, …)}</b>: mọi đường dựng thân lỗi (advice, {@code /error}, filter, entry
 * point bảo mật) đều đi qua hàm đó nên không đếm rải rác. {@code code} là mã {@code MEP-…} (tập hữu hạn), {@code status}
 * là status thật của phản hồi; không có đường dẫn, tenant hay người dùng trong nhãn.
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
 *   <tr><td>{@link OptimisticLockingFailureException} (dù nguyên nhân có SQLState nào)</td><td>{@code CONFLICT}</td></tr>
 *   <tr><td>{@link SQLException} có SQLState {@code MEP01}, {@code MEP02} hoặc {@code MEP04} (trigger chặn chứng từ của
 *       {@code plt}: xóa chứng từ không phải nháp, sửa chứng từ hoặc dòng của chứng từ đã ghi sổ, lùi trạng thái đã duyệt)</td>
 *       <td>{@code DOCUMENT_INVALID_STATE} (409, {@code MEP-PLT-DOCUMENT-INVALID-STATE}) với câu cố định, log {@code WARN}</td></tr>
 *   <tr><td>{@link PessimisticLockingFailureException}, {@link QueryTimeoutException},
 *       {@link CannotGetJdbcConnectionException}, {@link TransientDataAccessResourceException}</td>
 *       <td>{@code BUSY}, log {@code WARN}</td></tr>
 *   <tr><td>{@link CannotCreateTransactionException} có nguyên nhân là {@link SQLTransientException} (Hikari hết kết
 *       nối)</td><td>{@code BUSY}, log {@code WARN}</td></tr>
 *   <tr><td>{@link SQLException} có SQLState {@code 55P03} (lock_timeout), {@code 57014} (statement_timeout hoặc hủy),
 *       {@code 40001} (tuần tự hóa), {@code 40P01} (deadlock), {@code 53300} (quá nhiều kết nối) hoặc lớp {@code 08}
 *       (mất kết nối)</td><td>{@code BUSY}, log {@code WARN}</td></tr>
 *   <tr><td>{@link DataIntegrityViolationException}</td><td>{@code DATA_INTEGRITY}</td></tr>
 *   <tr><td>{@link AccessDeniedException}</td><td>{@code FORBIDDEN}</td></tr>
 *   <tr><td>{@link AuthenticationException}</td><td>{@code UNAUTHENTICATED}</td></tr>
 *   <tr><td>{@link ConstraintViolationException}</td><td>{@code VALIDATION}, {@code errors[]} theo property path</td></tr>
 *   <tr><td>không ngoại lệ nào trong chuỗi khớp</td><td>{@code INTERNAL} 500, ghi log {@code ERROR} kèm {@code traceId} và stack</td></tr>
 * </table>
 * Client ngắt kết nối giữa chừng không có dòng trong bảng này: {@code ApiExceptionHandler#isClientDisconnect} (chuỗi có
 * {@code ClientAbortException} hoặc {@code AsyncRequestNotUsableException}, và <b>không có</b> {@code TransactionException},
 * {@link SQLException}, {@code PersistenceException} hay {@code DataAccessException}) xử lý trước khi tới đây: không thân lỗi,
 * log {@code DEBUG}, không tăng {@value #METRIC_ERRORS}. Chuỗi có lỗi database thì không bao giờ là ngắt kết nối và đi qua bảng
 * (như 503 {@code BUSY} của lớp SQLState {@code 08}).
 * <p>
 * Bảng áp cho <b>cả chuỗi nguyên nhân</b>, đi từ ngoại lệ ngoài cùng vào trong ({@code getCause()}, có chặn vòng lặp):
 * ngoại lệ đầu tiên khớp một dòng bất kỳ thì thắng, nên lớp bọc ngoài không che lỗi bên trong ({@link ServletException}
 * mà container bọc lỗi chưa xử lý, {@code TransactionSystemException} bọc {@link ConstraintViolationException} của Bean
 * Validation lúc commit, {@code UncategorizedSQLException} bọc lỗi SQL…). Ngoại lệ ngoài thắng ngoại lệ trong: khóa
 * lạc quan bọc SQLState {@code 40001} vẫn là {@code CONFLICT}.
 * <p>
 * Hai dòng {@link AccessDeniedException} và {@link AuthenticationException} phục vụ {@code /error}. Lỗi bảo mật ném từ
 * trong Spring MVC (như {@code @PreAuthorize} ở service) không đi qua advice mà tới chuỗi bảo mật, nơi hai lớp
 * {@code Problem...} ở trên dựng thân lỗi, để chỉ có một nơi tạo thân 401/403 và header {@code WWW-Authenticate} của
 * resource server còn nguyên.
 */
@Component
public class ApiProblems {

    private static final Logger log = LoggerFactory.getLogger(ApiProblems.class);

    /** Tên Micrometer của bộ đếm lỗi API ({@code mep_api_errors_total} ở Prometheus). */
    public static final String METRIC_ERRORS = "mep.api.errors";

    private static final String TYPE_PREFIX = "urn:mep:problem:";

    /** Message của {@code errors[]} khi Bean Validation không trả câu nào (không xảy ra với ràng buộc chuẩn). */
    private static final String INVALID_VALUE = "không hợp lệ";

    /**
     * SQLState của lỗi tạm thời, thử lại sau được: {@code 55P03} lock_not_available (quá {@code lock_timeout}),
     * {@code 57014} query_canceled (quá {@code statement_timeout} hoặc bị hủy), {@code 40001} serialization_failure,
     * {@code 40P01} deadlock_detected, {@code 53300} too_many_connections.
     */
    private static final Set<String> BUSY_SQL_STATES = Set.of("55P03", "57014", "40001", "40P01", "53300");

    /**
     * SQLState riêng của các hàm trigger chặn chứng từ ở schema {@code plt} (xem {@code docs/db/quy-uoc.md}): {@code MEP01} xóa
     * chứng từ không phải nháp, {@code MEP02} sửa chứng từ hoặc dòng của chứng từ đã ghi sổ, {@code MEP04} lùi trạng thái đã duyệt.
     * {@code MEP03} (bảng chỉ thêm) không nằm đây: đó là lỗi lập trình, không phải trạng thái chứng từ mà người dùng sửa được.
     */
    private static final Set<String> DOCUMENT_GUARD_SQL_STATES = Set.of("MEP01", "MEP02", "MEP04");

    /**
     * Câu {@code detail} cố định của {@code DOCUMENT_INVALID_STATE} khi database chặn (công khai để test so bằng đúng câu này,
     * chứng minh lỗi đi qua ánh xạ SQLState chứ không phải {@code requireDraft}): thông điệp của trigger có tên bảng và id
     * dòng nên chỉ ghi log, không đưa vào thân lỗi.
     */
    public static final String DOCUMENT_GUARD_DETAIL =
            "Chứng từ không còn ở trạng thái Nháp nên không sửa, không xóa và"
                    + " không lùi trạng thái được. Hãy tải lại chứng từ: đang chờ duyệt thì trả về Nháp rồi mới sửa hoặc xóa;"
                    + " đã duyệt hoặc đã ghi sổ thì muốn hủy hoặc điều chỉnh phải lập chứng từ đảo.";

    /** Tiền tố SQLState của lớp 08 (connection_exception): mất hoặc không mở được kết nối. */
    private static final String CONNECTION_EXCEPTION_CLASS = "08";

    private final JsonMapper jsonMapper;
    private final MeterRegistry meters;

    public ApiProblems(JsonMapper jsonMapper, MeterRegistry meters) {
        this.jsonMapper = jsonMapper;
        this.meters = meters;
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
        meters.counter(METRIC_ERRORS, "code", code.code(), "status", String.valueOf(status))
                .increment();
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(status), detail);
        problem.setType(URI.create(TYPE_PREFIX + code.code()));
        problem.setTitle(code.title());
        problem.setInstance(instanceOf(request));
        problem.setProperty("code", code.code());
        problem.setProperty("traceId", TraceIds.current(request));
        problem.setProperty("errors", List.copyOf(violations));
        return problem;
    }

    /**
     * Thân lỗi cho một ngoại lệ không thuộc Spring MVC, theo bảng ở Javadoc của lớp: đi từ ngoại lệ ngoài cùng vào trong
     * theo chuỗi {@code getCause()} (có chặn vòng lặp), ánh xạ đầu tiên khớp thắng; chỉ khi không lớp nào khớp mới là
     * {@code INTERNAL}.
     */
    public ProblemDetail fromException(Throwable ex, HttpServletRequest request) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = ex; current != null && visited.add(current); current = current.getCause()) {
            ProblemDetail mapped = mapOne(current, request);
            if (mapped != null) {
                return mapped;
            }
        }
        return internalError(ex, CommonErrorCode.INTERNAL.httpStatus(), request);
    }

    /** Một dòng của bảng ánh xạ áp cho đúng một ngoại lệ (không xét nguyên nhân của nó), {@code null} khi không khớp. */
    private @Nullable ProblemDetail mapOne(Throwable ex, HttpServletRequest request) {
        if (ex instanceof BusinessException business) {
            return of(business.errorCode(), business.detail(), business.violations(), request);
        }
        // Khóa lạc quan đứng trước nhóm BUSY: dù nguyên nhân bên dưới mang SQLState 40001, người dùng cần tải lại dữ
        // liệu.
        if (ex instanceof OptimisticLockingFailureException) {
            return withDefaultDetail(CommonErrorCode.CONFLICT, request);
        }
        if (ex instanceof SQLException sql && isDocumentGuard(sql)) {
            // Trigger chặn chứng từ (MEP01, MEP02, MEP04): thông điệp gốc có tên bảng và id dòng, chỉ ghi log.
            log.warn("Database chặn thao tác trên chứng từ, traceId={}: {}", TraceIds.current(request), ex.toString());
            return of(DocumentErrorCode.DOCUMENT_INVALID_STATE, DOCUMENT_GUARD_DETAIL, List.of(), request);
        }
        if (isBusy(ex)) {
            // Lỗi hạ tầng có thể tự khỏi (hết chờ khóa, pool cạn, mất kết nối): WARN, không ERROR; thân lỗi không có
            // SQL.
            log.warn(
                    "Tài nguyên chưa sẵn sàng (khóa, kết nối hoặc thời gian chờ), traceId={}: {}",
                    TraceIds.current(request),
                    ex.toString());
            return withDefaultDetail(CommonErrorCode.BUSY, request);
        }
        if (ex instanceof DataIntegrityViolationException) {
            // Thông điệp gốc có tên ràng buộc và giá trị vi phạm: chỉ ghi log, không đưa vào thân lỗi.
            log.warn("Vi phạm ràng buộc database, traceId={}: {}", TraceIds.current(request), ex.toString());
            return withDefaultDetail(CommonErrorCode.DATA_INTEGRITY, request);
        }
        if (ex instanceof AccessDeniedException) {
            return withDefaultDetail(CommonErrorCode.FORBIDDEN, request);
        }
        if (ex instanceof AuthenticationException) {
            return withDefaultDetail(CommonErrorCode.UNAUTHENTICATED, request);
        }
        if (ex instanceof ConstraintViolationException violations) {
            return validation(fieldViolations(violations.getConstraintViolations()), request);
        }
        return null;
    }

    /**
     * {@link SQLException} do trigger chặn chứng từ ({@link #DOCUMENT_GUARD_SQL_STATES}). SQLState có thể {@code null} (ví dụ
     * {@code SQLTransientConnectionException} của Hikari không mang mã): {@code Set.of(...).contains(null)} ném
     * {@link NullPointerException}, mà bộ xử lý lỗi không được tự gây lỗi, nên kiểm {@code null} trước.
     */
    private static boolean isDocumentGuard(SQLException sql) {
        String state = sql.getSQLState();
        return state != null && DOCUMENT_GUARD_SQL_STATES.contains(state);
    }

    /**
     * Ngoại lệ báo tài nguyên chưa sẵn sàng, thử lại sau được: khóa hay câu lệnh quá hạn, không lấy được kết nối, hoặc
     * một {@link SQLException} có SQLState tạm thời ({@link #BUSY_SQL_STATES}, lớp {@code 08}). Các loại của Spring
     * (như {@link CannotGetJdbcConnectionException}) khớp theo kiểu; {@link CannotCreateTransactionException} chỉ khi
     * nguyên nhân là {@link SQLTransientException} (Hikari hết kết nối ném
     * {@code SQLTransientConnectionException} không có SQLState).
     */
    private static boolean isBusy(Throwable ex) {
        if (ex instanceof PessimisticLockingFailureException
                || ex instanceof QueryTimeoutException
                || ex instanceof CannotGetJdbcConnectionException
                || ex instanceof TransientDataAccessResourceException) {
            return true;
        }
        if (ex instanceof CannotCreateTransactionException) {
            return hasCauseOfType(ex, SQLTransientException.class);
        }
        if (ex instanceof SQLException sql) {
            String state = sql.getSQLState();
            return state != null && (BUSY_SQL_STATES.contains(state) || state.startsWith(CONNECTION_EXCEPTION_CLASS));
        }
        return false;
    }

    /** Có ngoại lệ kiểu {@code type} trong chuỗi nguyên nhân của {@code ex} (không tính chính {@code ex}); chặn vòng lặp. */
    private static boolean hasCauseOfType(Throwable ex, Class<? extends Throwable> type) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        visited.add(ex);
        for (Throwable cause = ex.getCause(); cause != null && visited.add(cause); cause = cause.getCause()) {
            if (type.isInstance(cause)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Mã cho một status HTTP chưa có ngoại lệ cụ thể: 401, 403, 404, 405, 406, 413, 415, 428, 503 có mã riêng; 4xx khác
     * là {@code REQUEST_REJECTED}, 5xx khác là {@code INTERNAL}. 409 chung (ví dụ {@code ResponseStatusException(409)}) là
     * {@code REQUEST_REJECTED} giữ status 409: {@code CONFLICT} chỉ dành cho khóa lạc quan và {@code If-Match} lệch, hai chỗ
     * đã ánh xạ tường minh. Đi kèm {@link #of(ErrorCode, int, String, List, HttpServletRequest)} để thân lỗi giữ status
     * thật.
     */
    public static ErrorCode codeForStatus(int status) {
        return switch (status) {
            case 401 -> CommonErrorCode.UNAUTHENTICATED;
            case 403 -> CommonErrorCode.FORBIDDEN;
            case 404 -> CommonErrorCode.NOT_FOUND;
            case 405 -> CommonErrorCode.METHOD_NOT_ALLOWED;
            case 406 -> CommonErrorCode.NOT_ACCEPTABLE;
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
