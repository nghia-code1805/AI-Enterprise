package vn.mep.platform.internal.document;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vn.mep.platform.internal.job.JobRunner;
import vn.mep.platform.internal.job.WorkerScope;
import vn.mep.platform.internal.tenant.TenantDirectory;

/**
 * Job hằng tháng tính lại mã băm của mọi chứng từ đã ghi sổ (mục 12.2, ADR 0044): mỗi tenant đang hoạt động, mỗi loại chứng
 * từ, mỗi lô {@value DocumentIntegrityChecker#BATCH_SIZE} chứng từ một transaction dưới {@link WorkerScope#callInTenant}.
 * Có sự cố <b>mới</b> thì lần chạy kết thúc {@code FAILED}: luật cảnh báo "job thất bại" của {@code infra/observability} báo
 * cho người trực, không cần số liệu riêng; chi tiết ở {@code plt.document_integrity_issue} và {@code GET
 * /api/document-integrity-issues}. Sự cố đã ghi ở lần trước không làm các lần sau thất bại lại.
 */
@Component
@Profile("worker")
public class DocumentIntegrityJob {

    static final String NAME = "document-integrity";
    static final String LOCK_AT_LEAST_FOR = "${mep.jobs.document-integrity.lock-at-least-for:PT30S}";

    private static final Logger log = LoggerFactory.getLogger(DocumentIntegrityJob.class);

    private final JobRunner runner;
    private final WorkerScope scope;
    private final TenantDirectory directory;
    private final DocumentIntegrityChecker checker;

    public DocumentIntegrityJob(
            JobRunner runner, WorkerScope scope, TenantDirectory directory, DocumentIntegrityChecker checker) {
        this.runner = runner;
        runner.register(NAME);
        this.scope = scope;
        this.directory = directory;
        this.checker = checker;
    }

    @Scheduled(cron = "${mep.jobs.document-integrity.cron}", zone = "${mep.jobs.zone:Asia/Ho_Chi_Minh}")
    @SchedulerLock(name = NAME, lockAtLeastFor = LOCK_AT_LEAST_FOR)
    public void run() {
        runner.run(NAME, Set.of(), () -> {
            List<String> entities = checker.documentEntities();
            long checked = 0;
            long newIssues = 0;
            UUID afterTenant = null;
            while (true) {
                List<UUID> tenants = directory.activeTenantIds(afterTenant, TenantDirectory.MAX_BATCH);
                for (UUID tenantId : tenants) {
                    for (String entity : entities) {
                        UUID after = null;
                        while (true) {
                            @Nullable UUID cursor = after;
                            // Ghi log trong phạm vi tenant: MDC tenantId do WorkerScope đặt, thông điệp không mang
                            // tenant.
                            DocumentIntegrityChecker.Batch batch =
                                    scope.callInTenant(tenantId, "job:" + NAME, Set.of(), () -> {
                                        DocumentIntegrityChecker.Batch result = checker.checkBatch(entity, cursor);
                                        if (result.newIssues() > 0) {
                                            log.error(
                                                    "Phát hiện {} chứng từ {} đã ghi sổ bị sửa ngầm (mã băm lệch)",
                                                    result.newIssues(),
                                                    entity);
                                        }
                                        return result;
                                    });
                            checked += batch.checked();
                            newIssues += batch.newIssues();
                            if (batch.lastId() == null || batch.checked() < DocumentIntegrityChecker.BATCH_SIZE) {
                                break;
                            }
                            after = batch.lastId();
                        }
                    }
                }
                if (tenants.size() < TenantDirectory.MAX_BATCH) {
                    break;
                }
                afterTenant = tenants.getLast();
            }
            if (newIssues > 0) {
                throw new IllegalStateException(
                        newIssues + " chứng từ đã ghi sổ có mã băm lệch (xem plt.document_integrity_issue), " + checked
                                + " chứng từ đã xét");
            }
            return checked;
        });
    }
}
