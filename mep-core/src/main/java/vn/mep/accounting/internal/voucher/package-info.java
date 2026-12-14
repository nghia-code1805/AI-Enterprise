/**
 * Phiếu kế toán (bút toán thủ công, ADR 0032): chứng từ {@code JOURNAL_VOUCHER} theo khung của {@code platform}, duyệt đủ cấp thì
 * ghi một bút toán {@code MANUAL} vào sổ cái qua {@code GeneralLedger} rồi chuyển {@code POSTED}; sai thì lập phiếu đảo.
 */
@NullMarked
package vn.mep.accounting.internal.voucher;

import org.jspecify.annotations.NullMarked;
