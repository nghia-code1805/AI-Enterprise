package vn.mep.accounting.internal.posting;

import org.springframework.boot.test.context.TestComponent;

/**
 * Handler mẫu của bộ hạch toán cho loại sự kiện chỉ có ở test {@value #EVENT_TYPE}, mã {@value #EVENT_CODE}: chạy đúng đường của
 * handler thật ({@link PostingEventHandler} → {@link PostingEngine}). Nạp bằng {@code MepWorkerIntegrationTest}.
 */
@TestComponent
public class PostingProbeHandler extends PostingEventHandler {

    public static final String EVENT_TYPE = "tst.PostingProbe";

    public static final String EVENT_CODE = "TST-PRB";

    public PostingProbeHandler(PostingEngine engine) {
        super(EVENT_TYPE, EVENT_CODE, engine);
    }
}
