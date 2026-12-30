package vn.mep.sales.internal.invoice;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.IntegrationJobs;

/** Tra vì sao các chứng từ phát hành lỗi, để màn hình biết được hủy hay chỉ được gửi lại. */
@Component
public class EInvoiceFailures {

    private final IntegrationJobs jobs;

    EInvoiceFailures(IntegrationJobs jobs) {
        this.jobs = jobs;
    }

    /** @param jobIds việc gửi của các chứng từ đang ở {@link EInvoiceStatus#FAILED} */
    public Map<UUID, EInvoiceFailure> of(Collection<UUID> jobIds) {
        Set<UUID> rejected = jobs.rejected(jobIds);
        Map<UUID, EInvoiceFailure> failures = new HashMap<>();
        jobIds.forEach(job ->
                failures.put(job, rejected.contains(job) ? EInvoiceFailure.REJECTED : EInvoiceFailure.UNDELIVERED));
        return failures;
    }
}
