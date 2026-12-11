package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.security.KeycloakBrowserLogin;
import vn.mep.testsupport.security.MepKeycloak;

/**
 * Đăng nhập hai lớp đầu–cuối với Keycloak thật (ADR 0023, mục 6): realm {@code mep} có luồng đăng nhập theo mức ({@code acr}
 * {@code mep-mfa} = mật khẩu + OTP), và lõi (profile {@code api} thật, MFA bật) đòi mức đó cho quyền {@code platform.role:create}.
 * Người dùng {@code admin.a} có OTP cấu hình sẵn ở realm. {@code max-age} đặt 2 phút để chứng minh bằng đồng hồ test rằng
 * token vẫn hợp lệ ({@code exp} 5 phút) nhưng {@code auth_time} đã quá hạn thì lõi đòi đăng nhập hai lớp lại.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
@TestPropertySource(
        properties = {
            // admin.a của tenant A; chỉ hai quyền: một cần MFA, một không.
            "mep.security.static-grants[0193a000-0000-7000-8000-0000000000a0]=platform.role:create,platform.role:read",
            "mep.security.mfa.max-age=2m"
        })
class KeycloakStepUpIT {

    private static final String OTP_SECRET = "mep-dev-otp-secret-admin-a";

    @Autowired
    MockMvc mvc;

    @Autowired
    MutableClock clock;

    @DynamicPropertySource
    static void keycloakIssuer(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", MepKeycloak::issuer);
    }

    /** Token của Keycloak mang giờ thật, nên đồng hồ của lõi phải về giờ thật (xem {@code KeycloakIT}). */
    @BeforeEach
    void useRealTime() {
        clock.setInstant(Clock.systemUTC().instant());
    }

    @Test
    void plainLoginCannotUseAMfaPermissionButStepUpCan() throws Exception {
        KeycloakBrowserLogin browser = new KeycloakBrowserLogin();

        KeycloakBrowserLogin.Result plain = browser.login("admin.a", null, OTP_SECRET);
        assertThat(plain.acr()).isNotEqualTo("mep-mfa");
        // Quyền không cần MFA dùng được với đăng nhập thường; quyền cần MFA ra 401 step-up đúng RFC 9470.
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/roles")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + plain.accessToken()))
                .andExpect(status().isOk());
        mvc.perform(createRole(plain))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("MEP-PLT-MFA-REQUIRED"))
                .andExpect(header().string(
                                HttpHeaders.WWW_AUTHENTICATE,
                                org.hamcrest.Matchers.containsString("acr_values=\"mep-mfa\"")))
                .andExpect(header().string(
                                HttpHeaders.WWW_AUTHENTICATE, org.hamcrest.Matchers.containsString("max_age=\"120\"")));

        // Step-up trên cùng phiên SSO: Keycloak chỉ hỏi OTP, token mới mang acr mep-mfa và auth_time mới.
        Thread.sleep(1500); // auth_time tính theo giây: đợi để khẳng định Keycloak cấp mốc mới
        KeycloakBrowserLogin.Result stepUp = browser.login("admin.a", "mep-mfa", OTP_SECRET);
        assertThat(stepUp.acr()).isEqualTo("mep-mfa");
        assertThat(stepUp.authTime()).isGreaterThan(plain.authTime());
        mvc.perform(createRole(stepUp)).andExpect(status().isCreated());

        // Token vẫn còn hạn (5 phút) nhưng lần đăng nhập gốc đã quá max-age (2 phút): lõi đòi đăng nhập hai lớp lại.
        clock.advance(Duration.ofMinutes(3));
        mvc.perform(createRole(stepUp))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("MEP-PLT-MFA-REQUIRED"));
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder createRole(
            KeycloakBrowserLogin.Result login) {
        return postJson(
                        "/api/roles",
                        "{\"name\":\"MFA-" + UUID.randomUUID().toString().substring(0, 8)
                                + "\",\"permissions\":[\"sales.order:read\"]}")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + login.accessToken());
    }
}
