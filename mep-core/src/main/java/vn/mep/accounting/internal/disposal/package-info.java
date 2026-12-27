/**
 * Ghi giảm tài sản cố định và chi phí chờ phân bổ (ADR 0070): chứng từ {@code ASSET_DISPOSAL} cho thanh lý, nhượng bán, mất hoặc hỏng. Người
 * lập chọn thẻ, hệ thống tính số; duyệt đủ cấp thì ghi sổ qua {@code GeneralLedger} và đóng thẻ trong cùng transaction.
 */
@NullMarked
package vn.mep.accounting.internal.disposal;

import org.jspecify.annotations.NullMarked;
