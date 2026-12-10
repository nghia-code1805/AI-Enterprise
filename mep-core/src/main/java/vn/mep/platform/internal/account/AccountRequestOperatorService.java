package vn.mep.platform.internal.account;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import vn.mep.platform.internal.security.Operators;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Việc của đội vận hành ({@code mep-ops}) trên hàng đợi yêu cầu tài khoản của mọi tenant (ADR 0024): xem yêu cầu còn mở, nhận,
 * báo xong (kèm {@code sub} của tài khoản đã tạo ở Keycloak) hoặc từ chối. Người gọi phải là client dịch vụ giữ
 * {@code operator.account-request:read} hoặc {@code operator.account-request:process} khai ở {@code mep.security.service-clients};
 * các mã này không có trong {@code plt.permission}, và {@link Operators#requireOperator} kiểm thêm một lần principal là client dịch
 * vụ (lớp phòng thủ thứ hai). Credential ghi Keycloak chỉ ở {@code mep-ops}: lõi chỉ ghi nhận kết quả.
 * <p>
 * Không {@code @Transactional}: đứng ngoài mọi tenant, mỗi lời gọi hàm {@code SECURITY DEFINER} là một câu lệnh tự commit.
 */
@Service
public class AccountRequestOperatorService {

    /** Số yêu cầu tối đa mỗi lần liệt kê. */
    public static final int MAX_BATCH = 100;

    private final AccountRequestRegistry registry;

    AccountRequestOperatorService(AccountRequestRegistry registry) {
        this.registry = registry;
    }

    /** Yêu cầu còn mở theo thứ tự gửi; {@code status} chỉ nhận {@code PENDING} hoặc {@code CLAIMED}, trống thì cả hai. */
    @PreAuthorize("hasAuthority('operator.account-request:read')")
    public List<OpenAccountRequest> listOpen(@Nullable AccountRequestStatus status, int limit) {
        Operators.requireOperator();
        if (status != null && !status.isOpen()) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Hàng đợi chỉ có yêu cầu PENDING hoặc CLAIMED",
                    List.of(new FieldViolation("status", "Chỉ nhận PENDING hoặc CLAIMED")));
        }
        return registry.listOpen(status, Math.min(Math.max(limit, 1), MAX_BATCH));
    }

    /** Nhận một yêu cầu đang chờ. */
    @PreAuthorize("hasAuthority('operator.account-request:process')")
    public void claim(UUID id) {
        registry.claim(id, Operators.requireOperator());
    }

    /**
     * Báo đã xử lý xong yêu cầu mình đã nhận: tạo tài khoản ({@code keycloakSub} là {@code sub} của tài khoản mới, bắt buộc) hoặc
     * khóa tài khoản ({@code keycloakSub} để trống).
     */
    @PreAuthorize("hasAuthority('operator.account-request:process')")
    public void complete(UUID id, @Nullable UUID keycloakSub) {
        registry.complete(id, Operators.requireOperator(), keycloakSub);
    }

    /** Từ chối yêu cầu (chưa ai nhận, hoặc do chính bên này nhận) kèm lý do cho quản trị doanh nghiệp. */
    @PreAuthorize("hasAuthority('operator.account-request:process')")
    public void reject(UUID id, String reason) {
        registry.reject(id, Operators.requireOperator(), reason);
    }
}
