package vn.mep.testsupport;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;

/**
 * Chạy cùng một việc trên nhiều luồng bắt đầu cùng một thời điểm, để test khóa dòng, khóa lạc quan và cấp số chứng từ
 * đồng thời (hai người duyệt cùng lúc, hai đơn cùng giữ hàng cuối cùng...).
 * <p>
 * Mỗi lần gọi {@link #runTogether} tự tạo {@code parties} luồng (luồng nền, tên {@code mep-concurrency-<i>}), cho chúng
 * chờ nhau ở một {@link CyclicBarrier} rồi mới thả cùng lúc, và luôn dừng hết luồng khi trở về (kể cả khi quá hạn hoặc
 * lỗi). Việc truyền vào là cùng một {@link Callable} cho mọi luồng; kết quả hoặc lỗi của từng luồng trả về dưới dạng
 * {@link Outcome} theo thứ tự luồng khởi động (chỉ số {@code 0..parties-1}), không theo thứ tự xong.
 * <p>
 * Ngữ cảnh gắn với luồng ({@code TenantContext}, transaction) <b>không truyền sang</b> luồng làm việc: task tự mở
 * lại phạm vi tenant và transaction của mình.
 */
public final class Concurrency {

    private static final String THREAD_NAME_PREFIX = "mep-concurrency-";

    private Concurrency() {}

    /** Kết quả của một luồng: hoặc có {@code value} (có thể {@code null} nếu task trả {@code null}), hoặc có {@code error}. */
    public record Outcome<T>(@Nullable T value, @Nullable Throwable error) {

        /** Task chạy xong không ném lỗi. */
        public boolean isSuccess() {
            return error == null;
        }
    }

    /**
     * Chạy {@code task} trên {@code parties} luồng cùng lúc và đợi tất cả xong.
     *
     * @param parties số luồng (từ 1)
     * @param timeout thời gian tối đa cho cả lần chạy, tính từ lúc bắt đầu tạo luồng
     * @param task việc mỗi luồng chạy sau khi cả nhóm đã tới barrier
     * @return kết quả của từng luồng theo thứ tự khởi động; lỗi do task ném ra nằm trong {@link Outcome#error()}
     * @throws AssertionError khi quá {@code timeout}, hoặc các luồng không kịp chờ nhau ở barrier
     */
    public static <T> List<Outcome<T>> runTogether(int parties, Duration timeout, Callable<T> task) {
        if (parties < 1) {
            throw new IllegalArgumentException("parties phải từ 1 trở lên, nhận " + parties);
        }
        Objects.requireNonNull(timeout, "timeout");
        Objects.requireNonNull(task, "task");

        long timeoutNanos = timeout.toNanos();
        long deadline = System.nanoTime() + timeoutNanos;
        CyclicBarrier barrier = new CyclicBarrier(parties);
        List<Thread> threads = new ArrayList<>(parties);
        List<FutureTask<Outcome<T>>> futures = new ArrayList<>(parties);
        try {
            for (int i = 0; i < parties; i++) {
                FutureTask<Outcome<T>> future = new FutureTask<>(() -> runAfterBarrier(barrier, timeoutNanos, task));
                Thread thread = new Thread(future, THREAD_NAME_PREFIX + i);
                thread.setDaemon(true);
                futures.add(future);
                threads.add(thread);
                thread.start();
            }
            List<Outcome<T>> outcomes = new ArrayList<>(parties);
            for (FutureTask<Outcome<T>> future : futures) {
                outcomes.add(await(future, deadline, timeout, parties));
            }
            return outcomes;
        } finally {
            // Luồng đã xong thì ngắt là vô hại; luồng còn kẹt (quá hạn, lỗi giữa chừng) thì bị ngắt để không treo.
            threads.forEach(Thread::interrupt);
        }
    }

    private static <T> Outcome<T> runAfterBarrier(CyclicBarrier barrier, long timeoutNanos, Callable<T> task)
            throws InterruptedException, BrokenBarrierException, TimeoutException {
        barrier.await(timeoutNanos, TimeUnit.NANOSECONDS);
        try {
            return new Outcome<>(task.call(), null);
        } catch (Throwable thrown) {
            return new Outcome<>(null, thrown);
        }
    }

    private static <T> Outcome<T> await(FutureTask<Outcome<T>> future, long deadline, Duration timeout, int parties) {
        long remaining = Math.max(deadline - System.nanoTime(), 0L);
        try {
            return future.get(remaining, TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            throw new AssertionError("Quá " + timeout.toMillis() + " ms mà chưa đủ " + parties + " luồng chạy xong", e);
        } catch (ExecutionException e) {
            // Chỉ xảy ra khi barrier hỏng/quá hạn: task của người dùng không bao giờ ném ra ngoài (đã gói vào Outcome).
            throw new AssertionError("Các luồng không kịp chờ nhau ở barrier trước khi bắt đầu", e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Luồng test bị ngắt khi chờ các luồng chạy xong", e);
        }
    }
}
