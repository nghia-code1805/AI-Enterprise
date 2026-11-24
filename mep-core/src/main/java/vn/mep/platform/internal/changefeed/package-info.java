/**
 * Change feed (ADR 0007, ADR 0017): {@code ChangeFeedStore} ghi thay đổi cùng transaction với chứng từ
 * ({@code PlatformApi.notifyChange}) và đọc theo phiên bản; {@code UpdatesService} trả "từ phiên bản X có gì mới" cho giao diện;
 * {@code ChangeFeedPurgeJob} dọn dòng quá hạn lưu. Phiên bản {@code seq} cấp lúc commit nên tăng đúng thứ tự commit trong một tenant.
 * <p>
 * Nội bộ module <b>Nền tảng</b>; module khác chỉ dùng {@code PlatformApi.notifyChange} ở gói gốc.
 */
@NullMarked
package vn.mep.platform.internal.changefeed;

import org.jspecify.annotations.NullMarked;
