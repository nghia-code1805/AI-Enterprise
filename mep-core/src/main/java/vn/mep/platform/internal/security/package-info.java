/**
 * Xác thực và phân quyền của lõi (ADR 0013): kiểm JWT do Keycloak cấp, đổi claim thành principal của lõi
 * ({@code CurrentUser} hoặc {@code ServiceClient}), nạp quyền, và filter đặt {@code TenantContext} theo tenant trong
 * token cho cả request.
 * <p>
 * Đây là gói duy nhất ngoài job worker được mở phạm vi {@code TenantContext}
 * (quy tắc {@code TENANT_SCOPE_ONLY_IN_ENTRY_POINTS}): tenant của request chỉ đến từ claim của JWT đã kiểm chứng.
 * <p>
 * <b>Quy ước mô tả lỗi của token.</b> Mô tả lỗi mà bộ kiểm claim và bộ chuyển claim đặt vào token bị từ chối viết tiếng
 * Anh, ngắn và chỉ gồm ASCII: đây là ngoại lệ có chủ ý của quy ước "thông điệp lỗi bằng tiếng Việt", vì mô tả đi
 * nguyên vào tham số {@code error_description} của header {@code WWW-Authenticate}. RFC 6750 (mục 3) chỉ cho phép ký
 * tự {@code %x20-21 / %x23-5B / %x5D-7E} ở đó (không dấu nháy kép, không gạch chéo ngược), Tomcat thay ký tự ngoài
 * Latin-1 bằng dấu cách, và Spring Security âm thầm đổi mô tả vi phạm thành "Invalid token", làm mất lý do. Không đưa
 * giá trị claim hay nội dung token vào mô tả. Lý do bằng tiếng Việt ghi ở log; thân lỗi tiếng Việt đầy đủ
 * ({@code ProblemDetail}) do {@code ProblemAuthenticationEntryPoint} và {@code ProblemAccessDeniedHandler} ghi bên
 * cạnh header.
 * <p>
 * Nội bộ module <b>Nền tảng</b>; module khác không truy cập gói này.
 */
@NullMarked
package vn.mep.platform.internal.security;

import org.jspecify.annotations.NullMarked;
