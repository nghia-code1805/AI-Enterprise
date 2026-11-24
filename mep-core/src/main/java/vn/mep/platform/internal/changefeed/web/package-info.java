/**
 * Điểm vào HTTP của change feed (ADR 0007): {@code GET /api/updates?since=} cho giao diện hỏi mỗi 15 giây. Controller chỉ đọc
 * tham số và đổi kết quả của {@code UpdatesService} sang JSON; tenant lấy từ người dùng đã xác thực, không từ request.
 * <p>
 * Nội bộ module <b>Nền tảng</b>; module khác không truy cập gói này.
 */
@NullMarked
package vn.mep.platform.internal.changefeed.web;

import org.jspecify.annotations.NullMarked;
