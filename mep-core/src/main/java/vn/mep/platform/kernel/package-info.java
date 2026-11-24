/**
 * Hạt nhân dùng chung của module <b>Nền tảng</b>, công khai cho mọi module khác qua named interface {@code kernel}
 * ({@code allowedDependencies = "platform :: kernel"}): chỉ chứa những kiểu nhỏ, ổn định mà mọi module cần,
 * hiện là {@link vn.mep.platform.kernel.TenantContext} (tenant và người dùng của phiên hiện tại),
 * {@link vn.mep.platform.kernel.BaseEntity} (khóa chính UUID v7, khóa lạc quan, nhật ký tạo/sửa),
 * {@link vn.mep.platform.kernel.TenantEntity} (thực thể thuộc một tenant), {@link vn.mep.platform.kernel.CurrentUser}
 * (người dùng đăng nhập của request và các quyền của họ), {@link vn.mep.platform.kernel.PermissionGrant}
 * (một quyền được cấp, kèm phạm vi đơn vị), xem ADR 0012 và ADR 0013, cùng bộ kiểu lỗi của API (ADR 0014):
 * {@link vn.mep.platform.kernel.ErrorCode} (mã lỗi ổn định, HTTP status, tiêu đề tiếng Việt),
 * {@link vn.mep.platform.kernel.CommonErrorCode} (mã lỗi chung của web, nhóm {@code API}),
 * {@link vn.mep.platform.kernel.FieldViolation} (lỗi gắn với một field) và
 * {@link vn.mep.platform.kernel.BusinessException} (ngoại lệ nghiệp vụ mà tầng web đổi thành {@code ProblemDetail}),
 * và bộ kiểu phân trang: {@link vn.mep.platform.kernel.PageQuery} + {@link vn.mep.platform.kernel.SortableBy} +
 * {@link vn.mep.platform.kernel.PageResult} (offset, sort theo danh sách cho phép) và
 * {@link vn.mep.platform.kernel.CursorQuery} + {@link vn.mep.platform.kernel.CursorPage} (keyset theo {@code id}),
 * {@link vn.mep.platform.kernel.ETags} ({@code ETag}/{@code If-Match} theo {@code version}),
 * {@link vn.mep.platform.kernel.Amounts} (nơi duy nhất làm tròn tiền và số lượng: {@code HALF_UP}, ADR 0015)
 * và {@link vn.mep.platform.kernel.AuditTrail} (đánh dấu thực thể được ghi nhật ký thay đổi cũ/mới vào
 * {@code plt.audit_log} trong cùng transaction, ADR 0017).
 * <p>
 * Khung chứng từ (ADR 0017): {@link vn.mep.platform.kernel.DocumentEntity} (lớp cha của mọi chứng từ: trạng thái, số
 * chứng từ, hạn lưu trữ, mã băm; đổi trạng thái chỉ qua {@code DocumentLifecycle} của {@code platform}),
 * {@link vn.mep.platform.kernel.DocumentStatus} (Nháp → Chờ duyệt → Đã duyệt → Đã ghi sổ và ma trận chuyển),
 * {@link vn.mep.platform.kernel.RetentionClass} (lớp lưu trữ {@code R5}/{@code R10}/{@code PERM} và cách tính hạn) và
 * {@link vn.mep.platform.kernel.DocumentErrorCode} (mã lỗi {@code MEP-PLT-*} của khung; đặt ở đây vì mọi chứng từ
 * ném chúng qua {@code DocumentEntity}).
 * <p>
 * Không đặt vào đây logic nghiệp vụ hay kiểu phụ thuộc vào {@code internal}; thứ gì cần ngoài tầm đó thì
 * đi qua {@code PlatformApi}.
 */
@NullMarked
@NamedInterface("kernel")
package vn.mep.platform.kernel;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
