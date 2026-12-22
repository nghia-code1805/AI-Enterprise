package vn.mep.accounting.internal.gl;

import java.time.LocalDate;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Chứng từ gốc của một khoản công nợ mở khi chứng từ ghi sổ không phải là chứng từ gốc đó: số dư đầu kỳ (ADR 0045) ghi mỗi hóa
 * đơn còn mở của hệ thống cũ thành một dòng 131/331, và khoản mở phải mang số, ngày và hạn của chính hóa đơn để theo dõi tuổi
 * nợ, không phải số và ngày của chứng từ số dư đầu kỳ.
 *
 * @param docNo   số hóa đơn gốc
 * @param docDate ngày hóa đơn gốc
 * @param dueDate hạn thanh toán, nếu có
 */
public record OpenItemOrigin(
        String docNo, LocalDate docDate, @Nullable LocalDate dueDate) {

    public OpenItemOrigin {
        Objects.requireNonNull(docNo, "docNo");
        Objects.requireNonNull(docDate, "docDate");
    }
}
