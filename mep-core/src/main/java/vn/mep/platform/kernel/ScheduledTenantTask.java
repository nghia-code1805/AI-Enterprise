package vn.mep.platform.kernel;

import java.util.Set;

/**
 * Việc chạy theo lịch của module nghiệp vụ (ADR 0064): module cài một bean {@code @Profile("worker")} cho mỗi việc, {@code platform} đặt
 * lịch theo {@code mep.jobs.<tên>.cron}, giữ khóa giữa các bản worker, ghi {@code plt.job_run} và đi qua từng doanh nghiệp đang hoạt
 * động. Module không tự dùng {@code @Scheduled}. Thiếu cron hoặc trùng tên thì worker không khởi động.
 */
public interface ScheduledTenantTask {

    /** Tên việc, chữ thường và gạch nối; dùng cho khóa, {@code plt.job_run}, số liệu và khóa cấu hình. */
    String name();

    /** Quyền việc này cần để gọi service có {@code @PreAuthorize}. */
    Set<String> permissions();

    /**
     * Làm một lô cho doanh nghiệp hiện tại, trong một transaction do {@code platform} mở; gọi lại tới khi trả 0.
     * <p>
     * Phải chọn việc theo trạng thái dữ liệu ("tới hạn mà chưa làm"), không theo "hôm nay chưa chạy": lần chạy bị lỡ thì lần sau làm bù, và
     * chạy lại không làm hai lần. Dòng không làm được phải bỏ qua ngay từ câu chọn: ném lỗi thì cả lô của doanh nghiệp này rollback và lần
     * nào cũng hỏng; các doanh nghiệp khác vẫn chạy.
     *
     * @return số việc đã làm trong lô; 0 là hết việc
     */
    int runBatch();
}
