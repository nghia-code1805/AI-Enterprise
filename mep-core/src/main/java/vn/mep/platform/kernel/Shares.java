package vn.mep.platform.kernel;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;

/** Chia một số tiền VND nguyên theo trọng số, hết từng đồng: tổng các phần luôn đúng bằng số được chia. */
public final class Shares {

    private Shares() {}

    /**
     * Mỗi phần là phần nguyên của {@code amount × trọng số / tổng trọng số}; số đồng còn thiếu cộng mỗi phần một đồng, phần lẻ lớn trước
     * (bằng nhau thì phần đứng trước). Số âm chia như số dương rồi đổi dấu.
     *
     * @param amount  số VND nguyên
     * @param weights không âm, tổng lớn hơn 0
     */
    public static List<BigDecimal> split(BigDecimal amount, List<BigDecimal> weights) {
        BigDecimal total = weights.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.signum() <= 0) {
            throw new IllegalArgumentException("Tổng trọng số phải lớn hơn 0.");
        }
        BigDecimal positive = amount.abs();
        List<BigDecimal> shares = new ArrayList<>(weights.size());
        List<BigDecimal> fractions = new ArrayList<>(weights.size());
        BigDecimal left = positive;
        for (BigDecimal weight : weights) {
            BigDecimal[] parts = positive.multiply(weight).divideAndRemainder(total);
            BigDecimal whole = new BigDecimal(parts[0].toBigIntegerExact());
            shares.add(whole);
            fractions.add(parts[1]);
            left = left.subtract(whole);
        }
        BigInteger missing = left.toBigIntegerExact();
        IntStream.range(0, weights.size())
                .boxed()
                .sorted(Comparator.comparing(fractions::get, Comparator.reverseOrder()))
                .limit(missing.intValueExact())
                .forEach(i -> shares.set(i, shares.get(i).add(BigDecimal.ONE)));
        return amount.signum() < 0 ? shares.stream().map(BigDecimal::negate).toList() : List.copyOf(shares);
    }
}
