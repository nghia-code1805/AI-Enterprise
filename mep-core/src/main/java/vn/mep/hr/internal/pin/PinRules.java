package vn.mep.hr.internal.pin;

import java.security.SecureRandom;
import java.util.regex.Pattern;

/** PIN sáu số: sinh ngẫu nhiên và loại dãy dễ đoán. */
final class PinRules {

    private static final int LENGTH = 6;
    private static final int COUNT = 1_000_000;
    private static final Pattern SIX_DIGITS = Pattern.compile("[0-9]{" + LENGTH + "}");
    private static final SecureRandom RANDOM = new SecureRandom();

    private PinRules() {}

    static String generate() {
        String pin;
        do {
            String digits = Integer.toString(COUNT + RANDOM.nextInt(COUNT));
            pin = digits.substring(1);
        } while (!acceptable(pin));
        return pin;
    }

    /** Sáu số, không phải một số lặp lại hay dãy tăng, giảm liền nhau (123456, 987654). */
    static boolean acceptable(String pin) {
        if (!SIX_DIGITS.matcher(pin).matches()) {
            return false;
        }
        int step = pin.charAt(1) - pin.charAt(0);
        if (Math.abs(step) > 1) {
            return true;
        }
        for (int i = 2; i < LENGTH; i++) {
            if (pin.charAt(i) - pin.charAt(i - 1) != step) {
                return true;
            }
        }
        return false;
    }
}
