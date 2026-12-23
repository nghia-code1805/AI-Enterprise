package vn.mep.contracts.integration;

/** Kết quả cuối của một việc tích hợp mà gateway ghi về lõi (ADR 0049). */
public enum IntegrationOutcome {

    /** Hệ thống ngoài đã làm xong. */
    SUCCEEDED,

    /**
     * Hệ thống ngoài <b>từ chối dứt khoát</b>: chắc chắn chưa làm gì, nên lõi được tạo việc mới khi người dùng gửi lại. Lỗi mập mờ
     * (timeout, mất kết nối) không bao giờ thành kết quả này: gateway thử lại cho tới khi biết chắc.
     */
    FAILED
}
