package vn.mep.testsupport.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.security.test.context.support.WithSecurityContext;

/**
 * Chạy test dưới một người dùng đã đăng nhập của lõi mà không cần token: security context chứa một
 * {@code MepAuthenticationToken} với {@code CurrentUser} dựng thẳng từ các thuộc tính dưới đây (không qua JWT và
 * không qua {@code PermissionResolver}). Với MockMvc, {@code TenantContextFilter} đặt {@code TenantContext} từ
 * principal này như với một request thật.
 * <p>
 * Giá trị mặc định là chuỗi của {@code TenantFixtures.TENANT_A} và {@code USER_A}: thuộc tính của annotation phải là
 * hằng nên không tham chiếu thẳng hai hằng đó được ({@code SecurityWebIT} giữ hai bên khớp nhau).
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Inherited
@WithSecurityContext(factory = WithMepUserSecurityContextFactory.class)
public @interface WithMepUser {

    /** {@code tenant_id} của người dùng. */
    String tenant() default "0193a000-0000-7000-8000-00000000000a";

    /** {@code sub} của người dùng. */
    String user() default "0193a000-0000-7000-8000-0000000000a1";

    String username() default "sales.a";

    /** Mã quyền được cấp, mỗi quyền áp cho toàn tenant. */
    String[] permissions() default {};
}
