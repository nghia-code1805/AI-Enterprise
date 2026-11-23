package vn.mep.testsupport;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/**
 * {@link Clock} cho test: thời điểm đặt tay được ({@link #setInstant}) hoặc tiến lên ({@link #advance}), an toàn khi
 * nhiều luồng cùng đọc và đổi. Là bean {@code @Primary} của test tích hợp nên mọi code nhận {@code Clock} (nhật ký
 * tạo/sửa, tham số pháp lý theo ngày…) đều dùng đồng hồ này. Bean dùng chung cả lượt chạy, nên trước mỗi test
 * {@code MepTestStateReset} gọi {@link #reset()} để thời điểm một test đặt không rò sang test sau; test cần mốc riêng
 * vẫn tự đặt ở đầu test.
 * <p>
 * {@link #withZone} trả về một khung nhìn khác múi giờ nhưng dùng chung nguồn thời điểm (và thời điểm khởi tạo).
 */
public final class MutableClock extends Clock {

    private final AtomicReference<Instant> now;
    private final Instant initial;
    private final ZoneId zone;

    public MutableClock(Instant initial, ZoneId zone) {
        this(
                new AtomicReference<>(Objects.requireNonNull(initial, "initial")),
                initial,
                Objects.requireNonNull(zone, "zone"));
    }

    private MutableClock(AtomicReference<Instant> now, Instant initial, ZoneId zone) {
        this.now = now;
        this.initial = initial;
        this.zone = zone;
    }

    /** Đưa đồng hồ về thời điểm lúc khởi tạo. */
    public void reset() {
        now.set(initial);
    }

    /** Đặt thời điểm hiện tại của đồng hồ. */
    public void setInstant(Instant instant) {
        now.set(Objects.requireNonNull(instant, "instant"));
    }

    /** Tiến (hoặc lùi, nếu âm) đồng hồ một khoảng thời gian. */
    public void advance(Duration duration) {
        Objects.requireNonNull(duration, "duration");
        now.updateAndGet(current -> current.plus(duration));
    }

    @Override
    public ZoneId getZone() {
        return zone;
    }

    @Override
    public Clock withZone(ZoneId newZone) {
        return new MutableClock(now, initial, Objects.requireNonNull(newZone, "zone"));
    }

    @Override
    public Instant instant() {
        return now.get();
    }
}
