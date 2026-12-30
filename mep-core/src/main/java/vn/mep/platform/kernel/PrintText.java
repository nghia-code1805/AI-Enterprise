package vn.mep.platform.kernel;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Số, ngày và số tiền bằng chữ theo cách viết Việt Nam, cho bản in chứng từ (ADR 0075). */
public final class PrintText {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final BigInteger THOUSAND = BigInteger.valueOf(1000);
    private static final String[] DIGITS = {"không", "một", "hai", "ba", "bốn", "năm", "sáu", "bảy", "tám", "chín"};
    private static final String[] GROUPS = {"", " nghìn", " triệu"};

    private PrintText() {}

    /** Dấu chấm ngăn nghìn, dấu phẩy thập phân, bỏ số 0 thừa: {@code 1.234,5}. */
    public static String number(BigDecimal value) {
        DecimalFormatSymbols symbols = new DecimalFormatSymbols(Locale.ROOT);
        symbols.setGroupingSeparator('.');
        symbols.setDecimalSeparator(',');
        return new DecimalFormat("#,##0.####", symbols).format(value);
    }

    public static String day(LocalDate date) {
        return DAY.format(date);
    }

    /** Số tiền bằng chữ: {@code 1050000} là "Một triệu không trăm năm mươi nghìn đồng". Nhận số nguyên không âm. */
    public static String dong(BigDecimal amount) {
        BigInteger value = amount.toBigIntegerExact();
        if (value.signum() < 0) {
            throw new IllegalArgumentException("Số tiền bằng chữ không nhận số âm: " + amount);
        }
        String words = value.signum() == 0 ? DIGITS[0] : words(value);
        return Character.toUpperCase(words.charAt(0)) + words.substring(1) + " đồng";
    }

    /** Đọc theo nhóm chín chữ số: phần trước "tỷ" lại đọc như một số, nên 10^15 là "một triệu tỷ". */
    private static String words(BigInteger value) {
        BigInteger[] parts = value.divideAndRemainder(BigInteger.TEN.pow(9));
        boolean high = parts[0].signum() > 0;
        String low = parts[1].signum() == 0 ? "" : belowBillion(parts[1], high);
        return high ? (words(parts[0]) + " tỷ " + low).strip() : low;
    }

    /** @param following có phần lớn hơn đứng trước, nên nhóm đầu phải đọc đủ cả hàng trăm */
    private static String belowBillion(BigInteger value, boolean following) {
        List<String> spoken = new ArrayList<>();
        BigInteger rest = value;
        for (int group = 0; group < GROUPS.length; group++) {
            BigInteger[] parts = rest.divideAndRemainder(THOUSAND);
            rest = parts[0];
            int three = parts[1].intValueExact();
            if (three > 0) {
                spoken.addFirst(threeDigits(three, following || rest.signum() > 0) + GROUPS[group]);
            }
        }
        return String.join(" ", spoken);
    }

    private static String threeDigits(int value, boolean following) {
        int hundreds = value / 100;
        int tens = value / 10 % 10;
        int units = value % 10;
        List<String> words = new ArrayList<>();
        boolean spokenHundreds = hundreds > 0 || following;
        if (spokenHundreds) {
            words.add(DIGITS[hundreds] + " trăm");
        }
        if (tens == 1) {
            words.add("mười");
        } else if (tens > 1) {
            words.add(DIGITS[tens] + " mươi");
        } else if (units > 0 && spokenHundreds) {
            words.add("lẻ");
        }
        if (units == 1 && tens > 1) {
            words.add("mốt");
        } else if (units == 5 && tens > 0) {
            words.add("lăm");
        } else if (units > 0) {
            words.add(DIGITS[units]);
        }
        return String.join(" ", words);
    }
}
