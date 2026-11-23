/**
 * {@code Idempotency-Key} của {@code POST} (ADR 0014): {@code IdempotencyFilter} (một transaction bao cả request, phát
 * lại phản hồi 2xx đã lưu, 422 khi cùng khóa khác nội dung), {@code CachedBodyRequest} (body đã đọc sẵn để tính dấu vân
 * tay), cấu hình {@code mep.web.idempotency.*} và kho lưu: thực thể {@code plt.idempotency_record}, repository và
 * {@code IdempotencyStore} (khóa advisory theo {@code (tenant, người dùng, khóa)} cùng thao tác tra, lưu, xóa).
 */
@NullMarked
package vn.mep.platform.internal.web.idempotency;

import org.jspecify.annotations.NullMarked;
