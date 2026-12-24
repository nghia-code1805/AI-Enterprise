package vn.mep.platform.kernel;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Đánh dấu thực thể JPA cần ghi <b>nhật ký thay đổi</b> (ai, lúc nào, từ đâu, giá trị cũ và mới; mục 9, ADR 0017): dữ liệu
 * chủ, chứng từ và quyền. Mỗi lần thực thể được thêm, sửa hoặc xóa qua JPA, một dòng {@code plt.audit_log} được ghi
 * <b>trong cùng transaction, trước khi commit, đúng một lần</b>: rollback thì không có dòng nào, ghi dòng nhật ký lỗi thì
 * commit thất bại (không bao giờ có thay đổi mà thiếu dấu vết).
 * <p>
 * Dùng: đặt lên từng lớp thực thể (không kế thừa sang lớp con) kế thừa {@link TenantEntity}; đặt lên lớp không có
 * {@code tenant_id} thì lõi từ chối khởi động. {@code entity_type} của dòng nhật ký là {@code <schema>.<bảng>} theo
 * {@code @Table} (phải khai {@code schema}).
 * <p>
 * Nội dung {@code changes} (JSON, khóa là tên thuộc tính Java): thêm thì {@code {"p":{"new":v}}}, sửa thì chỉ thuộc tính
 * đổi {@code {"p":{"old":a,"new":b}}}, xóa thì {@code {"p":{"old":v}}}. Không ghi {@code tenantId} (đã có cột
 * {@code tenant_id}), {@code version}, {@code createdAt}, {@code createdBy}, {@code updatedAt}, {@code updatedBy} và
 * collection; quan hệ {@code @ManyToOne} ghi id của thực thể đích; {@code BigDecimal} ghi thành chuỗi. Lần sửa mà chỉ đổi
 * các thuộc tính bị bỏ (ví dụ chỉ {@code updatedAt}) không ghi dòng nào. Lần sửa mà Hibernate không có trạng thái cũ (cập
 * nhật thực thể tách rời không nạp lại) làm flush thất bại thay vì ghi một dòng thiếu giá trị cũ.
 * <p>
 * <b>Không dùng collection sở hữu</b> ({@code @ElementCollection}, {@code @ManyToMany} phía sở hữu, {@code @OneToMany} với
 * {@code @JoinColumn}) trên lớp này: thay đổi của chúng chỉ làm Hibernate tăng {@code version} chứ không phải sửa một thuộc
 * tính, nên sẽ không để lại dòng nhật ký nào (ví dụ gán quyền cho vai trò). Lõi từ chối khởi động; hãy mô hình hóa liên kết
 * thành thực thể riêng gắn {@code @AuditTrail}, mỗi liên kết một dòng. Collection nghịch đảo ({@code mappedBy}) vẫn được
 * phép và bị bỏ qua.
 * <p>
 * <b>Giới hạn quan trọng:</b> nhật ký đi theo sự kiện của Hibernate nên chỉ thấy thay đổi qua JPA (persist, merge, xóa
 * thực thể, kể cả cascade). Câu JPQL {@code update}/{@code delete} hàng loạt, {@code JdbcClient} và SQL thuần <b>không</b>
 * được ghi: thực thể có {@code @AuditTrail} chỉ được sửa qua JPA. Đừng gắn lên thực thể có cột lớn (ví dụ {@code bytea}
 * nội dung file): giá trị cũ và mới được chép nguyên vào nhật ký. Trường mà người đọc nhật ký không được biết giá trị (lương, giấy
 * tờ cá nhân, số tài khoản nhân viên) thì gắn thêm {@link AuditRedacted}.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface AuditTrail {}
