package vn.mep.finance.internal;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import vn.mep.finance.internal.cash.CashAccount;
import vn.mep.finance.internal.cash.CashAccountRepository;
import vn.mep.finance.internal.cash.CashKind;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.PrintText;
import vn.mep.platform.kernel.PrintedDocument;
import vn.mep.platform.kernel.PrintedDocument.Field;
import vn.mep.platform.kernel.PrintedDocument.Signature;

/** Bố cục chung của phiếu thu 01-TT và phiếu chi 02-TT: hai mẫu chỉ khác tên, người giao dịch và thứ tự ô ký. */
@Component
public class CashVoucherPrint {

    private static final String CIRCULAR =
            "(Kèm theo Thông tư số 99/2025/TT-BTC ngày 27 tháng 10 năm 2025 của Bộ trưởng Bộ Tài chính)";

    private final CashAccountRepository cashAccounts;
    private final MasterDataApi masterData;

    CashVoucherPrint(CashAccountRepository cashAccounts, MasterDataApi masterData) {
        this.cashAccounts = cashAccounts;
        this.masterData = masterData;
    }

    /** @param person nhãn của dòng người nộp hoặc người nhận tiền */
    public record Form(String code, String title, String person, List<String> signatures) {}

    /** @param reverses số của phiếu gốc khi đây là phiếu đảo */
    public record Voucher(
            UUID orgUnitId,
            UUID cashAccountId,
            String person,
            @Nullable String address,
            String reason,
            BigDecimal amount,
            @Nullable String reverses) {}

    /** @throws BusinessException {@code REFERENCE_INVALID} khi quỹ là tài khoản ngân hàng: chứng từ là giấy báo của ngân hàng */
    public PrintedDocument content(Form form, Voucher voucher) {
        CashAccount cash = cashAccounts.findById(voucher.cashAccountId()).orElseThrow();
        if (cash.getKind() != CashKind.CASH) {
            throw new BusinessException(
                    FinanceErrorCode.REFERENCE_INVALID,
                    "Chỉ in phiếu của quỹ tiền mặt; tiền qua ngân hàng đã có chứng từ của ngân hàng.");
        }
        String words = PrintText.dong(voucher.amount());
        return new PrintedDocument(
                masterData.issuerOf(voucher.orgUnitId()),
                List.of(form.code(), CIRCULAR),
                form.title(),
                voucher.reverses() == null ? List.of() : List.of("Phiếu đảo của " + voucher.reverses()),
                List.of("Nợ: ........................", "Có: ........................"),
                List.of(
                        new Field(form.person(), voucher.person()),
                        new Field("Địa chỉ", voucher.address()),
                        new Field("Lý do", voucher.reason()),
                        new Field("Số tiền", PrintText.number(voucher.amount()) + " đồng"),
                        new Field("Viết bằng chữ", words),
                        new Field("Kèm theo (số chứng từ gốc)", null)),
                null,
                List.of(),
                List.of(new Field("Đã nhận đủ số tiền (viết bằng chữ)", null)),
                form.signatures().stream().map(Signature::of).toList());
    }
}
