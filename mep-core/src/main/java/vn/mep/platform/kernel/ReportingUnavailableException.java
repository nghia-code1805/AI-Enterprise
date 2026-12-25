package vn.mep.platform.kernel;

import org.jspecify.annotations.Nullable;

/**
 * Nguồn số liệu báo cáo tạm thời không đọc được ({@link ReportingQueries}). Phần còn lại của hệ thống không bị ảnh hưởng; module
 * {@code reporting} đổi nó thành lỗi 503 của API.
 */
public class ReportingUnavailableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ReportingUnavailableException(String message, @Nullable Throwable cause) {
        super(message, cause);
    }
}
