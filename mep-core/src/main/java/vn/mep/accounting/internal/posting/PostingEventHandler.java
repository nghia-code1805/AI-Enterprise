package vn.mep.accounting.internal.posting;

import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import vn.mep.platform.OutboxHandler;
import vn.mep.platform.OutboxMessage;

/**
 * Handler outbox của bộ hạch toán cho một loại sự kiện (ADR 0033): mỗi loại sự kiện mang bút toán là một bean kế thừa lớp này, đặt ở
 * {@code accounting} cạnh khai báo phụ thuộc {@code <module> :: events}. Tên {@code accounting-posting-<mã sự kiện viết thường>},
 * quyền {@value PostingEngine#POST_PERMISSION}. Bean không gắn profile: core-api cũng cần danh sách để chặn khóa kỳ khi còn sự kiện
 * chưa hạch toán ({@link PostingEventCloseCheck}).
 * <p>
 * Thêm handler kế toán cho một loại sự kiện <b>đã có</b> từ bản phát hành trước thì phải dừng hết worker cũ trước khi thay node api
 * ({@code STOP_WORKERS_FIRST=1}, {@code docs/ops/trien-khai.md}).
 */
public abstract class PostingEventHandler implements OutboxHandler<JsonNode> {

    private static final Pattern EVENT_CODE = Pattern.compile("^[A-Z]{2,4}(-[A-Z]{2,6}){1,2}$");

    private final String eventType;
    private final String eventCode;
    private final PostingEngine engine;

    /**
     * @param eventType loại sự kiện outbox ({@code fin.CashReceiptApproved}…)
     * @param eventCode mã sự kiện của mục 6 ({@code FIN-RCV}…), khóa chọn quy tắc hạch toán
     */
    protected PostingEventHandler(String eventType, String eventCode, PostingEngine engine) {
        this.eventType = Objects.requireNonNull(eventType, "eventType");
        this.eventCode = Objects.requireNonNull(eventCode, "eventCode");
        this.engine = Objects.requireNonNull(engine, "engine");
        if (!EVENT_CODE.matcher(eventCode).matches()) {
            throw new IllegalArgumentException("Mã sự kiện sai dạng: " + eventCode);
        }
    }

    @Override
    public final String name() {
        return "accounting-posting-" + eventCode.toLowerCase(Locale.ROOT);
    }

    @Override
    public final String eventType() {
        return eventType;
    }

    public final String eventCode() {
        return eventCode;
    }

    @Override
    public final Class<JsonNode> payloadType() {
        return JsonNode.class;
    }

    @Override
    public final Set<String> permissions() {
        return Set.of(PostingEngine.POST_PERMISSION);
    }

    @Override
    public final void handle(OutboxMessage message, JsonNode payload) {
        engine.receive(message, eventCode, payload);
    }
}
