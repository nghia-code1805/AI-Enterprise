package vn.mep.accounting.internal.posting;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import vn.mep.accounting.internal.gl.PeriodCloseCheck;
import vn.mep.platform.PlatformApi;

/**
 * Chặn khóa kỳ khi bộ hạch toán còn việc (ADR 0033, mục 2): sự kiện lỗi có ngày chứng từ trong kỳ (hoặc chưa đọc được ngày), và sự
 * kiện outbox thuộc loại bộ hạch toán nghe mà handler kế toán chưa xử lý (không xét ngày: ngày nằm trong nội dung).
 */
@Component
class PostingEventCloseCheck implements PeriodCloseCheck {

    private final PostingEventRepository events;
    private final ObjectProvider<PostingEventHandler> handlers;
    private final PlatformApi platform;

    PostingEventCloseCheck(
            PostingEventRepository events, ObjectProvider<PostingEventHandler> handlers, PlatformApi platform) {
        this.events = events;
        this.handlers = handlers;
        this.platform = platform;
    }

    @Override
    public Optional<String> pendingWork(LocalDate from, LocalDate to) {
        List<String> problems = new ArrayList<>();
        long errors = events.countErrorsBetween(from, to);
        if (errors > 0) {
            problems.add("còn " + errors + " sự kiện hạch toán lỗi");
        }
        Map<String, String> handlerByEventType = new LinkedHashMap<>();
        handlers.orderedStream().forEach(handler -> handlerByEventType.put(handler.eventType(), handler.name()));
        long unhandled = platform.unhandledEventCount(handlerByEventType);
        if (unhandled > 0) {
            problems.add("còn " + unhandled + " sự kiện chờ bộ hạch toán");
        }
        return problems.isEmpty() ? Optional.empty() : Optional.of(String.join(", ", problems));
    }
}
