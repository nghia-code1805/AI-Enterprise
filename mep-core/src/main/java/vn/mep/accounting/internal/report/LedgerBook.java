package vn.mep.accounting.internal.report;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.platform.kernel.CursorPage;

/**
 * Một sổ kế toán lập từ sổ cái lúc xem (thiết kế GĐ 5 mục 10).
 *
 * @param formCode       mẫu số in trên sổ, như {@code S03b-DN}
 * @param companyAddress địa chỉ của pháp nhân; trống khi chưa khai hoặc doanh nghiệp có nhiều pháp nhân (sổ lập cho cả doanh nghiệp)
 * @param official       mọi kỳ trong khoảng đã khóa; chưa khóa đủ thì là số liệu tạm
 * @param account        tài khoản của sổ; trống ở S03a, S06
 * @param partner        đối tượng của S31, và của S38 khi có chọn
 * @param opening        số dư đầu kỳ, gồm số dư đầu kỳ chuyển đổi; trống ở S03a
 * @param turnover       cộng phát sinh trong khoảng, không gồm bút toán số dư đầu kỳ
 * @param closing        số dư cuối kỳ; trống ở S03a
 * @param carriedForward S03a: cộng từ đầu năm tới trước khoảng đang xem ("Số trang trước chuyển sang")
 * @param quarterToDate  S03b: cộng phát sinh từ đầu quý của ngày cuối
 * @param lines          các dòng; một trang có {@code size} dòng bút toán, dòng tách theo tài khoản đối ứng thì ra nhiều dòng hơn. Rỗng ở S06
 * @param accounts       S06: mỗi tài khoản một dòng; rỗng ở mẫu khác
 */
public record LedgerBook(
        LedgerBookForm form,
        String formCode,
        String title,
        @Nullable String companyName,
        @Nullable String companyAddress,
        LocalDate from,
        LocalDate to,
        boolean official,
        @Nullable LedgerBookAccount account,
        @Nullable LedgerBookPartner partner,
        @Nullable LedgerBookAmounts opening,
        LedgerBookAmounts turnover,
        @Nullable LedgerBookAmounts closing,
        @Nullable LedgerBookAmounts carriedForward,
        @Nullable LedgerBookAmounts quarterToDate,
        CursorPage<LedgerBookLine> lines,
        List<TrialBalanceRow> accounts) {

    public record LedgerBookAccount(String code, String name) {}

    public record LedgerBookPartner(PartnerType type, UUID id, String code, String name) {}

    /** Hai bên Nợ, Có. Số dư của 131 và 331 trên S03b, S06 có thể có cả hai bên: không bù trừ giữa các đối tượng. */
    public record LedgerBookAmounts(BigDecimal debit, BigDecimal credit) {

        static final LedgerBookAmounts ZERO = new LedgerBookAmounts(BigDecimal.ZERO, BigDecimal.ZERO);

        /** Số dư thuần đặt ở bên của nó. */
        static LedgerBookAmounts ofNet(BigDecimal net) {
            return new LedgerBookAmounts(net.max(BigDecimal.ZERO), net.negate().max(BigDecimal.ZERO));
        }

        LedgerBookAmounts plus(LedgerBookAmounts other) {
            return new LedgerBookAmounts(debit.add(other.debit), credit.add(other.credit));
        }

        BigDecimal net() {
            return debit.subtract(credit);
        }
    }

    /**
     * @param counterAccounts số hiệu tài khoản đối ứng; nhiều số hiệu khi bút toán nhiều Nợ nhiều Có nên không tách được tiền. Rỗng ở S03a
     * @param journalPage     trang của Nhật ký chung (30 dòng một trang); chỉ S03a, S03b
     * @param journalNo       số thứ tự dòng trong Nhật ký chung, đánh từ 1 mỗi năm; chỉ S03a, S03b
     * @param balance         số dư sau dòng này; trống ở S03a, S03b
     */
    public record LedgerBookLine(
            UUID lineId,
            UUID entryId,
            LocalDate entryDate,
            String docType,
            UUID docId,
            @Nullable String docNo,
            String description,
            String accountCode,
            List<String> counterAccounts,
            @Nullable Long journalPage,
            @Nullable Long journalNo,
            BigDecimal debit,
            BigDecimal credit,
            @Nullable LedgerBookAmounts balance) {}

    /** Một dòng của bảng cân đối số phát sinh. */
    public record TrialBalanceRow(
            String accountCode,
            String accountName,
            LedgerBookAmounts opening,
            LedgerBookAmounts turnover,
            LedgerBookAmounts closing) {}
}
