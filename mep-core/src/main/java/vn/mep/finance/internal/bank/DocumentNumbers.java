package vn.mep.finance.internal.bank;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tìm số phiếu thu, phiếu chi, lệnh chuyển tiền trong nội dung giao dịch. Ngân hàng hay bỏ hoặc đổi dấu gạch nên {@code PC2027000001} và
 * {@code PC 2027 000001} đều được nhận; đứng sau chữ cái hoặc trước chữ số thì không, vì đó là mã khác.
 */
final class DocumentNumbers {

    private static final Pattern NUMBER =
            Pattern.compile("(?<!\\p{L})(PT|PC|LCT)[\\s\\-._/]{0,3}(\\d{4})[\\s\\-._/]{0,3}(\\d{6})(?!\\d)");

    private DocumentNumbers() {}

    /** Các số phiếu khác nhau có trong {@code text}, viết theo dạng chuẩn {@code PC-2027-000001}. */
    static Set<String> in(String text) {
        Set<String> found = new LinkedHashSet<>();
        Matcher matcher = NUMBER.matcher(text.toUpperCase(Locale.ROOT));
        while (matcher.find()) {
            found.add(matcher.group(1) + "-" + matcher.group(2) + "-" + matcher.group(3));
        }
        return found;
    }
}
