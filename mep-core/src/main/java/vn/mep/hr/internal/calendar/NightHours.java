package vn.mep.hr.internal.calendar;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalTime;
import vn.mep.platform.kernel.Amounts;

/** Độ dài ca và phần ca nằm trong giờ ban đêm; thuần Java. */
public final class NightHours {

    /** Giờ làm việc ban đêm từ 22 giờ đến 6 giờ (Bộ luật Lao động 2019, Điều 106): khung giờ, không phải mức tiền hay tỷ lệ. */
    private static final int NIGHT_START = 22 * 60;

    private static final int NIGHT_END = 6 * 60;
    private static final int DAY = 24 * 60;

    private NightHours() {}

    /** Số phút từ giờ vào đến giờ ra; giờ ra không sau giờ vào là ca qua nửa đêm. */
    static int lengthMinutes(LocalTime start, LocalTime end) {
        int minutes = (int) Duration.between(start, end).toMinutes();
        return minutes > 0 ? minutes : minutes + DAY;
    }

    /** Phút thứ {@code minute}, kể từ 0 giờ của một ngày bất kỳ, nằm trong giờ ban đêm. */
    public static boolean isNight(int minute) {
        int ofDay = Math.floorMod(minute, DAY);
        return ofDay >= NIGHT_START || ofDay < NIGHT_END;
    }

    /** Số giờ của ca nằm trong 22:00–06:00. */
    static BigDecimal within(LocalTime start, LocalTime end) {
        int from = start.getHour() * 60 + start.getMinute();
        int to = from + lengthMinutes(start, end);
        int minutes = overlap(from, to, NIGHT_START - DAY, NIGHT_END)
                + overlap(from, to, NIGHT_START, NIGHT_END + DAY)
                + overlap(from, to, NIGHT_START + DAY, NIGHT_END + 2 * DAY);
        return Amounts.divide(BigDecimal.valueOf(minutes), BigDecimal.valueOf(60), Amounts.QUANTITY_SCALE);
    }

    private static int overlap(int from, int to, int nightFrom, int nightTo) {
        return Math.max(0, Math.min(to, nightTo) - Math.max(from, nightFrom));
    }
}
