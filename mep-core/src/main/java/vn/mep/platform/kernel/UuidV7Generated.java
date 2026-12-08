package vn.mep.platform.kernel;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.hibernate.annotations.IdGeneratorType;

/**
 * Khóa chính {@code uuid} v7 do Hibernate cấp lúc lưu ({@link UuidV7Generator}), <b>trừ khi thực thể đã mang sẵn id</b>:
 * lúc đó id được giữ nguyên. Dùng cho {@link BaseEntity}; chỗ cần giữ id từ bên ngoài là {@code plt.app_user}, có id bằng
 * claim {@code sub} của tài khoản Keycloak (ADR 0020). Thực thể khác không tự đặt id: để trống thì được cấp như mọi
 * thực thể.
 */
@IdGeneratorType(UuidV7Generator.class)
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.METHOD})
@Documented
public @interface UuidV7Generated {}
