package vn.mep.platform.internal.job;

import java.lang.management.ManagementFactory;
import java.time.Clock;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import vn.mep.platform.internal.web.TraceIds;

/**
 * Chạy một job của worker và ghi lại kết quả vào {@code plt.job_run} (ADR 0017): dòng {@code RUNNING} khi bắt đầu, rồi
 * {@code SUCCEEDED} kèm số đã xử lý hoặc {@code FAILED} kèm lỗi. Mỗi lần ghi là một transaction riêng ({@link
 * JobRunStore}), nên dòng {@code RUNNING} nhìn thấy được lúc job đang chạy và job hỏng vẫn để lại dấu vết.
 * <p>
 * Phần việc ({@code work}) chạy trong {@link WorkerScope#callGlobal} dưới danh tính {@code job:<tên job>} với đúng
 * {@code permissions} đã khai báo (không có tenant: job tự mở {@code WorkerScope.callInTenant} cho từng tenant khi cần).
 * <p>
 * <b>Không ném lỗi ra scheduler</b>: lỗi của job được ghi vào {@code job_run}, log mức {@code ERROR} và lần chạy sau của
 * lịch vẫn diễn ra. Ngoại lệ duy nhất là {@link VirtualMachineError} (hết bộ nhớ, tràn stack): sau khi cố ghi lỗi nó
 * được ném tiếp, vì tiến trình không còn đáng tin. Nếu không ghi nổi dòng {@code RUNNING} (database lỗi) thì lần chạy
 * bị bỏ qua và log {@code ERROR}: không chạy việc mà không để lại dấu vết.
 */
@Component
@Profile("worker")
public class JobRunner {

    /** Độ dài tối đa của {@code error_message} (ADR 0017). */
    static final int ERROR_MESSAGE_MAX_LENGTH = 2000;

    private static final Logger log = LoggerFactory.getLogger(JobRunner.class);

    private final WorkerScope scope;
    private final JobRunStore store;
    private final Clock clock;
    private final String instanceId;

    public JobRunner(WorkerScope scope, JobRunStore store, Clock clock) {
        this.scope = scope;
        this.store = store;
        this.clock = clock;
        this.instanceId = instanceId();
    }

    /**
     * @param jobName     tên job, ví dụ {@code idempotency-purge}; actor là {@code job:<tên>}
     * @param permissions quyền job khai báo cho {@code @PreAuthorize} ở service nó gọi
     * @param work        phần việc; trả số dòng hay việc đã xử lý
     */
    public void run(String jobName, Set<String> permissions, Supplier<Long> work) {
        scope.callGlobal("job:" + jobName, permissions, () -> {
            execute(jobName, work);
            return null;
        });
    }

    private void execute(String jobName, Supplier<Long> work) {
        UUID runId;
        try {
            runId = store.start(jobName, instanceId, clock.instant(), MDC.get(TraceIds.MDC_KEY));
        } catch (RuntimeException e) {
            log.error("Job {} bị bỏ qua vì không ghi được plt.job_run", jobName, e);
            return;
        }
        log.info("Job {} bắt đầu (lần chạy {})", jobName, runId);

        long processed;
        try {
            processed = work.get();
        } catch (Throwable failure) {
            log.error("Job {} thất bại (lần chạy {})", jobName, runId, failure);
            recordFailure(jobName, runId, failure);
            if (failure instanceof VirtualMachineError fatal) {
                throw fatal;
            }
            return;
        }

        try {
            store.succeed(runId, clock.instant(), processed);
            log.info("Job {} xong, đã xử lý {} (lần chạy {})", jobName, processed, runId);
        } catch (RuntimeException e) {
            log.error("Job {} xong nhưng không ghi được kết quả vào plt.job_run (lần chạy {})", jobName, runId, e);
        }
    }

    private void recordFailure(String jobName, UUID runId, Throwable failure) {
        try {
            store.fail(runId, clock.instant(), describe(failure));
        } catch (RuntimeException e) {
            log.error("Job {} thất bại và không ghi được lỗi vào plt.job_run (lần chạy {})", jobName, runId, e);
        }
    }

    /**
     * Tên lớp và thông điệp của lỗi, cắt ở {@value #ERROR_MESSAGE_MAX_LENGTH} ký tự. Ký tự NUL bị thay bằng dấu cách:
     * PostgreSQL không lưu được NUL trong kiểu {@code text}.
     */
    static String describe(Throwable failure) {
        String message = failure.getMessage();
        String text = failure.getClass().getName() + (message == null ? "" : ": " + message);
        text = text.replace('\u0000', ' ');
        return text.length() <= ERROR_MESSAGE_MAX_LENGTH ? text : text.substring(0, ERROR_MESSAGE_MAX_LENGTH);
    }

    /** Tiến trình worker này: {@code <mã tiến trình>@<tên máy>}, để biết bản worker nào chạy lần đó; tối đa 100 ký tự. */
    private static String instanceId() {
        String name = ManagementFactory.getRuntimeMXBean().getName();
        return name.length() <= 100 ? name : name.substring(0, 100);
    }
}
