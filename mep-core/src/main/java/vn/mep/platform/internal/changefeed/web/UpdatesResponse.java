package vn.mep.platform.internal.changefeed.web;

import java.util.List;

/**
 * Thân trả lời của {@code GET /api/updates} (ADR 0007).
 *
 * @param version phiên bản (chuỗi số thập phân; <b>giao diện giữ nguyên chuỗi này</b> và gửi lại ở {@code since}) cho lần hỏi
 *                sau. Là chuỗi để không mất chính xác khi phiên bản vượt 2^53 trong JavaScript
 * @param reset   {@code true} khi giao diện phải tải lại toàn bộ dữ liệu đang hiển thị rồi hỏi tiếp từ {@code version}
 *                (phiên bản gửi lên đã bị dọn hoặc không còn hợp lệ); khi đó {@code changes} rỗng
 * @param hasMore {@code true} khi còn thay đổi chưa trả hết: hỏi tiếp ngay từ {@code version}, không chờ 15 giây
 * @param changes các id đã đổi gom theo topic; rỗng khi không có gì mới
 */
public record UpdatesResponse(String version, boolean reset, boolean hasMore, List<TopicChanges> changes) {}
