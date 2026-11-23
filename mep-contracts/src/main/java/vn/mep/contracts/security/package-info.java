/**
 * Hợp đồng về danh tính của phiên hiện tại giữa lõi và các client (giao diện web, integration-gateway): người đang
 * gọi là ai, thuộc tenant nào, được cấp những quyền nào ({@code GET /api/me}).
 * <p>
 * Chỉ chứa kiểu dữ liệu; việc xác thực và nạp quyền nằm ở lõi (ADR 0013).
 */
@NullMarked
package vn.mep.contracts.security;

import org.jspecify.annotations.NullMarked;
