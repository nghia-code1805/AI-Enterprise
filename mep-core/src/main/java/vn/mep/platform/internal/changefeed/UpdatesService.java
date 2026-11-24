package vn.mep.platform.internal.changefeed;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.CurrentUser;

/**
 * Trả lời "từ phiên bản {@code since} có gì mới" cho giao diện (ADR 0007, ADR 0017): đọc {@code plt.change_feed} của tenant
 * của người dùng đang đăng nhập, dưới RLS. Giao diện hỏi mỗi 15 giây và giữ {@code version} của lần trả lời trước.
 * <p>
 * <b>Chỉ người dùng đăng nhập</b> (không đòi quyền riêng: kết quả chỉ là id và loại đối tượng của chính tenant, xem dữ liệu
 * thật vẫn phải qua API có quyền); client dịch vụ không có tenant nên bị từ chối bằng {@link AccessDeniedException} (403).
 * <p>
 * Quy tắc, với {@code current = max(seq của tenant, mốc dọn của tenant)}:
 * <ul>
 *   <li>{@code since} rỗng (lần hỏi đầu): trả {@code version = current}, không có thay đổi;</li>
 *   <li>{@code since > current} (ở tương lai: máy chủ chưa từng cấp giá trị đó; khôi phục database về bản cũ chưa được phát hiện, xem ADR 0017) hoặc {@code since < mốc dọn của tenant} (thay đổi đã bị
 *       dọn, có thể đã sót): {@code reset = true}, {@code version = current}, không có thay đổi. Sau {@code reset} giao diện hỏi
 *       với {@code version} vừa nhận, nên mỗi lần dọn chỉ gây tối đa một {@code reset} cho mỗi người dùng;</li>
 *   <li>còn lại: tối đa {@code max-changes} thay đổi có {@code seq > since} theo thứ tự {@code seq}, gom theo topic;
 *       {@code hasMore} khi còn nhiều hơn; {@code version} là {@code seq} cuối cùng đã trả (hoặc {@code since} khi không có).</li>
 * </ul>
 * <b>Thứ tự đọc quan trọng:</b> đọc các dòng <i>trước</i>, mốc dọn <i>sau</i>. Hai câu lệnh READ COMMITTED có hai snapshot; nếu
 * đọc mốc trước thì một lần dọn commit giữa hai câu lệnh sẽ xóa dòng mà người đọc vẫn tưởng còn (mốc cũ, dòng đã mất, kết quả
 * rỗng sai). Đọc dòng trước rồi mốc sau: lần dọn commit sau câu lệnh đầu thì dòng đã đọc là đủ, commit trước thì mốc đọc sau đã
 * mới và {@code reset} loại bỏ kết quả.
 */
@Service
public class UpdatesService {

    private final ChangeFeedStore store;
    private final ChangeFeedProperties properties;

    UpdatesService(ChangeFeedStore store, ChangeFeedProperties properties) {
        this.store = store;
        this.properties = properties;
    }

    /** Như {@link #changesSince(Long, int)} với số thay đổi tối đa là {@code mep.change-feed.max-changes}. */
    @Transactional(readOnly = true)
    public UpdatesResult changesSince(@Nullable Long since) {
        return changesSince(since, properties.maxChanges());
    }

    /**
     * Thay đổi của tenant kể từ {@code since}, tối đa {@code limit} thay đổi (quy tắc ở Javadoc của lớp). Tách riêng khỏi hàm
     * dùng cấu hình để test kiểm {@code hasMore} với giới hạn nhỏ mà không đổi cấu hình của context dùng chung.
     *
     * @param since phiên bản của lần trả lời trước, hoặc {@code null} ở lần hỏi đầu (không âm)
     * @param limit số thay đổi tối đa trả về (từ 1)
     * @throws AccessDeniedException nếu chủ thể không phải người dùng đăng nhập (client dịch vụ, chưa xác thực)
     */
    @Transactional(readOnly = true)
    public UpdatesResult changesSince(@Nullable Long since, int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("limit phải từ 1, nhận " + limit);
        }
        if (since != null && since < 0) {
            throw new IllegalArgumentException("since không được âm, nhận " + since);
        }
        requireUser();
        if (since == null) {
            return new UpdatesResult(store.position().current(), false, false, Map.of());
        }
        List<ChangeFeedRow> rows = store.findAfter(since, limit + 1);
        ChangeFeedPosition position = store.position();
        if (since > position.current() || since < position.purgedThrough()) {
            return new UpdatesResult(position.current(), true, false, Map.of());
        }
        boolean hasMore = rows.size() > limit;
        List<ChangeFeedRow> page = hasMore ? rows.subList(0, limit) : rows;
        long version = page.isEmpty() ? since : page.getLast().seq();
        return new UpdatesResult(version, false, hasMore, groupByTopic(page));
    }

    /** Gom theo topic giữ thứ tự xuất hiện đầu tiên, bỏ id trùng trong một topic. */
    private static Map<String, List<UUID>> groupByTopic(List<ChangeFeedRow> rows) {
        Map<String, Set<UUID>> grouped = new LinkedHashMap<>();
        for (ChangeFeedRow row : rows) {
            grouped.computeIfAbsent(row.topic(), topic -> new LinkedHashSet<>()).add(row.entityId());
        }
        Map<String, List<UUID>> result = new LinkedHashMap<>();
        grouped.forEach((topic, ids) -> result.put(topic, new ArrayList<>(ids)));
        return result;
    }

    private static void requireUser() {
        if (CurrentUser.current().isEmpty()) {
            throw new AccessDeniedException("Chỉ người dùng đăng nhập được hỏi change feed");
        }
    }
}
