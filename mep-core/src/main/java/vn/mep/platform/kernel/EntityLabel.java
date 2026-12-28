package vn.mep.platform.kernel;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Mã và tên của một bản ghi, để giao diện hiện thay cho id (ADR 0072). Không mang dữ liệu nào khác: ai trong doanh nghiệp cũng tra
 * được.
 *
 * @param code     mã; null với loại không có mã, như người dùng
 * @param inactive đã ngừng dùng hoặc đã hủy
 */
public record EntityLabel(UUID id, @Nullable String code, String name, boolean inactive) {}
