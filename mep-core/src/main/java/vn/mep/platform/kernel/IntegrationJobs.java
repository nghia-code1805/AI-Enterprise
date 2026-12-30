package vn.mep.platform.kernel;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * Cổng để module nghiệp vụ gửi một việc sang hệ thống ngoài qua integration-gateway (ADR 0049). {@code platform} cài: việc ghi vào
 * {@code plt.integration_job} <b>trong transaction đang chạy</b> của chứng từ (mất theo khi rollback), worker gửi đi sau đó. Kết quả
 * về qua {@link IntegrationResultHandler} của loại việc.
 */
public interface IntegrationJobs {

    /**
     * Tạo một việc mới. Loại việc phải có {@link IntegrationResultHandler}; mỗi chứng từ tối đa một việc chưa xong của một loại.
     *
     * @param jobType       loại việc, ví dụ {@code EINVOICE_ISSUE}
     * @param sourceDocType loại chứng từ nguồn ({@code DocumentEntity.documentType()})
     * @param sourceDocId   id chứng từ nguồn
     * @param payload       nội dung gửi đi, tự đủ (gateway không đọc ngược dữ liệu của lõi)
     * @return id của việc, cũng là khóa idempotency gửi sang gateway
     */
    UUID create(String jobType, String sourceDocType, UUID sourceDocId, Object payload);

    /**
     * Gửi lại một việc đã {@code FAILED}. Bị hệ thống ngoài <b>từ chối dứt khoát</b> thì tạo việc mới với {@code payload} mới. Chưa có
     * kết quả nào (không gửi tới được gateway) thì đặt lại <b>chính việc cũ</b> và giữ nội dung cũ: gateway có thể đã nhận nó, tạo việc
     * mới sẽ làm hai lần ở hệ thống ngoài.
     *
     * @return id của việc sẽ được gửi (id cũ hoặc id mới)
     * @throws BusinessException {@code CONFLICT} khi việc không còn ở {@code FAILED} hoặc kết quả của nó vừa về mà chưa áp
     */
    UUID resend(UUID jobId, Object payload);

    /**
     * Khóa việc tới hết transaction và trả lời: hệ thống ngoài đã <b>từ chối dứt khoát</b> nó và kết quả đó đã áp. Căn cứ để hủy chứng từ
     * (ADR 0069): {@code false} gồm cả "chưa gửi tới nơi", khi đó hệ thống ngoài có thể đã làm xong mà lõi chưa biết.
     */
    boolean lockRejected(UUID jobId);

    /**
     * Trong các việc này, việc nào đã bị hệ thống ngoài <b>từ chối dứt khoát</b>, cùng luật với {@link #lockRejected} nhưng chỉ đọc: để màn
     * hình phân biệt "bị từ chối" với "chưa gửi tới nơi". Quyết định vẫn phải qua {@link #lockRejected}.
     */
    Set<UUID> rejected(Collection<UUID> jobIds);
}
