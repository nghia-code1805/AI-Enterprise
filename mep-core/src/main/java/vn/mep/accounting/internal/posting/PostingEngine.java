package vn.mep.accounting.internal.posting;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.LedgerPosting;
import vn.mep.accounting.internal.gl.LedgerSource;
import vn.mep.accounting.internal.openitem.OpenItemBook;
import vn.mep.platform.OutboxMessage;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Bộ hạch toán theo sự kiện (ADR 0003, ADR 0033): đọc các trường chung của sự kiện, chọn quy tắc theo mã sự kiện và ngày chứng từ,
 * dựng dòng, kiểm như lúc ghi sổ, ghi bút toán qua {@link GeneralLedger#post}, đặt chứng từ nguồn sang {@code POSTED} qua cổng của
 * module nguồn, và ghi kết quả vào hàng đợi {@code acc.posting_event} — tất cả trong transaction của người gọi.
 * <p>
 * <b>Lỗi nghiệp vụ không ném ra:</b> nội dung sai, thiếu quy tắc, Nợ ≠ Có, tài khoản không hạch toán được, đối tượng hay đơn vị không
 * dùng được, kỳ không mở thành dòng {@code ERROR} rồi transaction vẫn commit (outbox đặt sự kiện {@code DONE}, kế toán xử lý ở hàng
 * đợi). Phần kiểm chỉ đọc và không ném lỗi nghiệp vụ qua proxy transaction ({@link GeneralLedger#problemsOf}), nên transaction không
 * bị đánh dấu rollback. Lỗi ở phần ghi (sau khi kiểm đã qua) là lỗi kỹ thuật: ném ra để outbox thử lại.
 */
@Component
public class PostingEngine {

    /** Quyền của bộ hạch toán: handler outbox khai báo, kế toán cần để hạch toán lại. */
    public static final String POST_PERMISSION = "accounting.posting-event:post";

    static final String TOPIC = "acc.posting_event";

    private final PostingEventRepository events;
    private final PostingRuleRepository rules;
    private final GeneralLedger ledger;
    private final OpenItemBook openItems;
    private final PostingTargets targets;
    private final PlatformApi platform;
    private final Map<String, PostingFollowUp> followUps = new HashMap<>();

    PostingEngine(
            PostingEventRepository events,
            PostingRuleRepository rules,
            GeneralLedger ledger,
            OpenItemBook openItems,
            PostingTargets targets,
            PlatformApi platform,
            ObjectProvider<PostingFollowUp> followUps) {
        this.events = events;
        this.rules = rules;
        this.ledger = ledger;
        this.openItems = openItems;
        this.targets = targets;
        this.platform = platform;
        followUps.stream().forEach(followUp -> {
            if (this.followUps.put(followUp.eventCode(), followUp) != null) {
                throw new IllegalStateException("Hai PostingFollowUp cùng mã sự kiện " + followUp.eventCode());
            }
        });
    }

    /**
     * Nhận một sự kiện từ outbox. Sự kiện đã có dòng trong hàng đợi (handler chạy lại sau khi đã commit) thì không làm gì: một sự kiện
     * không bao giờ được hạch toán hai lần.
     *
     * @return dòng của hàng đợi ({@code POSTED} hoặc {@code ERROR})
     */
    @PreAuthorize("hasAuthority('accounting.posting-event:post')")
    @Transactional(propagation = Propagation.MANDATORY)
    public PostingEvent receive(OutboxMessage message, String eventCode, JsonNode payload) {
        Optional<PostingEvent> existing = events.findByEventId(message.eventId());
        if (existing.isPresent()) {
            return existing.get();
        }
        PostingEvent row = new PostingEvent(message.eventId(), message.eventType(), eventCode, payload.toString());
        attempt(row, payload);
        PostingEvent saved = events.saveAndFlush(row);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    /**
     * Một lần hạch toán dòng {@code row} (mới nhận, hoặc đang hạch toán lại): đặt {@code POSTED} kèm bút toán, hoặc {@code ERROR}
     * kèm mã và lý do. Người gọi đang trong transaction và đã kiểm quyền; người gọi lưu {@code row}.
     */
    void attempt(PostingEvent row, JsonNode payload) {
        PostingEnvelope envelope;
        try {
            envelope = PostingEnvelope.parse(payload);
        } catch (PostingFailure failure) {
            row.failed(failure.errorCode().code(), failure.detail(), null);
            return;
        }
        row.describe(envelope);
        UUID reversed = envelope.reversedDocumentId();
        if (reversed != null) {
            reverse(row, envelope, payload, reversed);
            return;
        }
        List<PostingRule> applicable =
                rules.findApplicable(row.getEventCode(), envelope.docDate(), PageRequest.of(0, 1));
        if (applicable.isEmpty()) {
            row.failed(
                    AccountingErrorCode.POSTING_RULE_NOT_FOUND.code(),
                    "Chưa có quy tắc hạch toán đang dùng cho " + row.getEventCode() + " có hiệu lực ở ngày "
                            + envelope.docDate() + ".",
                    null);
            return;
        }
        PostingRule rule = applicable.get(0);
        UUID ruleId = rule.requireId();
        List<LedgerLine> lines;
        try {
            lines = PostingRuleEvaluator.evaluate(rule.lineSpecs(), payload);
        } catch (PostingFailure failure) {
            row.failed(failure.errorCode().code(), failure.detail(), ruleId);
            return;
        }
        Optional<BusinessException> problem = ledger.problemsOfEvent(envelope.orgUnitId(), envelope.docDate(), lines);
        if (problem.isPresent()) {
            row.failed(problem.get().errorCode().code(), describe(problem.get()), ruleId);
            return;
        }
        PostingFollowUp followUp = followUps.get(row.getEventCode());
        if (blocked(row, followUp, envelope, payload, ruleId)) {
            return;
        }
        UUID entryId = ledger.post(new LedgerPosting(
                envelope.orgUnitId(),
                envelope.docDate(),
                LedgerSource.EVENT,
                envelope.documentType(),
                envelope.documentId(),
                envelope.docNo(),
                row.getEventId(),
                null,
                description(row, envelope),
                lines,
                envelope.dueDate()));
        if (followUp != null) {
            followUp.apply(envelope, payload, entryId);
        }
        targets.markPosted(envelope.documentType(), envelope.documentId());
        row.posted(entryId, ruleId);
    }

    /**
     * Chứng từ đảo (ADR 0067): bút toán là ảnh đổi bên của bút toán chứng từ gốc, không tra quy tắc. Công nợ mà chứng từ gốc đã đóng mở
     * lại trong {@link OpenItemBook#posted}. Chứng từ thay thế (ADR 0069) đi cùng đường, trừ hai điểm: ghi nhớ nó thay chứng từ gốc trước khi
     * ghi sổ, và không đặt nó sang {@code POSTED} vì đó là việc của bút toán của chính nó.
     */
    private void reverse(PostingEvent row, PostingEnvelope envelope, JsonNode payload, UUID reversedDocumentId) {
        Optional<UUID> original = ledger.entryOf(LedgerSource.EVENT, envelope.documentType(), reversedDocumentId);
        if (original.isEmpty()) {
            row.failed(
                    AccountingErrorCode.REVERSAL_BLOCKED.code(),
                    "Chứng từ gốc chưa có bút toán trong sổ cái: hạch toán chứng từ gốc trước, rồi chạy lại.",
                    null);
            return;
        }
        List<LedgerLine> lines = ledger.mirrorOf(original.get());
        Optional<BusinessException> problem =
                ledger.problemsOfReversal(envelope.orgUnitId(), envelope.docDate(), lines);
        if (problem.isPresent()) {
            row.failed(problem.get().errorCode().code(), describe(problem.get()), null);
            return;
        }
        List<UUID> manual = openItems.lockAndFindManualClearings(original.get());
        if (!manual.isEmpty()) {
            row.failed(
                    AccountingErrorCode.REVERSAL_BLOCKED.code(),
                    "Công nợ của chứng từ gốc đang được khớp tay hoặc bù trừ ở " + manual.size()
                            + " lần khớp. Hủy các lần khớp đó rồi hạch toán lại.",
                    null);
            return;
        }
        PostingFollowUp followUp = followUps.get(row.getEventCode());
        if (blocked(row, followUp, envelope, payload, null)) {
            return;
        }
        if (envelope.replacesOriginal()) {
            openItems.recordReplacement(envelope.documentType(), reversedDocumentId, envelope.documentId());
        }
        UUID entryId = ledger.post(new LedgerPosting(
                envelope.orgUnitId(),
                envelope.docDate(),
                LedgerSource.EVENT,
                envelope.documentType(),
                envelope.documentId(),
                envelope.docNo(),
                row.getEventId(),
                original.get(),
                description(row, envelope),
                lines));
        if (followUp != null) {
            followUp.apply(envelope, payload, entryId);
        }
        if (!envelope.replacesOriginal()) {
            targets.markPosted(envelope.documentType(), envelope.documentId());
        }
        row.posted(entryId, null);
    }

    /** Việc làm thêm của loại sự kiện chưa làm được thì dòng thành {@code ERROR}. */
    private static boolean blocked(
            PostingEvent row,
            @Nullable PostingFollowUp followUp,
            PostingEnvelope envelope,
            JsonNode payload,
            @Nullable UUID ruleId) {
        Optional<BusinessException> problem =
                followUp == null ? Optional.empty() : followUp.problemsOf(envelope, payload);
        problem.ifPresent(error -> row.failed(error.errorCode().code(), describe(error), ruleId));
        return problem.isPresent();
    }

    private static String describe(FieldViolation violation) {
        Matcher line = LINE_FIELD.matcher(violation.field());
        return line.matches()
                ? "Dòng " + (Integer.parseInt(line.group(1)) + 1) + ": " + violation.message()
                : violation.message();
    }

    private static String description(PostingEvent row, PostingEnvelope envelope) {
        String description = envelope.description();
        if (description != null) {
            return description;
        }
        String docNo = envelope.docNo();
        return docNo == null ? row.getEventCode() : row.getEventCode() + " " + docNo;
    }

    private static final Pattern LINE_FIELD = Pattern.compile("lines\\[(\\d+)].*");

    /** Lý do của lỗi kèm từng chỗ sai, viết để kế toán đọc: "Dòng 2: …" là dòng thứ hai của bút toán đã dựng. */
    private static String describe(BusinessException problem) {
        List<FieldViolation> violations = problem.violations();
        if (violations.isEmpty()) {
            return problem.detail();
        }
        return problem.detail() + " "
                + violations.stream().map(PostingEngine::describe).collect(Collectors.joining("; ", "(", ")"));
    }
}
