/**
 * Outbox (ADR 0002, ADR 0017): {@code OutboxStore} ghi sự kiện cùng transaction với chứng từ và liệt kê ứng viên cho worker
 * qua hàm {@code SECURITY DEFINER} đa tenant. Nội bộ module <b>Nền tảng</b>; module khác chỉ dùng
 * {@code PlatformApi.publish} và {@code OutboxHandler} ở gói gốc.
 */
@NullMarked
package vn.mep.platform.internal.outbox;

import org.jspecify.annotations.NullMarked;
