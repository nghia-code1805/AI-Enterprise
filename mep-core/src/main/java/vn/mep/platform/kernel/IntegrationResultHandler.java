package vn.mep.platform.kernel;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Cổng áp kết quả của một loại việc tích hợp vào chứng từ nguồn (ADR 0049): module làm chủ chứng từ cài, mỗi loại việc đúng một bean
 * (hai bean cùng loại thì lõi không khởi động). Job của {@code platform} gọi {@link #apply} dưới tenant của việc, mỗi kết quả một
 * transaction, nên module nghiệp vụ không tự viết job.
 * <p>
 * Ném {@link BusinessException} khi kết quả không áp được nữa: cả transaction rollback, việc thành {@code FAILED} kèm câu lỗi và không
 * thử lại. Mọi ngoại lệ khác là lỗi kỹ thuật: rollback, lần chạy sau thử lại, nên cài đặt phải chịu được việc chạy lại.
 *
 * @param <D> kiểu số liệu của kết quả thành công
 */
public interface IntegrationResultHandler<D> {

    /** Điều đã xảy ra với việc. */
    enum Outcome {

        /** Hệ thống ngoài đã làm xong; có {@code data}. */
        SUCCEEDED,

        /** Hệ thống ngoài từ chối dứt khoát, chắc chắn chưa làm gì. */
        REJECTED,

        /** Hết số lần gửi mà gateway chưa xác nhận đã nhận. <b>Không chắc</b> hệ thống ngoài chưa làm: kết quả thật vẫn có thể về sau. */
        UNDELIVERED
    }

    /**
     * Kết quả của một việc.
     *
     * @param error          lý do, chỉ khi không thành công
     * @param data           số liệu, chỉ khi thành công
     * @param document       tệp kèm theo, nếu có
     * @param documentSha256 SHA-256 của tệp, đã kiểm lúc nhận
     */
    record Result<D>(
            UUID jobId,
            UUID sourceDocId,
            Outcome outcome,
            @Nullable String error,
            @Nullable D data,
            byte @Nullable [] document,
            @Nullable String documentSha256) {}

    /** Loại việc, trùng {@code jobType} của {@link IntegrationJobs#create}. */
    String jobType();

    /** Kiểu số liệu của kết quả thành công (đọc từ JSON, bỏ qua trường lạ). */
    Class<D> dataType();

    /** Áp kết quả vào chứng từ, trong transaction đang chạy của tenant làm chủ việc. */
    void apply(Result<D> result);
}
