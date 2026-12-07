package vn.mep.testsupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;

class ThreadDumpOnFailureTest {

    @Test
    void reportsSchedulerThreadsOtherThanTheTestThread() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        // Cả hai tiền tố: mep-job- (profile worker) và scheduling- (mặc định của Spring Boot).
        List<Thread> schedulers = ThreadDumpOnFailure.SCHEDULER_THREAD_PREFIXES.stream()
                .map(prefix -> new Thread(
                        () -> {
                            try {
                                release.await();
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                        },
                        prefix + "probe-1"))
                .toList();
        schedulers.forEach(Thread::start);
        try {
            String report = ThreadDumpOnFailure.describeSuspiciousThreads(Thread.currentThread());

            assertThat(report).contains("mep-job-probe-1").contains("scheduling-probe-1");
        } finally {
            release.countDown();
            for (Thread scheduler : schedulers) {
                scheduler.join(5_000);
            }
        }
    }

    @Test
    void doesNotListTheCallingThread() {
        Thread current = Thread.currentThread();

        String report = ThreadDumpOnFailure.describeSuspiciousThreads(current);

        assertThat(report).doesNotContain("  - " + current.getName() + " [");
    }

    @Test
    void rethrowsTheSameFailureWithTheReportAttached() {
        AssertionError failure = new AssertionError("đỏ");

        assertThatThrownBy(() -> new ThreadDumpOnFailure().handleTestExecutionException(null, failure))
                .isSameAs(failure)
                .hasMessage("đỏ")
                .satisfies(thrown -> assertThat(thrown.getSuppressed())
                        .singleElement()
                        .satisfies(report -> assertThat(report.getMessage()).contains("Luồng đáng ngờ lúc test đỏ")));
    }
}
