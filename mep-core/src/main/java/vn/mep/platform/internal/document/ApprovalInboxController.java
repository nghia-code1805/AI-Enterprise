package vn.mep.platform.internal.document;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.internal.document.ApprovalInboxService.ApprovalInbox;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/** Hàng chờ duyệt của tôi ({@code /api/approvals/inbox}, ADR 0073); chỉ đọc. */
@RestController
@Profile("api")
@RequestMapping("/api/approvals/inbox")
public class ApprovalInboxController {

    private static final int MAX_LIMIT = 200;

    private final ApprovalInboxService service;

    ApprovalInboxController(ApprovalInboxService service) {
        this.service = service;
    }

    /** Số việc chờ tôi, cho con số trên menu; {@code more} là còn nữa. */
    public record ApprovalInboxCount(int count, boolean more) {}

    /** Việc tôi duyệt được ngay, cũ nhất trước; {@code limit} từ 1 đến 200. */
    @GetMapping
    public ApprovalInbox approvalInbox(@RequestParam(defaultValue = "50") int limit) {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Tham số hàng chờ không hợp lệ.",
                    java.util.List.of(new FieldViolation("limit", "phải từ 1 đến " + MAX_LIMIT)));
        }
        return service.inbox(limit);
    }

    @GetMapping("/count")
    public ApprovalInboxCount approvalInboxCount() {
        ApprovalInbox inbox = service.inbox(0);
        return new ApprovalInboxCount(inbox.total(), inbox.more());
    }
}
