package vn.mep.platform.internal.document.fixture;

import archfixtures.ArchFixtures.FixtureDocument;

/**
 * Hợp lệ: lớp trong gói {@code vn.mep.platform.internal.document} chuyển trạng thái chứng từ thẳng bằng các hàm
 * {@code mark…}, như {@code DefaultDocumentLifecycle} làm sau khi đã kiểm trạng thái nguồn, chặn tự duyệt và cấp số.
 * {@code ArchitectureRulesTest} nạp đích danh lớp này để chứng minh quy tắc
 * {@code DOCUMENT_TRANSITIONS_ONLY_VIA_LIFECYCLE} cho phép gói đó.
 */
public final class DocumentLifecycleFixture {

    private DocumentLifecycleFixture() {}

    /** Duyệt, rồi ghi sổ với mã băm đã tính. */
    public static void approveAndPost(FixtureDocument document, String docNo, String contentHash) {
        document.markSubmitted();
        document.markApproved(docNo, null);
        document.markPosted(contentHash);
    }

    /** Trả về nháp một chứng từ đang chờ duyệt. */
    public static void returnToDraft(FixtureDocument document) {
        document.markReturnedToDraft();
    }
}
