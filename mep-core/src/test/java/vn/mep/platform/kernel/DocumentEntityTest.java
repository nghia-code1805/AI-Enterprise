package vn.mep.platform.kernel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * {@link DocumentEntity}: vòng đời trong chính thực thể (hàm {@code mark…} chuyển sai thì {@code IllegalStateException}), hàm
 * {@code requireDraft} chặn sửa khi không còn là nháp, và định dạng số chứng từ, mã băm. Unit test thuần; luồng duyệt, cấp số
 * và chặn tự duyệt ở {@code DefaultDocumentLifecycleTest}.
 */
class DocumentEntityTest {

    private static final UUID ORG_UNIT = UUID.fromString("0193a000-0000-7000-8000-0000000000c1");
    private static final LocalDate DOC_DATE = LocalDate.of(2026, 3, 15);
    private static final String HASH = "9021c4b58a30bcb3d264aa02f704b8dfacaa6434f80d549bb6d836ff461744cf";

    /** Chứng từ thử mở các hàm bảo vệ ra để test gọi trực tiếp. */
    private static final class Doc extends DocumentEntity {

        Doc() {
            super(ORG_UNIT, DOC_DATE, RetentionClass.R10);
        }

        @Override
        public String documentType() {
            return "TEST_DOC";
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
            return Map.of();
        }

        void edit() {
            requireDraft();
        }

        void moveTo(LocalDate date) {
            changeDocDate(date);
        }

        void moveTo(UUID orgUnit) {
            changeOrgUnit(orgUnit);
        }

        void reverse(UUID original) {
            reverseOf(original);
        }
    }

    @Test
    void newDocumentIsADraftWithoutNumberRetentionOrHash() {
        Doc doc = new Doc();

        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.DRAFT);
        assertThat(doc.getOrgUnitId()).isEqualTo(ORG_UNIT);
        assertThat(doc.getDocDate()).isEqualTo(DOC_DATE);
        assertThat(doc.getRetentionClass()).isEqualTo(RetentionClass.R10);
        assertThat(doc.getDocNo()).isNull();
        assertThat(doc.getRetentionUntil()).isNull();
        assertThat(doc.getContentHash()).isNull();
        assertThat(doc.getReversalOfId()).isNull();
    }

    @Test
    void fullLifecycleFillsNumberRetentionAndHash() {
        Doc doc = new Doc();

        doc.markSubmitted();
        doc.markApproved("TD-2026-0001", LocalDate.of(2036, 12, 31));
        doc.markPosted(HASH);

        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.POSTED);
        assertThat(doc.getDocNo()).isEqualTo("TD-2026-0001");
        assertThat(doc.getRetentionUntil()).isEqualTo(LocalDate.of(2036, 12, 31));
        assertThat(doc.getContentHash()).isEqualTo(HASH);
    }

    @Test
    void draftCanBeApprovedDirectlyAndPendingCanReturnToDraft() {
        Doc direct = new Doc();
        direct.markApproved("TD-1", null);
        assertThat(direct.getStatus()).isEqualTo(DocumentStatus.APPROVED);
        assertThat(direct.getRetentionUntil()).isNull();

        Doc returned = new Doc();
        returned.markSubmitted();
        returned.markReturnedToDraft();
        assertThat(returned.getStatus()).isEqualTo(DocumentStatus.DRAFT);
    }

    @Test
    void invalidTransitionsThrowIllegalStateAndLeaveTheDocumentUnchanged() {
        Doc draft = new Doc();
        assertThatIllegalStateException().isThrownBy(draft::markReturnedToDraft);
        assertThatIllegalStateException().isThrownBy(() -> draft.markPosted(HASH));

        Doc pending = new Doc();
        pending.markSubmitted();
        assertThatIllegalStateException().isThrownBy(pending::markSubmitted);
        assertThatIllegalStateException().isThrownBy(() -> pending.markPosted(HASH));

        Doc approved = new Doc();
        approved.markApproved("TD-1", null);
        assertThatIllegalStateException().isThrownBy(approved::markSubmitted);
        assertThatIllegalStateException().isThrownBy(approved::markReturnedToDraft);
        assertThatIllegalStateException().isThrownBy(() -> approved.markApproved("TD-2", null));

        Doc posted = new Doc();
        posted.markApproved("TD-1", null);
        posted.markPosted(HASH);
        assertThatIllegalStateException().isThrownBy(posted::markSubmitted);
        assertThatIllegalStateException().isThrownBy(posted::markReturnedToDraft);
        assertThatIllegalStateException().isThrownBy(() -> posted.markApproved("TD-2", null));
        assertThatIllegalStateException().isThrownBy(() -> posted.markPosted(HASH));

        assertThat(approved.getDocNo()).isEqualTo("TD-1");
        assertThat(posted.getStatus()).isEqualTo(DocumentStatus.POSTED);
    }

    @Test
    void docNoMustBeOneToThirtyCharacters() {
        assertThatIllegalArgumentException().isThrownBy(() -> new Doc().markApproved("", null));
        assertThatIllegalArgumentException().isThrownBy(() -> new Doc().markApproved("   ", null));
        assertThatIllegalArgumentException().isThrownBy(() -> new Doc().markApproved("X".repeat(31), null));

        Doc doc = new Doc();
        doc.markApproved("X".repeat(30), null);
        assertThat(doc.getDocNo()).hasSize(30);
    }

    @Test
    void contentHashMustBeSixtyFourLowercaseHexCharacters() {
        for (String bad : new String[] {"", "abc", HASH.toUpperCase(), HASH + "0", "g".repeat(64)}) {
            Doc doc = new Doc();
            doc.markApproved("TD-1", null);
            assertThatIllegalArgumentException().isThrownBy(() -> doc.markPosted(bad));
            assertThat(doc.getStatus()).isEqualTo(DocumentStatus.APPROVED);
        }
    }

    @Test
    void editingIsAllowedOnlyWhileDraft() {
        Doc doc = new Doc();
        doc.edit();

        doc.markSubmitted();
        assertDocumentInvalidState(catchThrowable(doc::edit), "Chờ duyệt");

        doc.markApproved("TD-1", null);
        assertDocumentInvalidState(catchThrowable(doc::edit), "Đã duyệt");

        doc.markPosted(HASH);
        assertDocumentInvalidState(catchThrowable(doc::edit), "Đã ghi sổ");
    }

    @Test
    void headerFieldsAreEditableOnlyWhileDraft() {
        Doc doc = new Doc();
        UUID otherUnit = UUID.randomUUID();
        UUID original = UUID.randomUUID();

        doc.moveTo(LocalDate.of(2026, 4, 1));
        doc.moveTo(otherUnit);
        doc.reverse(original);

        assertThat(doc.getDocDate()).isEqualTo(LocalDate.of(2026, 4, 1));
        assertThat(doc.getOrgUnitId()).isEqualTo(otherUnit);
        assertThat(doc.getReversalOfId()).isEqualTo(original);

        doc.markApproved("TD-1", null);
        assertDocumentInvalidState(catchThrowable(() -> doc.moveTo(DOC_DATE)), "Đã duyệt");
        assertDocumentInvalidState(catchThrowable(() -> doc.moveTo(ORG_UNIT)), "Đã duyệt");
        assertDocumentInvalidState(catchThrowable(() -> doc.reverse(UUID.randomUUID())), "Đã duyệt");
        assertThat(doc.getDocDate()).isEqualTo(LocalDate.of(2026, 4, 1));
        assertThat(doc.getReversalOfId()).isEqualTo(original);
    }

    private static void assertDocumentInvalidState(Throwable thrown, String statusLabel) {
        assertThat(thrown).isInstanceOfSatisfying(BusinessException.class, business -> {
            assertThat(business.errorCode()).isEqualTo(DocumentErrorCode.DOCUMENT_INVALID_STATE);
            assertThat(business.detail()).contains(statusLabel);
        });
    }
}
