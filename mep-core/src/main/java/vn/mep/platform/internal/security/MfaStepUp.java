package vn.mep.platform.internal.security;

import java.util.function.BooleanSupplier;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import vn.mep.platform.kernel.StepUp;

/**
 * Cài đặt {@link StepUp}: cùng quyết định với {@link MfaAuthorizationManagerFactory} nhưng gọi từ code nghiệp vụ. Thất bại theo
 * hướng đóng: không có xác thực hoặc kiểu xác thực lạ thì từ chối.
 */
final class MfaStepUp implements StepUp {

    private final BooleanSupplier enabled;

    MfaStepUp(BooleanSupplier enabled) {
        this.enabled = enabled;
    }

    @Override
    public void require() {
        if (!enabled.getAsBoolean()) {
            return;
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof MepAuthenticationToken token)) {
            throw new AccessDeniedException("Thiếu xác thực hai lớp");
        }
        Object principal = token.getPrincipal();
        if (principal instanceof SystemActor) {
            return;
        }
        if (principal instanceof ServiceClient) {
            throw new AccessDeniedException("Client dịch vụ không dùng được chức năng cần xác thực hai lớp");
        }
        if (!token.mfaSatisfied()) {
            throw new MfaRequiredException();
        }
    }
}
