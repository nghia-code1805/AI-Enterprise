package vn.mep.platform.internal.changefeed;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Kết quả của một lần hỏi "từ phiên bản X có gì mới" (ADR 0007, ADR 0017).
 *
 * @param version phiên bản giao diện giữ cho lần hỏi sau: {@code seq} cuối cùng đã trả, hoặc {@code since} khi không có gì
 *                mới, hoặc phiên bản hiện tại khi {@code reset} hoặc lần hỏi đầu
 * @param reset   {@code true} khi {@code since} không còn dùng được (đã bị dọn hoặc ở tương lai): giao diện tải lại
 *                toàn bộ rồi hỏi tiếp từ {@code version}; khi đó {@code changes} rỗng
 * @param hasMore {@code true} khi còn thay đổi sau {@code version} mà chưa trả hết (vượt {@code mep.change-feed.max-changes}):
 *                giao diện hỏi tiếp ngay từ {@code version}
 * @param changes các id đã đổi gom theo topic, <b>giữ thứ tự</b> topic theo lần xuất hiện đầu tiên; id không trùng trong
 *                một topic
 */
public record UpdatesResult(long version, boolean reset, boolean hasMore, Map<String, List<UUID>> changes) {

    public UpdatesResult {
        Map<String, List<UUID>> copy = new LinkedHashMap<>();
        changes.forEach((topic, ids) -> copy.put(topic, List.copyOf(ids)));
        changes = Collections.unmodifiableMap(copy);
    }
}
