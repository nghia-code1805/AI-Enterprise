package vn.mep.platform.internal.changefeed;

/**
 * Hai mốc của change feed <b>của một tenant</b>, đọc cùng một câu lệnh (cùng một snapshot).
 *
 * @param purgedThrough mốc dọn của tenant ({@code plt.change_feed_horizon}, 0 khi chưa từng có dòng nào bị dọn): dòng của tenant
 *                      có {@code seq} lớn hơn mốc chưa từng bị dọn, nên người đọc có {@code since} nhỏ hơn mốc phải tải lại
 * @param current       phiên bản hiện tại của tenant: {@code max(seq của tenant, purgedThrough)}
 */
public record ChangeFeedPosition(long purgedThrough, long current) {}
