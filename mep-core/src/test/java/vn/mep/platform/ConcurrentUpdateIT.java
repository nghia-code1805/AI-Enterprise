package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.asTenant;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.Concurrency.Outcome;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.sample.SampleDocument;
import vn.mep.testsupport.sample.SampleDocumentRepository;

/**
 * Hai transaction cùng nạp một chứng từ ở cùng một phiên bản rồi cùng sửa: khóa lạc quan chỉ cho đúng một transaction
 * thắng, transaction kia nhận {@link ObjectOptimisticLockingFailureException}. Dùng {@link Concurrency} để hai
 * transaction chạy thật sự đồng thời; {@code TenantContext} gắn với luồng nên mỗi task tự mở phạm vi tenant.
 */
@MepIntegrationTest
class ConcurrentUpdateIT {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Autowired
    SampleDocumentRepository repository;

    @Autowired
    TransactionTemplate tx;

    @Test
    void concurrentUpdatesOfTheSameVersionLetExactlyOneWin() {
        UUID id = asTenant(TENANT_A, () -> repository.save(new SampleDocument(uniqueCode(), new BigDecimal("1000"))))
                .requireId();
        // Cả hai transaction đã nạp xong (cùng version 0) rồi mới được sửa: không bên nào kịp commit trước.
        CyclicBarrier bothLoaded = new CyclicBarrier(2);

        List<Outcome<String>> outcomes = Concurrency.runTogether(
                2,
                TIMEOUT,
                () -> asTenant(
                        TENANT_A,
                        () -> tx.execute(status -> {
                            SampleDocument document = repository.findById(id).orElseThrow();
                            awaitBoth(bothLoaded);
                            String newCode = uniqueCode();
                            document.rename(newCode);
                            return newCode;
                        })));

        List<Outcome<String>> winners =
                outcomes.stream().filter(Outcome::isSuccess).toList();
        List<Outcome<String>> losers =
                outcomes.stream().filter(outcome -> !outcome.isSuccess()).toList();
        assertThat(winners).hasSize(1);
        assertThat(losers).hasSize(1);
        assertThat(losers.get(0).error()).isInstanceOf(ObjectOptimisticLockingFailureException.class);

        SampleDocument last = asTenant(TENANT_A, () -> repository.findById(id).orElseThrow());
        assertThat(last.getVersion()).isEqualTo(1L);
        assertThat(last.getCode()).isEqualTo(winners.get(0).value());
    }

    private static void awaitBoth(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Bị ngắt khi chờ transaction kia nạp xong chứng từ", e);
        } catch (BrokenBarrierException | TimeoutException e) {
            throw new IllegalStateException("Transaction kia không nạp xong chứng từ kịp", e);
        }
    }

    private static String uniqueCode() {
        return "CU-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
