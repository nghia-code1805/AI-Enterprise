package vn.mep.accounting.internal.vat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Tính số thuế GTGT khấu trừ cuối tháng (ACC-VAT, mục 6, ADR 0040). Lớp thuần, không truy cập dữ liệu.
 * <p>
 * Đầu vào là số dư (Nợ trừ Có) lũy kế đến cuối tháng của từng tài khoản hạch toán. Phía được khấu trừ là các tài khoản bắt đầu bằng
 * {@value #INPUT_PREFIX} có dư Nợ; phía phải nộp là các tài khoản bắt đầu bằng {@value #OUTPUT_PREFIX} (thuế GTGT đầu ra) có dư Có.
 * Số khấu trừ là số nhỏ hơn giữa hai tổng; phần còn lại của bên lớn hơn chuyển sang tháng sau (hoặc đề nghị hoàn thuế, ngoài phạm vi).
 * Chia số khấu trừ cho từng tài khoản theo thứ tự số hiệu, mỗi cặp (đầu ra, đầu vào) là một dòng chứng từ.
 */
final class VatDeduction {

    /** Tài khoản thuế GTGT được khấu trừ (1331, 1332 và tài khoản chi tiết dưới chúng). */
    static final String INPUT_PREFIX = "133";

    /** Tài khoản thuế GTGT đầu ra phải nộp (33311 và tài khoản chi tiết dưới nó); 33312 là thuế hàng nhập khẩu nộp ngay, không khấu trừ. */
    static final String OUTPUT_PREFIX = "33311";

    private VatDeduction() {}

    /**
     * Các cặp khấu trừ theo số dư {@code netByAccount} (Nợ trừ Có); rỗng khi một trong hai nhóm có tổng không đúng chiều.
     */
    static List<VatDeductionRunLine.Content> pairs(Map<String, BigDecimal> netByAccount) {
        Map<String, BigDecimal> output = new TreeMap<>();
        Map<String, BigDecimal> input = new TreeMap<>();
        BigDecimal inputTotal = BigDecimal.ZERO;
        BigDecimal outputTotal = BigDecimal.ZERO;
        for (Map.Entry<String, BigDecimal> entry : netByAccount.entrySet()) {
            String account = entry.getKey();
            BigDecimal net = entry.getValue();
            if (account.startsWith(OUTPUT_PREFIX)) {
                outputTotal = outputTotal.subtract(net);
                if (net.signum() < 0) {
                    output.put(account, net.negate());
                }
            } else if (account.startsWith(INPUT_PREFIX)) {
                inputTotal = inputTotal.add(net);
                if (net.signum() > 0) {
                    input.put(account, net);
                }
            }
        }
        // Số khấu trừ tính trên tổng của từng nhóm (tài khoản dư ngược chiều thu hẹp tổng), rồi chia cho các tài khoản
        // dư đúng chiều.
        BigDecimal remaining = inputTotal.max(BigDecimal.ZERO).min(outputTotal.max(BigDecimal.ZERO));
        if (remaining.signum() == 0) {
            return List.of();
        }
        List<VatDeductionRunLine.Content> pairs = new ArrayList<>();
        List<Map.Entry<String, BigDecimal>> outs = new ArrayList<>(output.entrySet());
        List<Map.Entry<String, BigDecimal>> ins = new ArrayList<>(input.entrySet());
        int o = 0;
        int i = 0;
        BigDecimal outLeft = outs.isEmpty() ? BigDecimal.ZERO : outs.get(0).getValue();
        BigDecimal inLeft = ins.isEmpty() ? BigDecimal.ZERO : ins.get(0).getValue();
        while (o < outs.size() && i < ins.size()) {
            BigDecimal amount = outLeft.min(inLeft).min(remaining);
            pairs.add(new VatDeductionRunLine.Content(
                    outs.get(o).getKey(), ins.get(i).getKey(), amount));
            remaining = remaining.subtract(amount);
            if (remaining.signum() == 0) {
                break;
            }
            outLeft = outLeft.subtract(amount);
            inLeft = inLeft.subtract(amount);
            if (outLeft.signum() == 0) {
                o++;
                outLeft = o < outs.size() ? outs.get(o).getValue() : BigDecimal.ZERO;
            }
            if (inLeft.signum() == 0) {
                i++;
                inLeft = i < ins.size() ? ins.get(i).getValue() : BigDecimal.ZERO;
            }
        }
        return pairs;
    }
}
