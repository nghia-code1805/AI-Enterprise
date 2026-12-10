package vn.mep.platform.internal.account;

import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.internal.iam.AppUser;
import vn.mep.platform.internal.iam.AppUserRepository;

/**
 * Tạo hồ sơ {@code plt.app_user} cho tài khoản mà bên vận hành đã tạo xong ở Keycloak (ADR 0024): id hồ sơ là {@code sub} của
 * tài khoản. Chạy trong <b>một</b> transaction của tenant; chạy lại trên yêu cầu đã tạo hồ sơ không làm gì, và hồ sơ đã có sẵn
 * (cùng id) thì chỉ đánh dấu. Hồ sơ mới chưa có vai trò nào: quản trị doanh nghiệp giao vai trò sau ({@code POST /api/users/{id}/roles}).
 * <p>
 * Do job của worker gọi dưới {@code WorkerScope.callInTenant}, không có người dùng nên không {@code @PreAuthorize}; không có
 * endpoint nào gọi nó.
 */
@Service
public class AccountProvisioner {

    private final AccountRequestRepository requests;
    private final AppUserRepository users;
    private final Clock clock;

    AccountProvisioner(AccountRequestRepository requests, AppUserRepository users, Clock clock) {
        this.requests = requests;
        this.users = users;
        this.clock = clock;
    }

    /** @return {@code true} nếu lần này tạo hồ sơ (hoặc nhận ra hồ sơ đã có) và đánh dấu xong; {@code false} nếu không có việc */
    @Transactional
    public boolean provision(UUID requestId) {
        AccountRequest request = requests.findById(requestId).orElse(null);
        if (request == null
                || request.getProvisionedAt() != null
                || request.getRequestType() != AccountRequestType.CREATE_USER
                || request.getStatus() != AccountRequestStatus.DONE) {
            return false;
        }
        UUID sub = request.getKeycloakSub();
        String displayName = request.getDisplayName();
        if (sub == null || displayName == null) {
            throw new IllegalStateException(
                    "Yêu cầu " + requestId + " đã DONE nhưng thiếu keycloak_sub hoặc tên hiển thị");
        }
        if (!users.existsById(sub)) {
            users.saveAndFlush(new AppUser(sub, displayName));
        }
        request.markProvisioned(clock.instant());
        requests.saveAndFlush(request);
        return true;
    }
}
