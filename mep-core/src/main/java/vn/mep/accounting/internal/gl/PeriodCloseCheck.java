package vn.mep.accounting.internal.gl;

import java.time.LocalDate;
import java.util.Optional;

/**
 * Điều kiện để khóa một kỳ (ADR 0032): mỗi nguồn chứng từ của kế toán cài một bean báo còn việc dở trong khoảng ngày của kỳ
 * (phiếu kế toán chưa ghi sổ; bộ hạch toán: sự kiện lỗi của kỳ và sự kiện outbox chưa hạch toán, ADR 0033). Chạy dưới khóa dòng
 * {@code FOR UPDATE} của kỳ.
 */
public interface PeriodCloseCheck {

    /**
     * Mô tả việc còn dở trong {@code [from, to]} (ví dụ "Còn 2 phiếu kế toán chưa ghi sổ"), hoặc rỗng nếu không còn gì chặn việc
     * khóa kỳ.
     */
    Optional<String> pendingWork(LocalDate from, LocalDate to);
}
