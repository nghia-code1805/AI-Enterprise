package vn.mep.integration.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Bề mặt HTTP của gateway qua MockMvc, trên chuỗi bộ lọc thật của Spring Security: gateway chưa nhận request nghiệp vụ
 * nào nên chỉ health công khai (health check của hạ tầng), mọi đường dẫn khác bị từ chối. Gateway không cấu hình cơ chế
 * xác thực nào cho request đến, nên Spring Security trả 403 chứ không phải 401.
 */
@SpringBootTest
@AutoConfigureMockMvc
class GatewaySecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationContext context;

    /** Guard secret dev có mặt trong context thật (không bị cắt bởi khởi tạo lười hay quét bean). */
    @Test
    void startupGuardBeanIsPresent() {
        assertThat(context.getBeanNamesForType(GatewayStartupGuard.class)).hasSize(1);
    }

    /** Không có người dùng mặc định với mật khẩu sinh ngẫu nhiên (Spring Boot ghi nó ra log lúc khởi động). */
    @Test
    void noDefaultUserIsGenerated() {
        assertThat(context.getBeanNamesForType(UserDetailsService.class)).isEmpty();
    }

    @Test
    void actuatorHealthIsPublicAndOtherPathsAreDenied() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
        mockMvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
        mockMvc.perform(get("/anything")).andExpect(status().isForbidden());
        mockMvc.perform(post("/anything")).andExpect(status().isForbidden());
        // Actuator ngoài health (prometheus, info, env…) cũng đóng: khi cần scrape sẽ mở có chủ đích.
        mockMvc.perform(get("/actuator/prometheus")).andExpect(status().isForbidden());
        mockMvc.perform(get("/actuator/info")).andExpect(status().isForbidden());
        // Gateway không dùng đăng nhập authorization code nên không có endpoint OAuth2 login/redirect nào.
        mockMvc.perform(get("/oauth2/authorization/mep-core")).andExpect(status().isForbidden());
        mockMvc.perform(get("/login")).andExpect(status().isForbidden());
    }
}
