package vn.mep.finance.internal.payment;

import org.jspecify.annotations.Nullable;
import vn.mep.hr.PayableKind;

/**
 * Loại phiếu chi, không đổi sau khi lập (ADR 0059). {@code SUPPLIER} phát FIN-PAY, {@code CUSTOMER_REFUND} phát FIN-CUS-REF
 * (ADR 0069), {@code TAX} phát FIN-TAX (ADR 0071), bốn loại còn lại phát FIN-SAL.
 */
public enum PaymentKind {
    SUPPLIER(null),
    /** Trả một đợt chi lương. */
    SALARY(PayableKind.SALARY),
    SALARY_ADVANCE(PayableKind.SALARY_ADVANCE),
    /** Nộp bảo hiểm và kinh phí công đoàn của một tháng lương. */
    INSURANCE(null),
    /** Nộp thuế TNCN của một tháng lương. */
    INCOME_TAX(null),
    /** Trả lại tiền cho khách hàng. */
    CUSTOMER_REFUND(null),
    /** Nộp thuế, trừ thuế TNCN. */
    TAX(null);

    private final @Nullable PayableKind payable;

    PaymentKind(@Nullable PayableKind payable) {
        this.payable = payable;
    }

    /** Loại khoản phải trả ở {@code hr}; trống khi phiếu không trỏ tới khoản nào. */
    public @Nullable PayableKind payable() {
        return payable;
    }

    /** Trả cho đối tác bên ngoài: có thể có tài khoản nhận chép từ dữ liệu chủ. */
    public boolean toPartner() {
        return this == SUPPLIER || this == CUSTOMER_REFUND;
    }

    /** Trả theo số {@code hr} giữ: lương, tạm ứng, bảo hiểm, thuế TNCN. */
    boolean fromPayroll() {
        return !toPartner() && this != TAX;
    }

    boolean isContribution() {
        return this == INSURANCE || this == INCOME_TAX;
    }
}
