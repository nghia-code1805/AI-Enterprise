package vn.mep.testsupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import vn.mep.testsupport.Concurrency.Outcome;

/** {@link Concurrency}: các luồng thật sự chạy cùng lúc, lỗi của task trả về như kết quả, quá hạn thì thất bại. */
class ConcurrencyTest {

    @Test
    void allPartiesRunAtTheSameTime() {
        int parties = 4;
        CountDownLatch allRunning = new CountDownLatch(parties);

        List<Outcome<String>> outcomes = Concurrency.runTogether(parties, Duration.ofSeconds(10), () -> {
            allRunning.countDown();
            // Chỉ qua được khi cả bốn task đang chạy cùng lúc; chạy lần lượt thì chờ quá hạn và trả false.
            assertThat(allRunning.await(5, TimeUnit.SECONDS)).isTrue();
            return Thread.currentThread().getName();
        });

        assertThat(outcomes)
                .hasSize(parties)
                .allSatisfy(outcome -> assertThat(outcome.isSuccess()).isTrue());
        assertThat(outcomes).extracting(Outcome::value).doesNotHaveDuplicates();
    }

    @Test
    void outcomesComeBackInTaskStartOrder() {
        int parties = 3;

        List<Outcome<String>> outcomes = Concurrency.runTogether(
                parties, Duration.ofSeconds(10), () -> Thread.currentThread().getName());

        // Luồng thứ i nhận task thứ i, và danh sách kết quả theo thứ tự đó, không theo thứ tự xong.
        assertThat(outcomes)
                .extracting(Outcome::value)
                .allSatisfy(name -> assertThat(name).startsWith("mep-concurrency-"));
        assertThat(outcomes.get(0).value()).endsWith("-0");
        assertThat(outcomes.get(1).value()).endsWith("-1");
        assertThat(outcomes.get(2).value()).endsWith("-2");
    }

    @Test
    void failuresAreReturnedAsOutcomes() {
        CountDownLatch bothStarted = new CountDownLatch(2);

        List<Outcome<Integer>> outcomes = Concurrency.runTogether(2, Duration.ofSeconds(10), () -> {
            bothStarted.countDown();
            if (!bothStarted.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("hai task không chạy cùng lúc");
            }
            if (Thread.currentThread().getName().endsWith("-1")) {
                throw new IllegalArgumentException("task thứ hai lỗi");
            }
            return 42;
        });

        assertThat(outcomes).hasSize(2);
        Outcome<Integer> ok = outcomes.get(0);
        assertThat(ok.isSuccess()).isTrue();
        assertThat(ok.value()).isEqualTo(42);
        assertThat(ok.error()).isNull();
        Outcome<Integer> failed = outcomes.get(1);
        assertThat(failed.isSuccess()).isFalse();
        assertThat(failed.value()).isNull();
        assertThat(failed.error()).isInstanceOf(IllegalArgumentException.class).hasMessage("task thứ hai lỗi");
    }

    @Test
    void timeoutFailsWithAssertionError() {
        assertThatThrownBy(() -> Concurrency.runTogether(2, Duration.ofMillis(300), () -> {
                    Thread.sleep(10_000);
                    return "không bao giờ tới đây";
                }))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("300 ms");
    }

    @Test
    void timeoutLeavesNoWorkerThreadRunning() throws InterruptedException {
        assertThatThrownBy(() -> Concurrency.runTogether(2, Duration.ofMillis(300), () -> {
                    Thread.sleep(10_000);
                    return "không bao giờ tới đây";
                }))
                .isInstanceOf(AssertionError.class);

        // Luồng làm việc bị ngắt khi quá hạn nên kết thúc ngay, không treo thêm 10 giây.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (workerThreadsAlive() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertThat(workerThreadsAlive()).isFalse();
    }

    @Test
    void rejectsNonPositiveParties() {
        assertThatThrownBy(() -> Concurrency.runTogether(0, Duration.ofSeconds(1), () -> "x"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static boolean workerThreadsAlive() {
        return Thread.getAllStackTraces().keySet().stream()
                .anyMatch(thread -> thread.getName().startsWith("mep-concurrency-") && thread.isAlive());
    }
}
