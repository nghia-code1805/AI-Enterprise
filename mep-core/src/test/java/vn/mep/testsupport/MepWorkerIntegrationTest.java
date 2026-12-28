package vn.mep.testsupport;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import vn.mep.accounting.internal.posting.PostingProbeHandler;
import vn.mep.accounting.internal.posting.PostingProbeTarget;
import vn.mep.testsupport.sample.JobProbeService;
import vn.mep.testsupport.sample.OutboxPairHandlerA;
import vn.mep.testsupport.sample.OutboxPairHandlerB;
import vn.mep.testsupport.sample.OutboxProbe;
import vn.mep.testsupport.sample.OutboxProbeHandler;
import vn.mep.testsupport.sample.OutboxSwallowHandler;
import vn.mep.testsupport.sample.RollbackProbeService;
import vn.mep.testsupport.sample.SampleVoucherApprovedHandler;

/**
 * Như {@link MepIntegrationTest} nhưng chạy cả bean của profile {@code worker} (khung job, {@code WorkerScope},
 * {@code JobRunner}, các job) cùng profile {@code api}: dùng cho test cần gọi job hay chạy một đoạn việc dưới danh tính
 * hệ thống.
 * <ul>
 *   <li>{@code mep.worker.scheduling.enabled=false}: không bật {@code @EnableScheduling}, nên không có job nào tự chạy
 *       theo lịch giữa các test; test gọi thẳng {@code run()} của job;</li>
 *   <li>{@code spring.flyway.enabled=true}: {@code application-worker.yml} tắt Flyway, nhưng test có thể chạy một mình trên
 *       database còn trống;</li>
 *   <li>{@code mep.jobs.<tên>.lock-at-least-for=PT0S} cho mọi job: ShedLock mặc định giữ khóa tối thiểu 30 giây sau khi job
 *       xong (chống bản worker khác chạy lại ngay), nên không gọi được {@code run()} lần hai trong cùng một lượt test;
 *       đặt {@code PT0S} thì gọi thoải mái, còn khóa vẫn là khóa thật ({@code WorkerProfileIT} kiểm nó vẫn chặn khi có
 *       bản khác đang giữ);</li>
 *   <li>nạp sẵn {@link JobProbeService} (service mẫu có {@code @PreAuthorize}) và các handler outbox mẫu ({@link OutboxProbe},
 *       {@link OutboxProbeHandler}, {@link OutboxPairHandlerA}, {@link OutboxPairHandlerB}, {@link OutboxSwallowHandler} cùng {@link RollbackProbeService}; mỗi handler chỉ phản ứng với loại sự kiện
 *       {@code tst.Outbox…Happened} của riêng nó), cùng {@link SampleVoucherApprovedHandler} (ghi sổ chứng từ mẫu khi nhận
 *       {@code tst.SampleVoucherApproved}, cổng M5 {@code DocumentFlowGateIT}), và handler mẫu của bộ hạch toán
 *       {@code PostingProbeHandler} ({@code tst.PostingProbe}) cùng cổng {@code PostingProbeTarget} ({@code PostingEngineIT});</li>
 *   <li>{@code @AutoConfigureMockMvc}: cho test đi qua HTTP rồi chạy worker trên cùng context (cổng M5); khai ở đây để mọi
 *       lớp dùng annotation này vẫn chung một context.</li>
 * </ul>
 * <b>Mọi IT dùng annotation này phải giữ y nguyên cấu hình context</b> (không thêm {@code @Import},
 * {@code @TestPropertySource} hay {@code @MockitoBean} riêng): context Spring được dùng chung giữa các lớp chỉ khi cấu hình
 * giống hệt, mà mỗi context giữ một pool 5 kết nối nên máy yếu không chịu nổi nhiều context. Cần bean mẫu mới thì thêm
 * vào {@code @Import} ở đây. Test chỉ chạy profile {@code worker} (không {@code api}) khai riêng, như
 * {@code WorkerProfileIT}.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Inherited
@MepIntegrationTest
@AutoConfigureMockMvc
@ActiveProfiles({"api", "worker"})
@TestPropertySource(
        properties = {
            "mep.worker.scheduling.enabled=false",
            // Spring Modulith Moments tự bật @EnableScheduling (ScheduledMomentsConfiguration) nên khóa trên đứng một
            // mình
            // không tắt được lịch: job và poller outbox của mọi context worker vẫn chạy trên database dùng chung.
            "spring.modulith.moments.enabled=false",
            "spring.flyway.enabled=true",
            "mep.jobs.idempotency-purge.lock-at-least-for=PT0S",
            "mep.jobs.job-run-purge.lock-at-least-for=PT0S",
            "mep.jobs.tenant-provisioning.lock-at-least-for=PT0S",
            "mep.jobs.account-provisioning.lock-at-least-for=PT0S",
            "mep.jobs.integration-dispatch.lock-at-least-for=PT0S",
            "mep.jobs.integration-results.lock-at-least-for=PT0S",
            "mep.jobs.document-integrity.lock-at-least-for=PT0S",
            "mep.jobs.document-index-check.lock-at-least-for=PT0S",
            "mep.jobs.outbox-purge.lock-at-least-for=PT0S",
            "mep.jobs.change-feed-purge.lock-at-least-for=PT0S"
        })
@Import({
    JobProbeService.class,
    OutboxProbe.class,
    OutboxProbeHandler.class,
    OutboxPairHandlerA.class,
    OutboxPairHandlerB.class,
    OutboxSwallowHandler.class,
    RollbackProbeService.class,
    SampleVoucherApprovedHandler.class,
    PostingProbeHandler.class,
    PostingProbeTarget.class,
    StubIntegrationGateway.class
})
public @interface MepWorkerIntegrationTest {}
