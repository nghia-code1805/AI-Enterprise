/**
 * Hạt nhân dùng chung của module <b>Nền tảng</b>, công khai cho mọi module khác qua named interface {@code kernel}
 * ({@code allowedDependencies = "platform :: kernel"}): chỉ chứa những kiểu nhỏ, ổn định mà mọi module cần,
 * hiện là {@link vn.mep.platform.kernel.TenantContext}.
 * <p>
 * Không đặt vào đây logic nghiệp vụ hay kiểu phụ thuộc vào {@code internal}; thứ gì cần ngoài tầm đó thì
 * đi qua {@code PlatformApi}.
 */
@NullMarked
@NamedInterface("kernel")
package vn.mep.platform.kernel;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
