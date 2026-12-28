package vn.mep.platform.internal.document;

import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vn.mep.platform.internal.job.JobRunStore;
import vn.mep.platform.internal.job.JobRunner;
import vn.mep.platform.internal.job.WorkerScope;
import vn.mep.platform.internal.tenant.TenantSweep;

/**
 * Việc {@value #NAME} (ADR 0073): mỗi đêm so mục lục chứng từ với bảng gốc của mọi doanh nghiệp đang hoạt động và sửa chỗ lệch. Chạy
 * ngay khi worker khởi động nếu <b>chưa lần nào thành công</b>, để chứng từ lập trước khi nâng cấp có mặt ở hàng chờ mà không phải đợi
 * tới đêm.
 * <p>
 * Dòng sai là dấu hiệu có câu SQL sửa thẳng bảng chứng từ, nên ghi {@code WARN} kèm số dòng; đã tự sửa nên lần chạy vẫn thành công.
 */
@Component
@Profile("worker")
public class DocumentIndexJob {

    static final String NAME = "document-index-check";
    static final String LOCK_AT_LEAST_FOR = "${mep.jobs.document-index-check.lock-at-least-for:PT30S}";
    static final String LOCK_AT_MOST_FOR = "${mep.jobs.document-index-check.lock-at-most-for:PT2H}";

    private static final Logger log = LoggerFactory.getLogger(DocumentIndexJob.class);

    private final JobRunner runner;
    private final JobRunStore runs;
    private final WorkerScope scope;
    private final TenantSweep tenants;
    private final DocumentIndexChecker checker;

    public DocumentIndexJob(
            JobRunner runner, JobRunStore runs, WorkerScope scope, TenantSweep tenants, DocumentIndexChecker checker) {
        this.runner = runner;
        runner.register(NAME);
        this.runs = runs;
        this.scope = scope;
        this.tenants = tenants;
        this.checker = checker;
    }

    @Scheduled(cron = "${mep.jobs.document-index-check.cron}", zone = "${mep.jobs.zone:Asia/Ho_Chi_Minh}")
    @SchedulerLock(name = NAME, lockAtLeastFor = LOCK_AT_LEAST_FOR, lockAtMostFor = LOCK_AT_MOST_FOR)
    public void run() {
        check();
    }

    /** Một lần sau khi worker khởi động; đã từng chạy xong thì thôi. */
    @Scheduled(initialDelayString = "${mep.jobs.document-index-check.startup-delay:PT20S}")
    @SchedulerLock(name = NAME, lockAtLeastFor = LOCK_AT_LEAST_FOR, lockAtMostFor = LOCK_AT_MOST_FOR)
    public void runFirstTime() {
        if (!runs.hasSucceeded(NAME)) {
            check();
        }
    }

    private void check() {
        runner.run(NAME, Set.of(), () -> {
            long[] fixed = {0};
            tenants.forEachActive(tenantId -> checker.types().forEach(type -> {
                fixed[0] += sweep(tenantId, type.type(), after -> checker.checkBatch(type, after));
                fixed[0] += sweep(tenantId, type.type(), after -> checker.removeOrphans(type, after));
            }));
            return fixed[0];
        });
    }

    private long sweep(UUID tenantId, String type, Function<@Nullable UUID, DocumentIndexChecker.Batch> nextBatch) {
        long missing = 0;
        long wrong = 0;
        UUID after = null;
        while (true) {
            @Nullable UUID cursor = after;
            DocumentIndexChecker.Batch batch =
                    scope.callInTenant(tenantId, "job:" + NAME, Set.of(), () -> nextBatch.apply(cursor));
            missing += batch.missing();
            wrong += batch.wrong();
            if (batch.lastId() == null || batch.checked() < DocumentIndexChecker.BATCH_SIZE) {
                break;
            }
            after = batch.lastId();
        }
        if (missing > 0) {
            log.info("Mục lục chứng từ {}: bổ sung {} dòng", type, missing);
        }
        if (wrong > 0) {
            log.warn("Mục lục chứng từ {}: sửa {} dòng lệch với bảng gốc", type, wrong);
        }
        return missing + wrong;
    }
}
