package vn.mep.platform.internal.outbox;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import vn.mep.platform.OutboxHandler;

/**
 * Danh sách handler outbox của tiến trình worker (ADR 0017), dựng một lần lúc khởi động từ mọi bean
 * {@link OutboxHandler}. Sai quy ước thì <b>lõi không khởi động</b> thay vì lỗi âm thầm lúc xử lý sự kiện:
 * <ul>
 *   <li>tên handler khớp {@value #NAME_REGEX} và duy nhất trong toàn lõi (tên là khóa ghi nhận "đã xử lý" ở
 *       {@code plt.outbox_handled}; hai handler trùng tên sẽ nuốt lượt của nhau);</li>
 *   <li>loại sự kiện khớp {@code OutboxStore.EVENT_TYPE_PATTERN}, để không đăng ký một loại mà {@code publish} không bao
 *       giờ ghi được.</li>
 * </ul>
 * Không có handler nào cũng hợp lệ (sự kiện không ai nghe được đánh dấu xong).
 */
@Component
@Profile("worker")
class OutboxHandlerRegistry {

    private static final String NAME_REGEX = "^[a-z][a-z0-9-]{2,99}$";

    /** Dạng tên handler: chữ thường, số và gạch ngang, 3 đến 100 ký tự, bắt đầu bằng chữ cái. */
    static final Pattern NAME_PATTERN = Pattern.compile(NAME_REGEX);

    private final Map<String, List<OutboxHandler<?>>> byEventType;

    OutboxHandlerRegistry(List<OutboxHandler<?>> handlers) {
        Map<String, List<OutboxHandler<?>>> grouped = new HashMap<>();
        Set<String> names = new HashSet<>();
        for (OutboxHandler<?> handler : handlers) {
            String name = handler.name();
            String eventType = handler.eventType();
            if (name == null || !NAME_PATTERN.matcher(name).matches()) {
                throw new IllegalStateException("Tên handler outbox phải khớp " + NAME_REGEX + ": " + name + " ("
                        + handler.getClass().getName() + ")");
            }
            if (eventType == null
                    || !OutboxStore.EVENT_TYPE_PATTERN.matcher(eventType).matches()) {
                throw new IllegalStateException("Loại sự kiện của handler outbox " + name + " phải khớp "
                        + OutboxStore.EVENT_TYPE_PATTERN.pattern() + ": " + eventType);
            }
            if (!names.add(name)) {
                throw new IllegalStateException(
                        "Hai handler outbox cùng tên " + name + ": tên phải duy nhất trong toàn lõi");
            }
            grouped.computeIfAbsent(eventType, key -> new ArrayList<>()).add(handler);
        }
        Map<String, List<OutboxHandler<?>>> sorted = new HashMap<>();
        grouped.forEach((eventType, list) -> {
            list.sort(Comparator.comparing(OutboxHandler::name));
            sorted.put(eventType, List.copyOf(list));
        });
        this.byEventType = Map.copyOf(sorted);
    }

    /** Tên mọi handler đã đăng ký, sắp theo tên. */
    List<String> handlerNames() {
        return byEventType.values().stream()
                .flatMap(List::stream)
                .map(OutboxHandler::name)
                .sorted()
                .toList();
    }

    /** Handler của {@code eventType}, sắp theo tên; rỗng khi không handler nào đăng ký loại này. */
    List<OutboxHandler<?>> handlersFor(String eventType) {
        return byEventType.getOrDefault(eventType, List.of());
    }
}
