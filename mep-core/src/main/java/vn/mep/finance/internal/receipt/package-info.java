/**
 * Phiếu thu tiền khách hàng FIN-RCV (ADR 0035): chứng từ {@code RECEIPT} (số {@code PT-<năm>-<6 chữ số>}) theo khung của
 * {@code platform}; duyệt đủ cấp thì phát sự kiện {@code CustomerPaymentReceived}, bộ hạch toán của {@code accounting} ghi bút
 * toán rồi đặt {@code POSTED} qua {@code ReceiptPostingTarget}.
 */
@NullMarked
package vn.mep.finance.internal.receipt;

import org.jspecify.annotations.NullMarked;
