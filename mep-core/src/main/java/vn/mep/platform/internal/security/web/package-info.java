/**
 * Điểm vào HTTP của phần bảo mật (ADR 0013): {@code GET /api/me} cho giao diện biết ai đang đăng nhập và có những quyền
 * nào. Controller ở đây chỉ đọc danh tính từ security context, không nhận tenant hay người dùng từ request.
 * <p>
 * Nội bộ module <b>Nền tảng</b>; module khác không truy cập gói này.
 */
@NullMarked
package vn.mep.platform.internal.security.web;

import org.jspecify.annotations.NullMarked;
