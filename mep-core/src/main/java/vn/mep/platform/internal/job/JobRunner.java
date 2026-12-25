package vn.mep.platform.internal.job;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.lang.management.ManagementFactory;
import java.sql.SQLException;
import java.time.Clock;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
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
 * <p>
 * Số liệu cho Prometheus (nhãn {@code job} là tên job, tập hữu hạn; không bao giờ có tenant hay người dùng):
 * {@value #METRIC_RUNS}{@code {job, result=success|failure}} đếm lần chạy xong (lần bị bỏ qua vì không ghi được
 * {@code job_run} không được đếm, đã có log {@code ERROR}), {@value #METRIC_DURATION}{@code {job}} là thời gian chạy
 * của phần việc, ghi cho cả lần thành công lẫn thất bại. Chuỗi của job có từ lúc worker khởi động nếu job gọi {@link #register} ở constructor (bốn job dọn đều gọi), nếu không
 * thì từ lần chạy đầu.
 * <p>
 * Gọi {@link #run} trong một transaction đang chạy là lỗi lập trình và ném {@code IllegalStateException} (xem
 * {@link WorkerScope}); job là việc đứng ngoài transaction, tự mở transaction (một tenant một transaction) bên trong
 * phần việc. {@code error_message} không bao giờ chứa thông điệp của lỗi SQL (xem {@link #describe}).
 */
@Component
@Profile("worker")
public class JobRunner {

    /** Độ dài tối đa của {@code error_message} (ADR 0017). */
    static final int ERROR_MESSAGE_MAX_LENGTH = 2000;

    /** Tên Micrometer của bộ đếm lần chạy ({@code mep_job_runs_total} ở Prometheus). */
    public static final String METRIC_RUNS = "mep.job.runs";

    /** Tên Micrometer của Timer thời gian chạy ({@code mep_job_duration_seconds_*} ở Prometheus). */
    public static final String METRIC_DURATION = "mep.job.duration";

    private static final Logger log = LoggerFactory.getLogger(JobRunner.class);

    private final WorkerScope scope;
    private final JobRunStore store;
    private final Clock clock;
    private final MeterRegistry meters;
    private final String instanceId;
    private final Set<String> registered = ConcurrentHashMap.newKeySet();

    public JobRunner(WorkerScope scope, JobRunStore store, Clock clock, MeterRegistry meters) {
        this.scope = scope;
        this.store = store;
        this.clock = clock;
        this.meters = meters;
        this.instanceId = instanceId();
    }

    /**
     * Đăng ký sẵn chuỗi số liệu của một job (cả hai kết quả {@code success}/{@code failure} và Timer, giá trị 0) để chuỗi có
     * từ lúc worker khởi động: {@code increase()} bỏ qua chuỗi chưa tồn tại chuyển thành 1, nên lần thất bại đầu tiên của job
     * sẽ vô hình nếu chuỗi {@code failure} chỉ xuất hiện lúc đó. Job gọi hàm này ở constructor với tên của mình; gọi lại vô hại.
     */
    public void register(String jobName) {
        registered.add(jobName);
        resultCounter(jobName, "success");
        resultCounter(jobName, "failure");
        durationTimer(jobName);
    }

    /** Tên này đã có job nào đăng ký chưa. */
    public boolean isRegistered(String jobName) {
        return registered.contains(jobName);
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

        // Job không đăng ký ở constructor (như job của test) vẫn có đủ chuỗi từ lần chạy đầu.
        quietly(jobName, () -> register(jobName));
        long started = System.nanoTime();
        long processed;
        try {
            processed = work.get();
        } catch (Throwable failure) {
            // Log và job_run trước, số liệu sau: lỗi của registry số liệu không được che lỗi của job hay để job_run ở
            // RUNNING.
            log.error("Job {} thất bại (lần chạy {})", jobName, runId, failure);
            recordFailure(jobName, runId, failure);
            quietly(jobName, () -> record(jobName, started, "failure"));
            if (failure instanceof VirtualMachineError fatal) {
                throw fatal;
            }
            return;
        }

        quietly(jobName, () -> record(jobName, started, "success"));
        try {
            store.succeed(runId, clock.instant(), processed);
            log.info("Job {} xong, đã xử lý {} (lần chạy {})", jobName, processed, runId);
        } catch (RuntimeException e) {
            log.error("Job {} xong nhưng không ghi được kết quả vào plt.job_run (lần chạy {})", jobName, runId, e);
        }
    }

    /** Đếm một lần chạy và ghi thời gian của nó; nhãn chỉ gồm tên job và kết quả. */
    private void record(String jobName, long startedNanos, String result) {
        resultCounter(jobName, result).increment();
        durationTimer(jobName).record(System.nanoTime() - startedNanos, TimeUnit.NANOSECONDS);
    }

    private Counter resultCounter(String jobName, String result) {
        return Counter.builder(METRIC_RUNS)
                .description("Số lần chạy job theo kết quả")
                .tag("job", jobName)
                .tag("result", result)
                .register(meters);
    }

    private Timer durationTimer(String jobName) {
        return Timer.builder(METRIC_DURATION)
                .description("Thời gian chạy phần việc của job")
                .tag("job", jobName)
                .register(meters);
    }

    /** Chạy phần số liệu; lỗi của registry chỉ log {@code WARN}, không ảnh hưởng job hay {@code plt.job_run}. */
    private static void quietly(String jobName, Runnable metric) {
        try {
            metric.run();
        } catch (RuntimeException e) {
            log.warn("Job {}: không ghi được số liệu", jobName, e);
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
     * Mô tả lỗi để ghi vào {@code plt.job_run.error_message} (và {@code plt.outbox_event.last_error} của worker outbox): tên
     * lớp và thông điệp, cắt ở
     * {@value #ERROR_MESSAGE_MAX_LENGTH} ký tự; ký tự NUL bị thay bằng dấu cách (PostgreSQL không lưu được NUL trong
     * kiểu {@code text}).
     * <p>
     * <b>Lỗi có {@link SQLException} trong chuỗi nguyên nhân thì chỉ ghi tên lớp và SQLState, không ghi thông điệp.</b>
     * Thông điệp lỗi của PostgreSQL có thể chứa giá trị dòng dữ liệu (như {@code Failing row contains (...)},
     * {@code Key (...)=(...) already exists}), mà dòng dữ liệu đó thuộc một tenant, còn {@code plt.job_run} là bảng chung
     * không có RLS. Chi tiết đầy đủ vẫn nằm ở log {@code ERROR} của worker (nơi người vận hành xem, không phải dữ liệu
     * trong bảng ai cũng đọc được).
     */
    public static String describe(Throwable failure) {
        SQLException sql = findSqlException(failure);
        String text;
        if (sql != null) {
            String state = sql.getSQLState();
            text = failure.getClass().getName() + " (SQLState " + (state == null ? "không rõ" : state) + ")";
        } else {
            String message = failure.getMessage();
            text = failure.getClass().getName() + (message == null ? "" : ": " + message);
        }
        text = text.replace('\u0000', ' ');
        return text.length() <= ERROR_MESSAGE_MAX_LENGTH ? text : text.substring(0, ERROR_MESSAGE_MAX_LENGTH);
    }

    /** {@link SQLException} đầu tiên trong chuỗi nguyên nhân (gồm chính {@code failure}), hoặc {@code null}. */
    private static @Nullable SQLException findSqlException(Throwable failure) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = failure; current != null && visited.add(current); current = current.getCause()) {
            if (current instanceof SQLException sql) {
                return sql;
            }
        }
        return null;
    }

    /** Tiến trình worker này: {@code <mã tiến trình>@<tên máy>}, để biết bản worker nào chạy lần đó; tối đa 100 ký tự. */
    private static String instanceId() {
        String name = ManagementFactory.getRuntimeMXBean().getName();
        return name.length() <= 100 ? name : name.substring(0, 100);
    }
}
