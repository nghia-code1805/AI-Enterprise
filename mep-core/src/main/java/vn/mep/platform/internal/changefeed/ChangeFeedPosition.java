package vn.mep.platform.internal.changefeed;

/**
 * Hai mốc của change feed đọc cùng một câu lệnh (cùng một snapshot).
 *
 * @param purgedThrough phiên bản lớn nhất đã dọn (mọi dòng {@code seq <= purgedThrough} đã bị xóa), dùng chung mọi tenant
 * @param current       phiên bản hiện tại của tenant: {@code max(seq của tenant, purgedThrough)}
 */
public record ChangeFeedPosition(long purgedThrough, long current) {}
