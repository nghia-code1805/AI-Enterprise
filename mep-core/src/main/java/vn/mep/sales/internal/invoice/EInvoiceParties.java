package vn.mep.sales.internal.invoice;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.mep.contracts.integration.EInvoiceIssueRequest;
import vn.mep.masterdata.CustomerBillingInfo;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.LegalEntityInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.sales.internal.SalesErrorCode;

/** Người bán, người mua và mặt hàng như hóa đơn điện tử cần, đọc từ dữ liệu chủ hiện tại; gọi trong transaction đang chạy. */
@Component
public class EInvoiceParties {

    private final MasterDataApi masterData;

    EInvoiceParties(MasterDataApi masterData) {
        this.masterData = masterData;
    }

    /** Mặt hàng in trên hóa đơn; {@code unit} là tên đơn vị cơ sở. */
    public record Item(String code, String name, String unit) {}

    /**
     * Pháp nhân bán hàng của đơn vị.
     *
     * @throws BusinessException {@code INVOICE_INVALID} khi pháp nhân chưa có mã số thuế (hóa đơn GTGT bắt buộc)
     */
    public EInvoiceIssueRequest.Party seller(UUID orgUnitId) {
        LegalEntityInfo seller = masterData
                .legalEntityOf(orgUnitId)
                .orElseThrow(() -> new IllegalStateException("Không có đơn vị " + orgUnitId));
        if (seller.taxCode() == null) {
            throw new BusinessException(
                    SalesErrorCode.INVOICE_INVALID,
                    "Hóa đơn bán không hợp lệ.",
                    List.of(new FieldViolation(
                            "orgUnitId",
                            "Pháp nhân " + seller.name()
                                    + " chưa có mã số thuế; khai mã số thuế ở cây tổ chức trước.")));
        }
        return new EInvoiceIssueRequest.Party(seller.name(), seller.taxCode(), seller.address());
    }

    /**
     * Người mua trên một hóa đơn đã phát hành: bản chụp lúc gửi, hoặc với hóa đơn phát hành trước khi có bản chụp thì thông tin khách hàng ở
     * ngày hóa đơn (ADR 0069).
     */
    public EInvoiceIssueRequest.Party buyerOf(SalesInvoice invoice) {
        String name = invoice.getBuyerName();
        if (name != null) {
            return new EInvoiceIssueRequest.Party(name, invoice.getBuyerTaxCode(), invoice.getBuyerAddress());
        }
        LocalDate issued = invoice.getEinvoiceDate();
        if (issued == null) {
            return buyer(invoice.getCustomerId());
        }
        CustomerBillingInfo then = masterData
                .customerBillingAt(invoice.getCustomerId(), issued)
                .orElseThrow(() -> new IllegalStateException("Không có khách hàng " + invoice.getCustomerId()));
        return new EInvoiceIssueRequest.Party(then.name(), then.taxCode(), then.address());
    }

    public EInvoiceIssueRequest.Party buyer(UUID customerId) {
        CustomerBillingInfo buyer = customer(customerId);
        return new EInvoiceIssueRequest.Party(buyer.name(), buyer.taxCode(), buyer.address());
    }

    public Item item(UUID itemId) {
        ItemInfo item =
                masterData.item(itemId).orElseThrow(() -> new IllegalStateException("Không có mặt hàng " + itemId));
        return new Item(
                item.code(), item.name(), masterData.uomName(item.baseUomId()).orElse(""));
    }

    CustomerBillingInfo customer(UUID customerId) {
        return masterData
                .customerBilling(customerId)
                .orElseThrow(() -> new IllegalStateException("Không có khách hàng " + customerId));
    }
}
