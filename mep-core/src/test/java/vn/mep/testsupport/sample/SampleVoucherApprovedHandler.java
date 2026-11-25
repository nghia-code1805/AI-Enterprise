package vn.mep.testsupport.sample;

import java.util.Set;
import org.springframework.boot.test.context.TestComponent;
import vn.mep.platform.OutboxHandler;
import vn.mep.platform.OutboxMessage;

/**
 * Handler outbox mẫu của loại {@code tst.SampleVoucherApproved}: mô phỏng "bộ hạch toán" ghi sổ chứng từ đã duyệt (GĐ 1). Khai
 * báo quyền {@code tst.voucher:post} và gọi {@link SampleVoucherService#post}, nên mỗi lần chạy chứng minh danh tính hệ thống
 * ({@code SystemActor}) của worker mang đúng quyền đã khai báo ở {@code @PreAuthorize}, và {@code markPosted} chạy trong
 * transaction của handler (mã băm, nhật ký thay đổi với nguồn {@code outbox:tst-sample-voucher-posting}). Nạp bằng
 * {@code MepWorkerIntegrationTest}.
 */
@TestComponent
public class SampleVoucherApprovedHandler implements OutboxHandler<SampleVoucherApproved> {

    public static final String NAME = "tst-sample-voucher-posting";

    private final SampleVoucherService service;

    public SampleVoucherApprovedHandler(SampleVoucherService service) {
        this.service = service;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String eventType() {
        return SampleVoucherService.EVENT_TYPE;
    }

    @Override
    public Class<SampleVoucherApproved> payloadType() {
        return SampleVoucherApproved.class;
    }

    @Override
    public Set<String> permissions() {
        return Set.of("tst.voucher:post");
    }

    @Override
    public void handle(OutboxMessage message, SampleVoucherApproved payload) {
        service.post(payload.voucherId());
    }
}
