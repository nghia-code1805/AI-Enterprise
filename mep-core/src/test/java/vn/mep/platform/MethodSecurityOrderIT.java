package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.USER_A;

import java.math.BigDecimal;
import java.util.UUID;
import net.ttddyy.dsproxy.QueryCountHolder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.SqlCounter;
import vn.mep.testsupport.TestPrincipals;
import vn.mep.testsupport.sample.SampleVoucher;
import vn.mep.testsupport.sample.SampleVoucherService;
import vn.mep.testsupport.security.WithMepUser;

/**
 * Thứ tự của hai lớp bọc quanh một phương thức service: {@code @PreAuthorize} (method security) phải chạy <b>trước</b>
 * {@code @Transactional} (ADR 0013, ADR 0011). Người thiếu quyền bị từ chối khi chưa có transaction nào mở, nên không lấy
 * kết nối từ pool và không gửi câu lệnh nào xuống database, kể cả câu {@code select set_config('app.tenant_id', …)} mà mỗi
 * transaction gửi lúc bắt đầu. Nếu thứ tự đảo (transaction mở trước rồi mới kiểm quyền), người không có quyền vẫn chiếm một
 * kết nối và chạm database trước khi bị từ chối: đây là test chống lỗi đó. Có kèm một ca đối chứng (người đủ quyền thì
 * transaction mở và có câu lệnh) để số 0 ở ca từ chối có nghĩa, không phải vì bộ đếm câu lệnh hỏng.
 * <p>
 * Dùng {@code SampleVoucherService.create}, phương thức mẫu có cả {@code @PreAuthorize} lẫn {@code @Transactional}. Mọi IT dùng
 * chung một database; ca đối chứng ghi một chứng từ nháp mã ngẫu nhiên vào tenant A, không đụng dữ liệu của test khác.
 */
@MepIntegrationTest
class MethodSecurityOrderIT {

    @Autowired
    SampleVoucherService service;

    @Test
    @WithMepUser
    void preAuthorizeRunsBeforeTransactionStarts() {
        SqlCounter.reset();

        assertThatThrownBy(() -> TenantContext.runAs(
                        TENANT_A, USER_A, () -> service.create(uniqueCode(), new BigDecimal("1000"))))
                .isInstanceOf(AccessDeniedException.class);

        // 0 câu lệnh: không có cả set_config của transaction (nên transaction chưa từng được mở).
        SqlCounter.assertTotalCount(0);
    }

    /**
     * Đối chứng: cùng lời gọi nhưng đủ quyền thì transaction mở và có câu lệnh, nên số 0 ở trên là do thứ tự, không do bộ đếm.
     * Dùng tenant ngẫu nhiên của riêng test (không dùng tenant A dùng chung với các IT khác trên cùng database), nên principal
     * dựng tại chỗ thay vì {@code @WithMepUser} (annotation chỉ nhận hằng).
     */
    @Test
    void grantedCallStartsTransactionAndTouchesDatabase() {
        UUID tenant = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(TestPrincipals.user(tenant, user, "tst.voucher:create"));
        SecurityContextHolder.setContext(context);
        try {
            SqlCounter.reset();

            SampleVoucher voucher =
                    TenantContext.callAs(tenant, user, () -> service.create(uniqueCode(), new BigDecimal("1000")));

            assertThat(voucher.getId()).isNotNull();
            assertThat(QueryCountHolder.getGrandTotal().getTotal()).isGreaterThanOrEqualTo(2);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static String uniqueCode() {
        return "MS-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
