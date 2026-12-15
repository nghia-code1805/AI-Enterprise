/**
 * Bộ hạch toán theo sự kiện (ADR 0003, ADR 0033): quy tắc hạch toán có cấu trúc ({@code acc.posting_rule}), handler outbox cho
 * từng loại sự kiện ({@link vn.mep.accounting.internal.posting.PostingEventHandler}), hàng đợi của kế toán
 * ({@code acc.posting_event}) và cổng đặt "Đã ghi sổ" cho chứng từ nguồn
 * ({@link vn.mep.platform.kernel.DocumentPostingTarget}).
 */
@NullMarked
package vn.mep.accounting.internal.posting;

import org.jspecify.annotations.NullMarked;
