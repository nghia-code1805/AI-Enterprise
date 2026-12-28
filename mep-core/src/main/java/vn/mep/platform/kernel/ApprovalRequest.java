package vn.mep.platform.kernel;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Một việc chờ duyệt do {@link ApprovalSource} góp vào hàng chờ.
 *
 * @param type        loại việc, chữ hoa: {@code CUSTOMER}, {@code CUSTOMER_CREDIT_LIMIT_CHANGE}…
 * @param id          id để mở và duyệt
 * @param summary     diễn giải ngắn
 * @param party       khách hàng, nhà cung cấp liên quan
 * @param amount      số tiền đề nghị; null khi việc không có số tiền
 * @param requestedBy người đề nghị
 */
public record ApprovalRequest(
        String type,
        UUID id,
        @Nullable String summary,
        @Nullable DocumentParty party,
        @Nullable BigDecimal amount,
        UUID requestedBy,
        Instant requestedAt) {}
