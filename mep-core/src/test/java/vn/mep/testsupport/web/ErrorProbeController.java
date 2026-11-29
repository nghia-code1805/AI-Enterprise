package vn.mep.testsupport.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.io.IOException;
import java.math.BigDecimal;
import org.apache.catalina.connector.ClientAbortException;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;

/**
 * Endpoint thăm dò cho test xử lý lỗi của API: mỗi endpoint gây đúng một loại lỗi (dữ liệu sai, lỗi nghiệp vụ, khóa
 * lạc quan, hết thời gian chờ khóa, vi phạm ràng buộc, thiếu quyền, lỗi không lường, tham số sai) để test khẳng định
 * thân {@code ProblemDetail} tương ứng (ADR 0014). Thông điệp của các ngoại lệ cố ý chứa thứ không được lộ ra ngoài
 * (tên ràng buộc, "bí mật", "password"). Nạp bằng {@code @Import}.
 */
@TestComponent
@RestController
@Profile("api")
@RequestMapping("/api/test/errors")
public class ErrorProbeController {

    /** Body có kiểm tra dữ liệu; sai thì 400 {@code MEP-API-VALIDATION}, field lạ hay sai kiểu thì 400 MALFORMED-BODY. */
    @PostMapping("/validated")
    public ProbeRequest validated(@Valid @RequestBody ProbeRequest request) {
        return request;
    }

    @GetMapping("/business")
    public void business() {
        throw new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy chứng từ mẫu SD-404");
    }

    @GetMapping("/optimistic")
    public void optimistic() {
        throw new ObjectOptimisticLockingFailureException("SampleDocument", "0193a000-0000-7000-8000-000000000001");
    }

    @GetMapping("/lock-timeout")
    public void lockTimeout() {
        throw new CannotAcquireLockException("ERROR: canceling statement due to lock timeout; select … for update");
    }

    @GetMapping("/integrity")
    public void integrity() {
        throw new DataIntegrityViolationException(
                "duplicate key value violates unique constraint \"sample_document_code_uq\"");
    }

    @GetMapping("/denied")
    public void denied() {
        throw new AccessDeniedException("Access Denied");
    }

    /** Lỗi xác thực ném từ trong controller (như service đòi đăng nhập mà phiên không còn hợp lệ). */
    @GetMapping("/unauthenticated")
    public void unauthenticated() {
        throw new InsufficientAuthenticationException("Full authentication is required");
    }

    @GetMapping("/unexpected")
    public void unexpected() {
        throw new IllegalStateException("bí mật nội bộ password=xyz");
    }

    /** Client đóng kết nối giữa chừng (Tomcat ném {@code ClientAbortException} khi ghi phản hồi): không phải lỗi hệ thống. */
    @GetMapping("/client-abort")
    public void clientAbort() throws ClientAbortException {
        throw new ClientAbortException(new IOException("Broken pipe"));
    }

    /** Như {@link #clientAbort} nhưng ở {@code POST} (có {@code Idempotency-Key}): kiểm ngắt kết nối không để lại bản ghi phát lại. */
    @PostMapping("/client-abort")
    public void clientAbortOnPost() throws ClientAbortException {
        throw new ClientAbortException(new IOException("Broken pipe"));
    }

    @GetMapping("/typed")
    public int typed(@RequestParam int count) {
        return count;
    }

    @GetMapping("/required")
    public String required(@RequestParam String q) {
        return q;
    }

    /** Ràng buộc đặt thẳng trên tham số: Spring MVC kiểm bằng method validation ({@code HandlerMethodValidationException}). */
    @GetMapping("/bounded")
    public int bounded(@RequestParam @Min(1) int size) {
        return size;
    }

    /**
     * Body của {@code POST /validated}. Component có thể vắng trong JSON: {@code name} khai {@code @Nullable};
     * {@code amount} chỉ có {@code @NotNull} của Bean Validation vì Error Prone coi đó cũng là chú thích null và báo
     * xung đột nếu thêm {@code @Nullable}. Ràng buộc kiểm tra mới quyết định có hợp lệ hay không.
     */
    public record ProbeRequest(
            @NotBlank @Nullable String name,
            @NotNull @Digits(integer = 19, fraction = 0) BigDecimal amount) {}
}
