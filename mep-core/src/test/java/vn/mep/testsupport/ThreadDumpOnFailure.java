package vn.mep.testsupport;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.TestExecutionExceptionHandler;

/**
 * Khi một test đỏ, đính kèm (vào {@link Throwable#addSuppressed}) danh sách luồng đang sống mà có thể là thủ phạm của một
 * lỗi chập chờn: luồng của scheduler Spring (tên bắt đầu bằng {@code mep-job-} hoặc {@code scheduling-}, nghĩa là một
 * context còn bật {@code @EnableScheduling}) và luồng đang chạy code của {@code vn.mep} ngoài luồng test. Không đổi kết quả test và không
 * làm test nào đỏ thêm; chỉ thêm thông tin vào báo cáo lỗi.
 * <p>
 * Dùng cho test chia sẻ database với context khác (như {@code OutboxStoreIT}: một {@code OutboxProcessor} của context khác
 * đặt sự kiện của test sang {@code DONE} giữa hai câu khẳng định, lỗi chỉ hiện ở CI). Báo cáo cho biết có context nào còn
 * lịch chạy và luồng nào đang ở đâu, để lần chập chờn sau tự chỉ ra thủ phạm thay vì phải đoán từ code.
 */
public final class ThreadDumpOnFailure implements TestExecutionExceptionHandler {

    /**
     * Tiền tố tên luồng của scheduler: {@code mep-job-} là giá trị của profile {@code worker}
     * ({@code spring.task.scheduling.thread-name-prefix} ở {@code application-worker.yml}), {@code scheduling-} là mặc định
     * của Spring Boot khi không đặt.
     */
    static final List<String> SCHEDULER_THREAD_PREFIXES = List.of("mep-job-", "scheduling-");

    /** Số khung ngăn xếp tối đa in cho mỗi luồng. */
    private static final int MAX_FRAMES = 12;

    @Override
    public void handleTestExecutionException(ExtensionContext context, Throwable failure) throws Throwable {
        failure.addSuppressed(new IllegalStateException(describeSuspiciousThreads(Thread.currentThread())));
        throw failure;
    }

    /** Mô tả các luồng đáng ngờ (không kể {@code current}), kèm thời điểm và tổng số luồng. */
    static String describeSuspiciousThreads(Thread current) {
        Map<Thread, StackTraceElement[]> all = Thread.getAllStackTraces();
        String suspicious = all.entrySet().stream()
                .filter(entry -> entry.getKey() != current)
                .filter(entry -> isSuspicious(entry.getKey(), entry.getValue()))
                .map(entry -> describe(entry.getKey(), entry.getValue()))
                .sorted()
                .collect(Collectors.joining("\n"));
        return "Luồng đáng ngờ lúc test đỏ (" + Instant.now() + ", tổng " + all.size() + " luồng sống): "
                + (suspicious.isEmpty()
                        ? "không có luồng scheduler hay luồng chạy code vn.mep nào ngoài luồng test"
                        : "\n" + suspicious);
    }

    private static boolean isSuspicious(Thread thread, StackTraceElement[] stack) {
        return SCHEDULER_THREAD_PREFIXES.stream().anyMatch(thread.getName()::startsWith)
                || Arrays.stream(stack).anyMatch(frame -> frame.getClassName().startsWith("vn.mep."));
    }

    private static String describe(Thread thread, StackTraceElement[] stack) {
        String frames = Arrays.stream(stack)
                .limit(MAX_FRAMES)
                .map(frame -> "    at " + frame)
                .collect(Collectors.joining("\n"));
        return "  - " + thread.getName() + " [" + thread.getState() + (thread.isDaemon() ? ", daemon" : "") + "]\n"
                + frames;
    }
}
