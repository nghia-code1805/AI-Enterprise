package vn.mep.hr;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Tiền lương của một người bị ngân hàng trả lại, chờ phiếu thu hoàn lương (ADR 0067). Không có tên hay mã nhân viên: kế toán tiền không cần biết
 * đó là lương của ai.
 *
 * @param orgUnitId     pháp nhân trả lương
 * @param payrollNo     số bảng lương
 * @param accountSuffix bốn số cuối tài khoản nhận, để đối chiếu với sao kê
 * @param receiptId     phiếu thu đang giữ hoặc đã ghi nhận khoản này
 */
public record SalaryReturn(
        UUID payoutLineId,
        UUID orgUnitId,
        String payrollNo,
        LocalDate returnedOn,
        BigDecimal amount,
        @Nullable String accountSuffix,
        @Nullable UUID receiptId) {}
