package vn.mep.platform.internal.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.internal.json.PlatformJson;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.RetentionClass;
import vn.mep.platform.kernel.StepUp;
import vn.mep.platform.kernel.TenantContext;

/**
 * {@link DefaultDocumentLifecycle} với điểm mở rộng giả (mục 12.2, ADR 0017): gửi duyệt, duyệt nhiều cấp, chặn người lập tự
 * duyệt, cấp số và hạn lưu <b>chỉ lúc duyệt</b>, trả về nháp, ghi sổ kèm mã băm, và hành vi mặc định khi chưa cài bộ cấp số (503).
 * Unit test thuần: không Spring, không database; việc bắt buộc có transaction ({@code MANDATORY}) kiểm ở
 * {@code DocumentLifecycleIT}.
 */
class DefaultDocumentLifecycleTest {

    private static final UUID TENANT = UUID.fromString("0193a000-0000-7000-8000-00000000000a");
    private static final UUID OTHER_TENANT = UUID.fromString("0193a000-0000-7000-8000-00000000000b");
    private static final UUID CREATOR = UUID.fromString("0193a000-0000-7000-8000-0000000000a1");
    private static final UUID APPROVER = UUID.fromString("0193a000-0000-7000-8000-0000000000a2");
    private static final UUID SECOND_APPROVER = UUID.fromString("0193a000-0000-7000-8000-0000000000a3");
    private static final UUID ORG_UNIT = UUID.fromString("0193a000-0000-7000-8000-0000000000c1");
    private static final LocalDate DOC_DATE = LocalDate.of(2026, 3, 15);

    private final RecordingAllocator allocator = new RecordingAllocator();
    private final ScriptedFlow flow = new ScriptedFlow();
    private final ContentHasher hasher = new ContentHasher(new PlatformJson());

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    // Lịch sử rỗng (mock trả danh sách rỗng): các test này chỉ kiểm vòng đời; tách nhiệm theo lịch sử có test riêng.
    private final jakarta.persistence.EntityManager entityManager =
            org.mockito.Mockito.mock(jakarta.persistence.EntityManager.class);
    private final DocumentEventStore events = org.mockito.Mockito.mock(DocumentEventStore.class);
    private final SeparationExceptionStore exceptions = org.mockito.Mockito.mock(SeparationExceptionStore.class);
    private final StepUp stepUp = org.mockito.Mockito.mock(StepUp.class);
    private final vn.mep.platform.internal.setting.TenantSettingService settings =
            org.mockito.Mockito.mock(vn.mep.platform.internal.setting.TenantSettingService.class);

    @Test
    void submitWithApprovalRequiredGoesPending() {
        TestDocument document = savedDraft();
        flow.onSubmit(ApprovalOutcome.PENDING);

        DocumentStatus status = inTenant(() -> lifecycle().submit(document));

        assertThat(status).isEqualTo(DocumentStatus.PENDING_APPROVAL);
        assertThat(document.getStatus()).isEqualTo(DocumentStatus.PENDING_APPROVAL);
        // Số chỉ cấp khi duyệt: chờ duyệt vẫn chưa có số và chưa có hạn lưu.
        assertThat(document.getDocNo()).isNull();
        assertThat(document.getRetentionUntil()).isNull();
        assertThat(allocator.calls).isEmpty();
    }

    @Test
    void submitWithoutApprovalIsApprovedWithNumberAndRetention() {
        TestDocument document = savedDraft();
        flow.onSubmit(ApprovalOutcome.APPROVED);

        DocumentStatus status = inTenant(() -> lifecycle().submit(document));

        assertThat(status).isEqualTo(DocumentStatus.APPROVED);
        assertThat(document.getDocNo()).isEqualTo("TD-2026-0001");
        assertThat(document.getRetentionUntil()).isEqualTo(LocalDate.of(2036, 12, 31));
        assertThat(allocator.calls).containsExactly(new Allocation(TENANT, "TEST_DOC", DOC_DATE));
    }

    @Test
    void permanentRetentionApprovesWithoutDeadline() {
        TestDocument document = savedDraft(RetentionClass.PERM);
        flow.onSubmit(ApprovalOutcome.APPROVED);

        inTenant(() -> lifecycle().submit(document));

        assertThat(document.getStatus()).isEqualTo(DocumentStatus.APPROVED);
        assertThat(document.getRetentionUntil()).isNull();
    }

    @Test
    void approvalByAnotherUserAllocatesNumberAndSetsRetention() {
        TestDocument document = pending();
        flow.onApprove(ApprovalOutcome.APPROVED);

        DocumentStatus status = asUser(APPROVER, () -> lifecycle().approve(document));

        assertThat(status).isEqualTo(DocumentStatus.APPROVED);
        assertThat(document.getDocNo()).isEqualTo("TD-2026-0001");
        assertThat(document.getRetentionUntil()).isEqualTo(LocalDate.of(2036, 12, 31));
        // Bộ cấp số nhận ngày chứng từ (không phải ngày hệ thống) và tenant của phiên.
        assertThat(allocator.calls).containsExactly(new Allocation(TENANT, "TEST_DOC", DOC_DATE));
        assertThat(flow.approvers).containsExactly(APPROVER);
    }

    @Test
    void creatorCannotApprove() {
        TestDocument document = pending();
        flow.onApprove(ApprovalOutcome.APPROVED);

        Throwable thrown =
                catchThrowable(() -> asUser(CREATOR, () -> lifecycle().approve(document)));

        assertThat(thrown).isInstanceOfSatisfying(BusinessException.class, business -> {
            assertThat(business.errorCode()).isEqualTo(DocumentErrorCode.SELF_APPROVAL);
            assertThat(business.errorCode().httpStatus()).isEqualTo(403);
        });
        // Bị chặn trước khi hỏi luồng duyệt và trước khi cấp số: chứng từ không đổi.
        assertThat(document.getStatus()).isEqualTo(DocumentStatus.PENDING_APPROVAL);
        assertThat(document.getDocNo()).isNull();
        assertThat(flow.approvers).isEmpty();
        assertThat(allocator.calls).isEmpty();
    }

    @Test
    void multiStepApprovalStaysPendingUntilLastStep() {
        TestDocument document = pending();
        flow.onApprove(ApprovalOutcome.PENDING);
        flow.onApprove(ApprovalOutcome.APPROVED);

        DocumentStatus afterFirst = asUser(APPROVER, () -> lifecycle().approve(document));

        assertThat(afterFirst).isEqualTo(DocumentStatus.PENDING_APPROVAL);
        assertThat(document.getStatus()).isEqualTo(DocumentStatus.PENDING_APPROVAL);
        assertThat(document.getDocNo()).isNull();
        assertThat(allocator.calls).isEmpty();

        DocumentStatus afterLast = asUser(SECOND_APPROVER, () -> lifecycle().approve(document));

        assertThat(afterLast).isEqualTo(DocumentStatus.APPROVED);
        assertThat(document.getDocNo()).isEqualTo("TD-2026-0001");
        assertThat(allocator.calls).hasSize(1);
        assertThat(flow.approvers).containsExactly(APPROVER, SECOND_APPROVER);
    }

    @Test
    void approvingADraftIsInvalidState() {
        TestDocument document = savedDraft();

        Throwable thrown =
                catchThrowable(() -> asUser(APPROVER, () -> lifecycle().approve(document)));

        assertInvalidState(thrown, "Chờ duyệt");
        assertThat(document.getStatus()).isEqualTo(DocumentStatus.DRAFT);
        assertThat(allocator.calls).isEmpty();
    }

    @Test
    void submittingANonDraftIsInvalidState() {
        TestDocument document = pending();

        Throwable thrown = catchThrowable(() -> inTenant(() -> lifecycle().submit(document)));

        assertInvalidState(thrown, "Nháp");
        assertThat(document.getStatus()).isEqualTo(DocumentStatus.PENDING_APPROVAL);
    }

    @Test
    void returnToDraftFromPending() {
        TestDocument document = pending();

        DocumentStatus status = inTenant(() -> lifecycle().returnToDraft(document, "Sai số tiền"));

        assertThat(status).isEqualTo(DocumentStatus.DRAFT);
        assertThat(document.getStatus()).isEqualTo(DocumentStatus.DRAFT);
        assertThat(document.getDocNo()).isNull();
        assertThat(allocator.calls).isEmpty();
    }

    @Test
    void returnToDraftNeedsACommentAndChangesNothingWithout() {
        TestDocument document = pending();

        for (String missing : new String[] {null, "", "   \t "}) {
            Throwable thrown = catchThrowable(() -> inTenant(() -> lifecycle().returnToDraft(document, missing)));

            assertThat(thrown).isInstanceOfSatisfying(BusinessException.class, business -> {
                assertThat(business.errorCode()).isEqualTo(CommonErrorCode.VALIDATION);
                assertThat(business.violations())
                        .extracting(violation -> violation.field())
                        .containsExactly("comment");
            });
        }
        assertThat(document.getStatus()).isEqualTo(DocumentStatus.PENDING_APPROVAL);
        verify(events, never()).record(any(), any(), any(), any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void commentIsTrimmedAndRecordedOnEveryDecision() {
        TestDocument draft = savedDraft();
        flow.onSubmit(ApprovalOutcome.PENDING);
        inTenant(() -> lifecycle().submit(draft, "  Nhờ duyệt gấp  "));
        verify(events)
                .record(
                        eq(TENANT),
                        eq("TEST_DOC"),
                        any(),
                        eq(DocumentAction.SUBMIT),
                        isNull(),
                        any(),
                        eq("Nhờ duyệt gấp"),
                        eq(false));

        TestDocument toReturn = pending();
        inTenant(() -> lifecycle().returnToDraft(toReturn, "  Sai đơn giá dòng 2 "));
        verify(events)
                .record(
                        eq(TENANT),
                        eq("TEST_DOC"),
                        any(),
                        eq(DocumentAction.RETURN),
                        isNull(),
                        any(),
                        eq("Sai đơn giá dòng 2"),
                        eq(false));

        TestDocument toApprove = pending();
        asUser(APPROVER, () -> lifecycle().approve(toApprove, " Đã đối chiếu hợp đồng ", null));
        verify(events)
                .record(
                        eq(TENANT),
                        eq("TEST_DOC"),
                        any(),
                        eq(DocumentAction.APPROVE),
                        any(),
                        eq(APPROVER),
                        eq("Đã đối chiếu hợp đồng"),
                        eq(false));
    }

    @Test
    void blankCommentOnSubmitAndApproveIsRecordedAsNone() {
        TestDocument draft = savedDraft();
        flow.onSubmit(ApprovalOutcome.PENDING);
        inTenant(() -> lifecycle().submit(draft, "   "));
        verify(events)
                .record(
                        eq(TENANT),
                        eq("TEST_DOC"),
                        any(),
                        eq(DocumentAction.SUBMIT),
                        isNull(),
                        any(),
                        isNull(),
                        eq(false));

        TestDocument toApprove = pending();
        asUser(APPROVER, () -> lifecycle().approve(toApprove));
        verify(events)
                .record(
                        eq(TENANT),
                        eq("TEST_DOC"),
                        any(),
                        eq(DocumentAction.APPROVE),
                        any(),
                        eq(APPROVER),
                        isNull(),
                        eq(false));
    }

    @Test
    void commentLongerThanLimitIsRejectedBeforeAnythingElse() {
        TestDocument document = pending();
        String exactly = "ý".repeat(DocumentLifecycle.MAX_COMMENT_LENGTH);
        String tooLong = exactly + "!";

        flow.onApprove(ApprovalOutcome.APPROVED);
        assertThat(asUser(APPROVER, () -> lifecycle().approve(document, exactly, null)))
                .isEqualTo(DocumentStatus.APPROVED);

        TestDocument other = pending();
        Throwable thrown =
                catchThrowable(() -> asUser(APPROVER, () -> lifecycle().approve(other, tooLong, null)));
        assertThat(thrown).isInstanceOfSatisfying(BusinessException.class, business -> {
            assertThat(business.errorCode()).isEqualTo(CommonErrorCode.VALIDATION);
            assertThat(business.violations())
                    .extracting(violation -> violation.field())
                    .containsExactly("comment");
        });
        assertThat(other.getStatus()).isEqualTo(DocumentStatus.PENDING_APPROVAL);
    }

    @Test
    void invalidCommentIsRejectedBeforeStateAndBeforeLockingTheDocument() {
        // Chứng từ nháp: nếu kiểm trạng thái trước thì ra DOCUMENT_INVALID_STATE (409) thay vì VALIDATION (400).
        TestDocument draft = savedDraft();
        String tooLong = "x".repeat(DocumentLifecycle.MAX_COMMENT_LENGTH + 1);

        for (Runnable call : List.<Runnable>of(
                () -> lifecycle().returnToDraft(draft, null),
                () -> lifecycle().submit(draft, tooLong),
                () -> lifecycle().approve(draft, tooLong, null))) {
            Throwable thrown = catchThrowable(() -> asUser(APPROVER, () -> {
                call.run();
                return null;
            }));
            assertThat(thrown)
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            business -> assertThat(business.errorCode()).isEqualTo(CommonErrorCode.VALIDATION));
        }
        verify(entityManager, never()).lock(any(), any());
    }

    @Test
    void commentLimitCountsCodePoints() {
        TestDocument document = pending();
        flow.onApprove(ApprovalOutcome.APPROVED);
        String emoji = Character.toString(0x1F600).repeat(DocumentLifecycle.MAX_COMMENT_LENGTH);

        assertThat(asUser(APPROVER, () -> lifecycle().approve(document, emoji, null)))
                .isEqualTo(DocumentStatus.APPROVED);
    }

    @Test
    void commentDoesNotReplaceTheExceptionReason() {
        TestDocument document = pending();
        UUID id = document.requireId();
        when(events.history("TEST_DOC", id))
                .thenReturn(List.of(
                        new DocumentEvent(DocumentAction.EDIT, null, APPROVER, java.time.Instant.EPOCH, null, false)));

        Throwable thrown =
                catchThrowable(() -> asUser(APPROVER, () -> lifecycle().approve(document, "Ý kiến", null)));

        // Không có ngoại lệ thì xung đột bị từ chối, ý kiến không thay được lý do ngoại lệ.
        assertThat(thrown)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        business -> assertThat(business.errorCode()).isEqualTo(DocumentErrorCode.SEPARATION_VIOLATION));
        verify(events, never())
                .record(any(), any(), any(), eq(DocumentAction.APPROVE), any(), any(), any(), anyBoolean());
    }

    @Test
    void historyMapsEveryEventIncludingExceptionFlag() {
        TestDocument document = savedDraft();
        UUID id = document.requireId();
        java.time.Instant t = java.time.Instant.parse("2026-12-10T01:02:03Z");
        when(events.history("TEST_DOC", id))
                .thenReturn(List.of(
                        new DocumentEvent(DocumentAction.SUBMIT, null, CREATOR, t, "Nhờ duyệt", false),
                        new DocumentEvent(DocumentAction.APPROVE, 1, APPROVER, t.plusSeconds(60), null, true)));

        var history = inTenant(() -> lifecycle().history(document));

        assertThat(history).hasSize(2);
        assertThat(history.get(0).action()).isEqualTo(vn.mep.platform.DocumentHistoryEntry.Action.SUBMIT);
        assertThat(history.get(0).comment()).isEqualTo("Nhờ duyệt");
        assertThat(history.get(1).levelNo()).isEqualTo(1);
        assertThat(history.get(1).separationException()).isTrue();
        assertThat(history.get(1).actorId()).isEqualTo(APPROVER);
    }

    @Test
    void historyActionsMirrorTheInternalEnum() {
        assertThat(java.util.Arrays.stream(vn.mep.platform.DocumentHistoryEntry.Action.values())
                        .map(Enum::name))
                .containsExactly(java.util.Arrays.stream(DocumentAction.values())
                        .map(Enum::name)
                        .toArray(String[]::new));
    }

    @Test
    void returnToDraftFromDraftOrApprovedIsInvalidState() {
        TestDocument draft = savedDraft();
        TestDocument approved = approved();

        assertInvalidState(
                catchThrowable(() -> inTenant(() -> lifecycle().returnToDraft(draft, "Lý do"))), "Chờ duyệt");
        assertInvalidState(
                catchThrowable(() -> inTenant(() -> lifecycle().returnToDraft(approved, "Lý do"))), "Chờ duyệt");
        assertThat(approved.getStatus()).isEqualTo(DocumentStatus.APPROVED);
    }

    @Test
    void markPostedSetsHashAndRequiresApproved() {
        TestDocument document = approved();
        String expected = hasher.sha256Hex(document.contentForHash());

        // Không có người dùng đăng nhập (worker): ghi sổ vẫn chạy.
        DocumentStatus status = inTenant(() -> lifecycle().markPosted(document));

        assertThat(status).isEqualTo(DocumentStatus.POSTED);
        assertThat(document.getContentHash()).isEqualTo(expected).matches("[0-9a-f]{64}");

        // Đã ghi sổ rồi thì không ghi sổ lại; nháp và chờ duyệt cũng không ghi sổ được.
        assertInvalidState(catchThrowable(() -> inTenant(() -> lifecycle().markPosted(document))), "Đã duyệt");
        assertInvalidState(catchThrowable(() -> inTenant(() -> lifecycle().markPosted(savedDraft()))), "Đã duyệt");
        assertInvalidState(catchThrowable(() -> inTenant(() -> lifecycle().markPosted(pending()))), "Đã duyệt");
        assertThat(document.getContentHash()).isEqualTo(expected);
    }

    @Test
    void unconfiguredNumberingIsUnavailable() {
        TestDocument document = pending();
        // Không đăng ký bộ cấp số nào: lõi dùng bản mặc định từ chối cấp số. Luồng mặc định là một cấp duyệt.
        DefaultDocumentLifecycle withDefaults = new DefaultDocumentLifecycle(
                providerOf(DocumentNumberAllocator.class, null),
                providerOf(ApprovalFlowResolver.class, null),
                hasher,
                events,
                exceptions,
                settings,
                entityManager,
                providerOf(StepUp.class, stepUp));

        Throwable thrown = catchThrowable(() -> asUser(APPROVER, () -> withDefaults.approve(document)));

        assertThat(thrown).isInstanceOfSatisfying(BusinessException.class, business -> {
            assertThat(business.errorCode()).isEqualTo(DocumentErrorCode.NUMBERING_UNAVAILABLE);
            assertThat(business.errorCode().httpStatus()).isEqualTo(503);
        });
        // Không cấp được số thì chứng từ không được duyệt.
        assertThat(document.getStatus()).isEqualTo(DocumentStatus.PENDING_APPROVAL);
        assertThat(document.getDocNo()).isNull();
    }

    @Test
    void defaultFlowNeedsOneApprovalAfterSubmit() {
        TestDocument document = savedDraft();
        DefaultDocumentLifecycle withDefaults = new DefaultDocumentLifecycle(
                providerOf(DocumentNumberAllocator.class, allocator),
                providerOf(ApprovalFlowResolver.class, null),
                hasher,
                events,
                exceptions,
                settings,
                entityManager,
                providerOf(StepUp.class, stepUp));

        assertThat(inTenant(() -> withDefaults.submit(document))).isEqualTo(DocumentStatus.PENDING_APPROVAL);
        assertThat(asUser(APPROVER, () -> withDefaults.approve(document))).isEqualTo(DocumentStatus.APPROVED);
        assertThat(document.getDocNo()).isEqualTo("TD-2026-0001");
    }

    @Test
    void approveWithoutUserFails() {
        TestDocument document = pending();

        Throwable thrown = catchThrowable(() -> inTenant(() -> lifecycle().approve(document)));

        assertThat(thrown).isInstanceOf(IllegalStateException.class).hasMessageContaining("người dùng đăng nhập");
        assertThat(document.getStatus()).isEqualTo(DocumentStatus.PENDING_APPROVAL);
        assertThat(allocator.calls).isEmpty();
    }

    /** Bốn thao tác của khung, mỗi thao tác kèm chứng từ ở trạng thái nguồn hợp lệ của nó. */
    private record Operation(
            String name,
            Supplier<TestDocument> documentInSourceState,
            BiFunction<DefaultDocumentLifecycle, TestDocument, DocumentStatus> run) {}

    private List<Operation> operations() {
        return List.of(
                new Operation("submit", this::savedDraft, (lifecycle, document) -> lifecycle.submit(document)),
                new Operation("approve", this::pending, (lifecycle, document) -> lifecycle.approve(document)),
                new Operation(
                        "returnToDraft",
                        this::pending,
                        (lifecycle, document) -> lifecycle.returnToDraft(document, "Lý do")),
                new Operation("markPosted", this::approved, (lifecycle, document) -> lifecycle.markPosted(document)));
    }

    @Test
    void documentMustBeSavedBeforeItChangesState() {
        for (Operation operation : operations()) {
            TestDocument unsaved = unsavedLike(operation.documentInSourceState().get());

            assertThatIllegalStateException()
                    .as(operation.name())
                    .isThrownBy(() -> asUser(APPROVER, () -> operation.run().apply(lifecycle(), unsaved)))
                    .withMessageContaining("chưa được lưu");
        }
    }

    @Test
    void documentOfAnotherTenantIsRejectedByEveryOperation() {
        for (Operation operation : operations()) {
            TestDocument document = operation.documentInSourceState().get();
            ReflectionTestUtils.setField(document, "tenantId", OTHER_TENANT);
            DocumentStatus before = document.getStatus();

            assertThatIllegalStateException()
                    .as(operation.name())
                    .isThrownBy(() -> asUser(APPROVER, () -> operation.run().apply(lifecycle(), document)))
                    .withMessageContaining("chéo tenant");
            assertThat(document.getStatus()).as(operation.name()).isEqualTo(before);
        }
        assertThat(allocator.calls).isEmpty();
    }

    /**
     * Transaction chỉ đọc không flush: đổi trạng thái chỉ đổi bộ nhớ còn database giữ nguyên mà không báo lỗi, nên cả bốn thao
     * tác từ chối ngay, chứng từ không đổi, chưa cấp số.
     */
    @Test
    void readOnlyTransactionIsRejectedByEveryOperation() {
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);
        try {
            for (Operation operation : operations()) {
                TestDocument document = operation.documentInSourceState().get();
                DocumentStatus before = document.getStatus();

                assertThatIllegalStateException()
                        .as(operation.name())
                        .isThrownBy(() -> asUser(APPROVER, () -> operation.run().apply(lifecycle(), document)))
                        .withMessageContaining("chỉ đọc");
                assertThat(document.getStatus()).as(operation.name()).isEqualTo(before);
            }
        } finally {
            TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
        }
        assertThat(allocator.calls).isEmpty();
    }

    /** Cùng trạng thái, cùng tenant nhưng chưa có id và người lập: như thực thể vừa `new` chưa lưu. */
    private static TestDocument unsavedLike(TestDocument saved) {
        ReflectionTestUtils.setField(saved, "id", null);
        ReflectionTestUtils.setField(saved, "createdBy", null);
        ReflectionTestUtils.setField(saved, "tenantId", null);
        return saved;
    }

    @Test
    void documentTypeMustMatchTheFormat() {
        TestDocument document = new TestDocument(DOC_DATE, RetentionClass.R10, "bad type");
        saved(document);

        assertThatIllegalArgumentException()
                .isThrownBy(() -> inTenant(() -> lifecycle().submit(document)))
                .withMessageContaining("Mã loại chứng từ");
    }

    // ---- dựng chứng từ ở từng trạng thái ----

    private TestDocument savedDraft() {
        return savedDraft(RetentionClass.R10);
    }

    private TestDocument savedDraft(RetentionClass retentionClass) {
        return saved(new TestDocument(DOC_DATE, retentionClass));
    }

    private TestDocument pending() {
        TestDocument document = savedDraft();
        document.markSubmitted();
        return document;
    }

    private TestDocument approved() {
        TestDocument document = pending();
        document.markApproved("TD-2026-0099", LocalDate.of(2036, 12, 31));
        return document;
    }

    /** Giả lập thực thể đã lưu: Hibernate và auditing đặt {@code id}, {@code tenantId}, {@code createdBy} lúc lưu. */
    private static TestDocument saved(TestDocument document) {
        ReflectionTestUtils.setField(document, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(document, "tenantId", TENANT);
        ReflectionTestUtils.setField(document, "createdBy", CREATOR);
        return document;
    }

    // ---- ngữ cảnh chạy ----

    private DefaultDocumentLifecycle lifecycle() {
        return new DefaultDocumentLifecycle(
                providerOf(DocumentNumberAllocator.class, allocator),
                providerOf(ApprovalFlowResolver.class, flow),
                hasher,
                events,
                exceptions,
                settings,
                entityManager,
                providerOf(StepUp.class, stepUp));
    }

    /** Chạy dưới tenant của chứng từ, không có người dùng đăng nhập (như worker). */
    private static <T> T inTenant(Supplier<T> action) {
        return TenantContext.callAs(TENANT, TenantContext.SYSTEM_USER_ID, action);
    }

    /** Chạy dưới tenant và người dùng đăng nhập {@code userId}. */
    private static <T> T asUser(UUID userId, Supplier<T> action) {
        CurrentUser user = new CurrentUser(userId, TENANT, "user", "user", Set.of());
        SecurityContextHolder.getContext().setAuthentication(new MepAuthenticationToken(user));
        return TenantContext.callAs(TENANT, userId, action);
    }

    private static <T> ObjectProvider<T> providerOf(Class<T> type, T bean) {
        StaticListableBeanFactory factory = new StaticListableBeanFactory();
        if (bean != null) {
            factory.addBean(type.getSimpleName(), bean);
        }
        return factory.getBeanProvider(type);
    }

    private static void assertInvalidState(Throwable thrown, String expectedStateLabel) {
        assertThat(thrown).isInstanceOfSatisfying(BusinessException.class, business -> {
            assertThat(business.errorCode()).isEqualTo(DocumentErrorCode.DOCUMENT_INVALID_STATE);
            assertThat(business.errorCode().httpStatus()).isEqualTo(409);
            assertThat(business.detail()).contains(expectedStateLabel);
        });
    }

    // ---- điểm mở rộng giả ----

    private record Allocation(UUID tenantId, String documentType, LocalDate docDate) {}

    /** Ghi lại mọi lần cấp số và trả {@code TD-<năm>-000n}. */
    private static final class RecordingAllocator implements DocumentNumberAllocator {

        final List<Allocation> calls = new ArrayList<>();

        @Override
        public String allocate(UUID tenantId, String documentType, String numberPrefix, LocalDate docDate) {
            calls.add(new Allocation(tenantId, documentType, docDate));
            return "TD-" + docDate.getYear() + "-" + String.format("%04d", calls.size());
        }
    }

    /** Luồng duyệt theo kịch bản: mỗi lần hỏi lấy kết quả kế tiếp trong hàng đợi (hết thì {@code PENDING}). */
    private static final class ScriptedFlow implements ApprovalFlowResolver {

        private final Deque<ApprovalOutcome> submitOutcomes = new ArrayDeque<>();
        private final Deque<ApprovalOutcome> approveOutcomes = new ArrayDeque<>();
        final List<UUID> approvers = new ArrayList<>();

        void onSubmit(ApprovalOutcome outcome) {
            submitOutcomes.add(outcome);
        }

        void onApprove(ApprovalOutcome outcome) {
            approveOutcomes.add(outcome);
        }

        @Override
        public ApprovalOutcome onSubmit(DocumentRef ref) {
            return next(submitOutcomes);
        }

        @Override
        public ApprovalOutcome onApprove(DocumentRef ref, UUID approverId) {
            approvers.add(approverId);
            return next(approveOutcomes);
        }

        @Override
        public ApprovalFlows load(Set<String> flowTypes) {
            return ApprovalStep::withoutFlow;
        }

        private static ApprovalOutcome next(Deque<ApprovalOutcome> outcomes) {
            ApprovalOutcome outcome = outcomes.poll();
            return outcome == null ? ApprovalOutcome.PENDING : outcome;
        }
    }

    /** Chứng từ thử: kế thừa khung, nội dung băm là vài cột cố định. */
    private static final class TestDocument extends DocumentEntity {

        private final String type;

        TestDocument(LocalDate docDate, RetentionClass retentionClass) {
            this(docDate, retentionClass, "TEST_DOC");
        }

        TestDocument(LocalDate docDate, RetentionClass retentionClass, String type) {
            super(ORG_UNIT, docDate, retentionClass);
            this.type = type;
        }

        @Override
        public String documentType() {
            return type;
        }

        @Override
        public String numberPrefix() {
            return "FX";
        }

        @Override
        public String permissionBase() {
            return "tst.fixture";
        }

        @Override
        public Object contentForHash() {
            Map<String, Object> content = new LinkedHashMap<>();
            content.put("docDate", getDocDate());
            content.put("docNo", getDocNo());
            content.put("orgUnitId", getOrgUnitId());
            return content;
        }
    }
}
