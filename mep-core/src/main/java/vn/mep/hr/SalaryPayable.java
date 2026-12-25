package vn.mep.hr;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Đợt chi lương hoặc tạm ứng như phiếu chi cần biết: chỉ số tổng, không có tên hay số tiền của từng người (ADR 0059).
 *
 * @param reference       số bảng lương hoặc số phiếu tạm ứng
 * @param orgUnitId       pháp nhân trả
 * @param payDate         ngày trả dự kiến của bảng lương; tạm ứng thì trống
 * @param changedAccounts số người có tài khoản nhận mới thêm hoặc mới đổi trong 7 ngày qua
 * @param partlyPaid      bảng lương đã có đợt chi trước đó nên thuế đã tính theo tháng trả đó
 * @param paymentId       phiếu chi đang giữ hoặc đã trả khoản này
 * @param paid            đã trả
 */
public record SalaryPayable(
        PayableKind kind,
        UUID id,
        String reference,
        UUID orgUnitId,
        PayMethod method,
        @Nullable LocalDate payDate,
        BigDecimal total,
        int headcount,
        int changedAccounts,
        boolean partlyPaid,
        @Nullable UUID paymentId,
        boolean paid) {}
