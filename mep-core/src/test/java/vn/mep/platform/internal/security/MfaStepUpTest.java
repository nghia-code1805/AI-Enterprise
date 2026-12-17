package vn.mep.platform.internal.security;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import vn.mep.platform.kernel.CurrentUser;

/**
 * Cổng {@code StepUp} cho code nghiệp vụ (ADR 0023, mục "Cập nhật 2026-12-17") phải cùng quyết định với bước kiểm của
 * {@code @PreAuthorize} ({@code MfaAuthorizationManagerFactoryTest}): người dùng chưa thỏa MFA nhận step-up, client dịch vụ
 * và kiểu xác thực lạ bị từ chối, worker và dev tắt MFA thì qua.
 */
class MfaStepUpTest {

    private static final UUID TENANT = UUID.fromString("0193a000-0000-7000-8000-00000000000a");
    private static final UUID USER = UUID.fromString("0193a000-0000-7000-8000-0000000000a1");

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private static void authenticateAs(Authentication authentication) {
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private static MepAuthenticationToken user(boolean mfa) {
        return new MepAuthenticationToken(new CurrentUser(USER, TENANT, "u", "U", Set.of()), mfa);
    }

    private static MfaStepUp enabled() {
        return new MfaStepUp(() -> true);
    }

    @Test
    void userWhoPassedMfaIsLetThrough() {
        authenticateAs(user(true));

        assertThatCode(enabled()::require).doesNotThrowAnyException();
    }

    @Test
    void userWhoHasNotPassedMfaGetsAStepUpChallenge() {
        authenticateAs(user(false));

        assertThatThrownBy(enabled()::require).isInstanceOf(MfaRequiredException.class);
    }

    @Test
    void serviceClientIsRefusedBecauseNobodyCanTypeTheCode() {
        authenticateAs(new MepAuthenticationToken(new ServiceClient("mep-integration", Set.of())));

        assertThatThrownBy(enabled()::require).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void workerPassesBecauseThereIsNoInteractiveLogin() {
        authenticateAs(new MepAuthenticationToken(new SystemActor("job", Set.of())));

        assertThatCode(enabled()::require).doesNotThrowAnyException();
    }

    @Test
    void missingOrUnknownAuthenticationFailsClosed() {
        assertThatThrownBy(enabled()::require).isInstanceOf(AccessDeniedException.class);

        authenticateAs(new TestingAuthenticationToken("someone", "secret"));
        assertThatThrownBy(enabled()::require).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void disabledMfaLetsEveryoneThrough() {
        MfaStepUp disabled = new MfaStepUp(() -> false);

        assertThatCode(disabled::require).doesNotThrowAnyException();
        authenticateAs(user(false));
        assertThatCode(disabled::require).doesNotThrowAnyException();
    }
}
