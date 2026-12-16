/**
 * Phiếu chi trả tiền nhà cung cấp FIN-PAY (ADR 0036): chứng từ {@code PAYMENT} (số {@code PC-<năm>-<6 chữ số>}) theo khung của
 * {@code platform}, chép bản chụp tài khoản nhận và kiểm lại lúc trình, duyệt; tài khoản nhận đổi trong 7 ngày thì thêm một cấp
 * duyệt. Duyệt đủ cấp thì phát sự kiện {@code SupplierPaymentMade}, bộ hạch toán của {@code accounting} ghi bút toán rồi đặt
 * {@code POSTED} qua {@code PaymentPostingTarget}.
 */
@NullMarked
package vn.mep.finance.internal.payment;

import org.jspecify.annotations.NullMarked;
