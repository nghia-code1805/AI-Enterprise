package vn.mep.testsupport.sample;

import java.util.UUID;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.PlatformApi;

/**
 * Service mẫu báo một thay đổi của change feed trong transaction của chính nó: lỗi của trigger cấp {@code seq} (khóa advisory
 * theo tenant quá {@code lock_timeout}) nổ ở <b>commit</b>, tức là lúc thoát khỏi phương thức này khi không có transaction nào
 * bao ngoài, hoặc ở commit của transaction bao request khi bộ lọc {@code Idempotency-Key} đang giữ transaction. Nạp bằng
 * {@code @Import}.
 */
@TestComponent
@Service
public class ChangeFeedProbeService {

    /** Topic của thay đổi mẫu (đúng dạng {@code <module>.<bảng>}). */
    public static final String TOPIC = "tst.probe_voucher";

    private final PlatformApi platformApi;

    ChangeFeedProbeService(PlatformApi platformApi) {
        this.platformApi = platformApi;
    }

    /** Báo thay đổi của {@code entityId} cho tenant của phiên; commit (và cấp {@code seq}) khi transaction này kết thúc. */
    @Transactional
    public void touch(UUID entityId) {
        platformApi.notifyChange(TOPIC, entityId);
    }
}
