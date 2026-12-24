package vn.mep.platform.kernel;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Đặt trên trường của thực thể {@link AuditTrail} mà giá trị không được nằm trong nhật ký thay đổi (lương, giấy tờ cá nhân, số
 * tài khoản; ADR 0056): dòng {@code plt.audit_log} vẫn có tên thuộc tính, nhưng giá trị cũ và mới ghi thành {@code "***"}. Người đọc
 * nhật ký biết ai đổi trường nào, lúc nào, không biết đổi từ gì sang gì. Giá trị {@code null} ghi nguyên là {@code null}, nên vẫn
 * thấy được một trường vừa được khai hoặc vừa bị xóa trống.
 * <p>
 * Chỉ che trong nhật ký; quyền đọc và ẩn trường ở phản hồi là việc của service và controller. Chỉ có tác dụng với trường ánh xạ
 * trực tiếp của thực thể hoặc lớp cha của nó, không có tác dụng bên trong {@code @Embeddable}.
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface AuditRedacted {}
