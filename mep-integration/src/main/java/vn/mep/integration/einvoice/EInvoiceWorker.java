package vn.mep.integration.einvoice;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.contracts.integration.EInvoiceAdjustRequest;
import vn.mep.contracts.integration.EInvoiceIssueRequest;
import vn.mep.contracts.integration.IntegrationJobTypes;
import vn.mep.contracts.integration.IntegrationOutcome;
import vn.mep.contracts.integration.IntegrationResultRequest;
import vn.mep.integration.core.CoreApiClient;
import vn.mep.integration.einvoice.EInvoiceJobStore.ToIssue;
import vn.mep.integration.einvoice.EInvoiceJobStore.ToReport;

/**
 * Làm các việc hóa đơn điện tử đã nhận (ADR 0049): gọi nhà cung cấp rồi báo kết quả về lõi. Lỗi tạm thời thì thử lại mãi, giãn dần tới
 * một giờ: gateway <b>không bao giờ</b> tự đổi "không biết chắc" thành "bị từ chối", vì lõi sẽ cho phát hành tờ thứ hai. Trong lúc đó hóa
 * đơn ở lõi vẫn "chờ phát hành".
 */
@Component
public class EInvoiceWorker {

    /** Số việc tối đa mỗi bước của một lần chạy, để một bước nghẽn không giữ bước kia mãi. */
    private static final int MAX_PER_STEP = 50;

    private static final Duration FIRST_DELAY = Duration.ofSeconds(30);
    private static final Duration MAX_DELAY = Duration.ofHours(1);

    private static final Logger log = LoggerFactory.getLogger(EInvoiceWorker.class);

    private final EInvoiceJobStore store;
    private final EInvoiceProvider provider;
    private final CoreApiClient core;
    private final JsonMapper json;

    EInvoiceWorker(EInvoiceJobStore store, EInvoiceProvider provider, CoreApiClient core, JsonMapper json) {
        this.store = store;
        this.provider = provider;
        this.core = core;
        this.json = json;
    }

    @Scheduled(fixedDelayString = "${mep.einvoice.poll-interval:5s}")
    public void run() {
        try {
            issueDue();
            reportDue();
        } catch (RuntimeException e) {
            log.error("Lần chạy hóa đơn điện tử lỗi, chạy lại ở lần sau", e);
        }
    }

    private void issueDue() {
        for (int i = 0; i < MAX_PER_STEP; i++) {
            Optional<ToIssue> claimed = store.claimToIssue();
            if (claimed.isEmpty()) {
                return;
            }
            issue(claimed.get());
        }
    }

    private void issue(ToIssue job) {
        EInvoiceProvider.Outcome outcome;
        try {
            outcome = IntegrationJobTypes.EINVOICE_ADJUST.equals(job.jobType())
                    ? provider.adjust(
                            job.id(), job.tenantId(), json.readValue(job.payload(), EInvoiceAdjustRequest.class))
                    : provider.issue(
                            job.id(), job.tenantId(), json.readValue(job.payload(), EInvoiceIssueRequest.class));
        } catch (EInvoiceUnavailableException e) {
            log.warn(
                    "Nhà cung cấp hóa đơn chưa phát hành được việc {} (lần {}): {}",
                    job.id(),
                    job.attempts(),
                    e.getMessage());
            store.retryLater(job.id(), "PROVIDER", describe(e), backoff(job.attempts()));
            return;
        } catch (JacksonException e) {
            // Chưa gọi nhà cung cấp nên chắc chắn chưa phát hành: từ chối được.
            log.error("Nội dung việc {} không đọc được", job.id(), e);
            store.rejected(job.id(), "Nội dung hóa đơn gửi sang cổng tích hợp không đọc được.");
            return;
        } catch (RuntimeException e) {
            log.error("Phát hành hóa đơn của việc {} (lần {}) lỗi", job.id(), job.attempts(), e);
            store.retryLater(job.id(), "PROVIDER", describe(e), backoff(job.attempts()));
            return;
        }
        switch (outcome) {
            case EInvoiceProvider.Outcome.Issued issued -> store.issued(job.id(), issued.invoice(), issued.document());
            case EInvoiceProvider.Outcome.Rejected rejected -> store.rejected(job.id(), rejected.reason());
        }
    }

    private void reportDue() {
        for (int i = 0; i < MAX_PER_STEP; i++) {
            Optional<ToReport> claimed = store.claimToReport();
            if (claimed.isEmpty()) {
                return;
            }
            ToReport job = claimed.get();
            try {
                core.sendIntegrationResult(job.id(), result(job));
            } catch (RuntimeException e) {
                log.warn("Báo kết quả việc {} về lõi (lần {}) lỗi", job.id(), job.attempts(), e);
                store.retryLater(job.id(), "CALLBACK", describe(e), backoff(job.attempts()));
                continue;
            }
            store.reported(job.id());
        }
    }

    private static IntegrationResultRequest result(ToReport job) {
        if (job.invoice() == null) {
            return new IntegrationResultRequest(IntegrationOutcome.FAILED, job.rejectReason(), null, null, null);
        }
        byte[] document = job.document();
        return new IntegrationResultRequest(
                IntegrationOutcome.SUCCEEDED,
                null,
                job.invoice(),
                document == null ? null : Base64.getEncoder().encodeToString(document),
                document == null ? null : sha256(document));
    }

    /** 30 giây, gấp đôi sau mỗi lần, tối đa một giờ. */
    static Duration backoff(int attempts) {
        Duration delay = FIRST_DELAY.multipliedBy(1L << Math.min(Math.max(attempts, 1) - 1, 10));
        return delay.compareTo(MAX_DELAY) > 0 ? MAX_DELAY : delay;
    }

    private static String describe(RuntimeException e) {
        return e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM không có SHA-256", e);
        }
    }
}
