package vn.mep.accounting.internal.fx;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import vn.mep.masterdata.ExchangeRateInfo;
import vn.mep.platform.kernel.Amounts;

/**
 * Tính dòng của chứng từ đánh giá lại số dư ngoại tệ cuối tháng (ACC-FX, mục 6, ADR 0041 bước 4c). Lớp thuần, không truy cập dữ liệu.
 * <p>
 * Đầu vào là số dư lũy kế đến cuối tháng của từng cặp (tài khoản, ngoại tệ) trên các dòng sổ cái mang ngoại tệ: số dư ngoại tệ và số
 * dư VND của chính các dòng đó (Nợ trừ Có). Chỉ xét tài khoản khoản mục tiền tệ có số hiệu bắt đầu bằng một tiền tố trong
 * {@link #REVALUED_PREFIXES}; dòng ngoại tệ ở tài khoản khác (hàng tồn kho, TSCĐ, chi phí trả trước…) giữ nguyên giá gốc. Cặp có số dư
 * ngoại tệ hoặc số dư VND khác 0 được xét: VND đánh giá lại = làm tròn một lần (số dư ngoại tệ × tỷ giá), chênh lệch = VND đánh giá lại
 * trừ VND sổ sách. Cặp chỉ còn VND lẻ (ngoại tệ đã về 0) vì thế được đưa VND về 0. Tỷ giá là dòng gần nhất không sau ngày cuối tháng:
 * giá <b>mua</b> khi số dư ngoại tệ dư Nợ (tài sản), giá <b>bán</b> khi dư Có (nợ phải trả); số dư ngoại tệ bằng 0 thì theo dấu của
 * VND (con số không phụ thuộc lựa chọn này).
 */
final class FxRevaluation {

    /**
     * Tiền tố số hiệu của các khoản mục tiền tệ được đánh giá lại (danh sách bảo thủ, người dùng chốt 2026-12-22; ADR 0041, mục
     * "Cập nhật … bước 4c"): tiền, tiền đang chuyển, tiền gửi có kỳ hạn, trái phiếu và cho vay nắm giữ đến ngày đáo hạn, ký quỹ và nhận
     * ký quỹ, phải thu và phải trả nội bộ khác, phải thu và phải trả khác, vay và nợ thuê tài chính, trái phiếu thường. 131 và 331 chưa
     * có vì công nợ ngoại tệ chưa được hỗ trợ; 141, 1288, 334, 335, 3432 để kế toán xác nhận sau.
     */
    static final List<String> REVALUED_PREFIXES = List.of(
            "111", "112", "113", "1281", "1282", "1283", "1368", "1388", "244", "3368", "3388", "3411", "3412", "344",
            "3431");

    /** Số dư lũy kế của một cặp (tài khoản, ngoại tệ): ngoại tệ và VND, đều Nợ trừ Có. */
    record Balance(String accountCode, String currency, BigDecimal fxBalance, BigDecimal bookAmount) {

        Balance {
            Objects.requireNonNull(accountCode, "accountCode");
            Objects.requireNonNull(currency, "currency");
            Objects.requireNonNull(fxBalance, "fxBalance");
            Objects.requireNonNull(bookAmount, "bookAmount");
        }
    }

    private FxRevaluation() {}

    /** Tài khoản {@code accountCode} là khoản mục tiền tệ được đánh giá lại. */
    static boolean revalued(String accountCode) {
        return REVALUED_PREFIXES.stream().anyMatch(accountCode::startsWith);
    }

    /**
     * Dòng của chứng từ theo số dư {@code balances}, xếp theo số hiệu rồi mã ngoại tệ; {@code rates} trả tỷ giá cuối tháng của một
     * ngoại tệ (ném lỗi khi không có). Gồm cả cặp chênh lệch 0 (chứng từ ghi lại cặp đã xét và tỷ giá đã dùng).
     */
    static List<FxRevaluationRunLine.Content> lines(List<Balance> balances, Function<String, ExchangeRateInfo> rates) {
        List<Balance> considered = balances.stream()
                .filter(balance -> revalued(balance.accountCode()))
                .filter(balance -> balance.fxBalance().signum() != 0
                        || balance.bookAmount().signum() != 0)
                .sorted(Comparator.comparing(Balance::accountCode).thenComparing(Balance::currency))
                .toList();
        List<FxRevaluationRunLine.Content> lines = new ArrayList<>(considered.size());
        for (Balance balance : considered) {
            ExchangeRateInfo rate = rates.apply(balance.currency());
            int side = balance.fxBalance().signum() != 0
                    ? balance.fxBalance().signum()
                    : balance.bookAmount().signum();
            BigDecimal applied = side > 0 ? rate.buyRate() : rate.sellRate();
            BigDecimal revalued = Amounts.vndOfForeign(balance.fxBalance(), applied);
            BigDecimal book = Amounts.vnd(balance.bookAmount());
            lines.add(new FxRevaluationRunLine.Content(
                    balance.accountCode(),
                    balance.currency(),
                    balance.fxBalance(),
                    book,
                    rate.seq(),
                    rate.rateDate(),
                    rate.buyRate(),
                    rate.sellRate(),
                    applied,
                    revalued,
                    revalued.subtract(book)));
        }
        return lines;
    }

    /** Có ít nhất một cặp chênh lệch khác 0. */
    static boolean hasDifference(List<FxRevaluationRunLine.Content> lines) {
        return lines.stream().anyMatch(line -> line.difference().signum() != 0);
    }
}
