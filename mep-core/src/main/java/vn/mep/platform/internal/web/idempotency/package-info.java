/**
 * Kho lưu phản hồi theo {@code Idempotency-Key} (ADR 0014): thực thể {@code plt.idempotency_record}, repository và
 * {@code IdempotencyStore} (khóa advisory theo {@code (tenant, người dùng, khóa)} cùng thao tác tra, lưu, xóa). Bộ
 * lọc dùng kho này làm ở mốc kế tiếp; gói này chỉ có phần lưu trữ.
 */
@NullMarked
package vn.mep.platform.internal.web.idempotency;

import org.jspecify.annotations.NullMarked;
