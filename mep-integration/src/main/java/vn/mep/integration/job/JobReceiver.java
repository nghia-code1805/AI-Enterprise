package vn.mep.integration.job;

import java.util.Set;
import java.util.UUID;

/**
 * Bên nhận một hoặc vài loại việc tích hợp. Mỗi loại đúng một bên nhận; hai bên cùng nhận một loại thì gateway không khởi động. Nhận việc
 * chỉ là ghi vào database của gateway, hệ thống ngoài được gọi sau.
 */
public interface JobReceiver {

    /** Các loại việc nhận, theo {@link vn.mep.contracts.integration.IntegrationJobTypes}. */
    Set<String> jobTypes();

    /**
     * Ghi việc đã nhận.
     *
     * @param payload nội dung JSON theo loại việc
     * @return {@code false} khi đã có việc này (lõi gửi lại): nội dung lần đầu được giữ
     */
    boolean receive(UUID id, UUID tenantId, String jobType, String payload);
}
