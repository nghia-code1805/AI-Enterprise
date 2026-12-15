/**
 * Chứng từ bù trừ công nợ ACC-NET (ADR 0034, lát 3): chứng từ {@code NETTING_VOUCHER} theo khung của {@code platform} cho cặp
 * khách hàng – nhà cung cấp có liên kết bù trừ đang hiệu lực; duyệt đủ cấp thì ghi Nợ 331 / Có 131 qua {@code GeneralLedger} và
 * khớp {@code NETTING} các khoản mở đã chọn qua {@code OpenItemBook}; sai thì lập phiếu đảo.
 */
@NullMarked
package vn.mep.accounting.internal.netting;

import org.jspecify.annotations.NullMarked;
