/**
 * Chi phí chờ phân bổ TK 242 và chạy phân bổ (ADR 0039): thẻ {@code acc.deferred_expense}, chứng từ ghi nhận
 * {@code DEFERRED_EXPENSE_RECOGNITION} (Nợ 242 / Có 331) và chứng từ chạy phân bổ {@code ALLOCATION_RUN} (ACC-ALLOC: Nợ 627, 641,
 * 642 / Có 242). Cùng khuôn với tài sản cố định ({@code internal.asset}, ADR 0038): chứng từ theo khung của {@code platform}, duyệt
 * đủ cấp thì cùng transaction ghi sổ qua {@code GeneralLedger}; phân bổ đường thẳng theo tháng.
 */
@NullMarked
package vn.mep.accounting.internal.allocation;

import org.jspecify.annotations.NullMarked;
