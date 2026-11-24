package vn.mep.platform.internal.changefeed;

import java.util.UUID;

/**
 * Một dòng change feed đã commit: phiên bản, loại đối tượng và id đối tượng. Chỉ có id, không có dữ liệu nghiệp vụ.
 *
 * @param seq      phiên bản của dòng (tăng đúng thứ tự commit trong một tenant)
 * @param topic    loại đối tượng đã đổi, dạng {@code <module>.<bảng>}
 * @param entityId id của đối tượng đã đổi
 */
public record ChangeFeedRow(long seq, String topic, UUID entityId) {}
