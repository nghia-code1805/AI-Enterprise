package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.internal.job.JobRunner;
import vn.mep.platform.internal.job.WorkerScope;
import vn.mep.platform.internal.web.idempotency.IdempotencyPurgeJob;
import vn.mep.testsupport.MepIntegrationTest;

/**
 * Tiến trình chạy <b>chỉ</b> profile {@code worker} (đúng như core-worker thật): không có controller, có khung job và
 * job dọn idempotency, actuator mở health nhưng đóng phần còn lại, và job chạy được trên database thật rồi ghi
 * {@code plt.job_run}. Profile {@code worker} tắt Flyway nên test bật lại để chạy một mình trên database còn trống;
 * lịch tự chạy tắt để không job nào chạy giữa các test.
 */
@MepIntegrationTest
@ActiveProfiles("worker")
@TestPropertySource(properties = {"mep.worker.scheduling.enabled=false", "spring.flyway.enabled=true"})
@AutoConfigureMockMvc
class WorkerProfileIT {

    @Autowired
    ApplicationContext context;

    @Autowired
    MockMvc mvc;

    @Autowired
    IdempotencyPurgeJob idempotencyPurgeJob;

    @Autowired
    JdbcClient jdbc;

    @Test
    void workerProfileHasNoRestController() {
        assertThat(context.getBeansWithAnnotation(RestController.class)).isEmpty();
    }

    @Test
    void workerProfileHasTheJobFramework() {
        assertThat(context.getBeansOfType(JobRunner.class)).hasSize(1);
        assertThat(context.getBeansOfType(WorkerScope.class)).hasSize(1);
        assertThat(context.getBeansOfType(IdempotencyPurgeJob.class)).hasSize(1);
    }

    @Test
    void healthIsPublic() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    @Test
    void prometheusNeedsAToken() throws Exception {
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isUnauthorized());
    }

    /**
     * Job chạy trên database thật, ghi {@code plt.job_run}, và chạy dưới khóa ShedLock: lần gọi thứ hai ngay sau đó bị bỏ
     * qua vì khóa còn giữ tối thiểu 30 giây ({@code lockAtLeastFor}), nên vẫn chỉ có một dòng. Mọi IT dùng chung database
     * nhưng chỉ test này gọi job {@code idempotency-purge}.
     */
    @Test
    void idempotencyPurgeJobRunsOnceUnderShedLockAndIsRecorded() {
        idempotencyPurgeJob.run();
        idempotencyPurgeJob.run();

        List<String> statuses = jdbc.sql("select status from plt.job_run where job_name = 'idempotency-purge'")
                .query(String.class)
                .list();
        assertThat(statuses).containsExactly("SUCCEEDED");
        Long locks = jdbc.sql("select count(*) from plt.shedlock where name = 'idempotency-purge'")
                .query(Long.class)
                .single();
        assertThat(locks).isEqualTo(1L);
    }
}
