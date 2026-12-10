/**
 * Tài khoản người dùng của tenant (ADR 0024): hàng đợi yêu cầu {@code plt.account_request}. Quản trị doanh nghiệp gửi yêu cầu
 * tạo hoặc khóa tài khoản ({@code /api/account-requests}, từng người hoặc nhập CSV); đội vận hành ({@code mep-ops}, giữ credential
 * Keycloak) nhận, xử lý ({@code /api/operator/account-requests}, quyền {@code operator.account-request:*} của client dịch vụ, qua hàm
 * {@code SECURITY DEFINER}); job {@code account-provisioning} của worker tạo hồ sơ {@code plt.app_user} cho tài khoản đã tạo xong.
 * Lõi không giữ credential ghi Keycloak.
 * <p>
 * Nội bộ module <b>Nền tảng</b>; module khác không truy cập gói này.
 */
@NullMarked
package vn.mep.platform.internal.account;

import org.jspecify.annotations.NullMarked;
