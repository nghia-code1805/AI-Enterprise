package vn.mep.platform.internal.integration;

/** Trạng thái của một việc tích hợp ({@code plt.integration_job.status}). */
public enum IntegrationJobStatus {
    /** Chờ gửi sang gateway (lần đầu hoặc chờ thử lại). */
    PENDING,
    /** Worker đang gọi gateway; quá {@code next_attempt_at} thì coi như kẹt và được gửi lại. */
    SENDING,
    /** Gateway đã nhận, chờ kết quả. */
    SENT,
    /** Đã áp kết quả thành công vào chứng từ. */
    SUCCEEDED,
    /** Bị từ chối, không gửi được sau đủ số lần, hoặc kết quả không áp được. */
    FAILED
}
