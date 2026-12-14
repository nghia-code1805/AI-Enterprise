/**
 * Sổ cái và kỳ kế toán (ADR 0032): {@code acc.fiscal_period} (mỗi tháng một kỳ, khóa và mở lại theo thứ tự),
 * {@code acc.journal_entry}/{@code journal_line} (chỉ thêm). Mọi nguồn ghi sổ đi qua {@link vn.mep.accounting.internal.gl.GeneralLedger#post};
 * đọc sổ qua {@code /api/journal-entries}.
 */
@NullMarked
package vn.mep.accounting.internal.gl;

import org.jspecify.annotations.NullMarked;
