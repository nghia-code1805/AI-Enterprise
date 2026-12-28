package vn.mep.platform.internal.document;

import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.internal.document.DocumentApprovalService.DocumentApproval;
import vn.mep.platform.internal.document.MyDocumentsService.MyDocument;
import vn.mep.platform.internal.document.MyDocumentsService.MyDocumentState;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;

/** Phần chung của mọi loại chứng từ ({@code /api/documents}, ADR 0073); chỉ đọc. */
@RestController
@Profile("api")
@RequestMapping("/api/documents")
public class DocumentDirectoryController {

    private final MyDocumentsService mine;
    private final DocumentApprovalService approvals;

    DocumentDirectoryController(MyDocumentsService mine, DocumentApprovalService approvals) {
        this.mine = mine;
        this.approvals = approvals;
    }

    /** Chứng từ tôi lập còn dở, mới sửa nhất trước; không nhận {@code sort}. */
    @GetMapping("/mine")
    public PageResult<MyDocument> myDocuments(@RequestParam MyDocumentState state, PageQuery pageQuery) {
        return PageResult.of(mine.mine(state, pageQuery.toPageable()));
    }

    /** Tôi duyệt, trả về được chứng từ này không, và vì sao. */
    @GetMapping("/{type}/{id}/approval")
    public DocumentApproval documentApproval(@PathVariable String type, @PathVariable UUID id) {
        return approvals.of(type, id);
    }
}
