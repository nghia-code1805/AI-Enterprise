package vn.mep.masterdata;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.DataScope;
import vn.mep.platform.kernel.PrintedDocument;

/**
 * API công khai của module <b>Dữ liệu chủ</b>: module khác chỉ được dùng interface này
 * và các kiểu trong gói {@code events}, không chạm vào {@code internal}.
 * <p>
 * Thêm dần theo nhu cầu của module dùng. Dự kiến cung cấp thêm:
 * <ul>
 *   <li>tra cứu tổ chức, mặt hàng, kho và vị trí;</li>
 *   <li>nhóm hạch toán của mặt hàng (để chọn TK 152/153/155/156);</li>
 *   <li>quy đổi đơn vị tính.</li>
 * </ul>
 * Đơn vị tổ chức đã tra được qua {@code vn.mep.platform.kernel.OrgUnitDirectory} (masterdata cài).
 * <p>
 * Các hàm đọc dưới RLS nên chỉ thấy dữ liệu của tenant hiện tại; tham gia transaction đang chạy (ngoài transaction thì tự mở
 * một transaction) và đọc kèm khóa chia sẻ ({@code FOR SHARE}) giữ tới hết transaction của người gọi, để việc ngừng dùng bản ghi
 * không lọt giữa lúc kiểm và lúc ghi.
 */
public interface MasterDataApi {

    /** Khách hàng có trong tenant hiện tại và đang {@code ACTIVE} (đã duyệt, chưa ngừng dùng). */
    boolean customerUsable(UUID customerId);

    /** Nhà cung cấp có trong tenant hiện tại và đang {@code ACTIVE} (đã duyệt, chưa ngừng dùng). */
    boolean supplierUsable(UUID supplierId);

    /**
     * Khách hàng có trong tenant hiện tại, ở mọi trạng thái (không khóa dòng). Chỉ dùng khi tham chiếu đã được ghi trước đó và
     * chỉ được lặp lại, như dòng của bút toán đảo (ADR 0032); tham chiếu mới luôn dùng {@link #customerUsable}.
     */
    boolean customerExists(UUID customerId);

    /** Như {@link #customerExists} cho nhà cung cấp. */
    boolean supplierExists(UUID supplierId);

    /**
     * Số ngày được nợ của nhà cung cấp ({@code md.supplier.payment_term_days}), ở mọi trạng thái, không khóa dòng: hạn trả của
     * hóa đơn mua vào là ngày hóa đơn cộng số ngày này (GĐ 2 mục 5.1). Không có nhà cung cấp thì rỗng.
     */
    Optional<Integer> supplierPaymentTermDays(UUID supplierId);

    /**
     * Hạn mức công nợ phải thu của khách hàng ({@code md.customer.credit_limit}, VND; 0 là không cho nợ), ở mọi trạng thái,
     * không khóa dòng: đơn bán đọc sau {@link #customerUsable}, khóa chia sẻ của dòng khách hàng giữ tới hết transaction nên việc
     * đổi hạn mức xếp hàng sau đơn đang kiểm (ADR 0047). Không có khách hàng thì rỗng.
     */
    Optional<BigDecimal> customerCreditLimit(UUID customerId);

    /**
     * Thông tin khách hàng để lập hóa đơn bán (tên, mã số thuế, địa chỉ, số ngày được nợ), ở mọi trạng thái, không khóa dòng
     * (GĐ 2 mục 6.5). Không có khách hàng thì rỗng.
     */
    Optional<CustomerBillingInfo> customerBilling(UUID customerId);

    /**
     * Như {@link #customerBilling} nhưng tên và mã số thuế là của đầu ngày {@code date}: đề nghị sửa thông tin được duyệt từ ngày đó trở đi
     * bị bỏ qua (ADR 0069). Địa chỉ và số ngày được nợ vẫn là hiện tại. Dùng cho hóa đơn phát hành trước khi hóa đơn giữ bản chụp người mua.
     */
    Optional<CustomerBillingInfo> customerBillingAt(UUID customerId, LocalDate date);

    /** Mã và tên khách hàng, ở mọi trạng thái, không khóa dòng: đầu sổ chi tiết công nợ. Không có khách hàng thì rỗng. */
    Optional<PartnerInfo> customer(UUID customerId);

    /** Như {@link #customer} cho nhà cung cấp. */
    Optional<PartnerInfo> supplier(UUID supplierId);

    /** Tên, mã số thuế, địa chỉ khách hàng để in, ở mọi trạng thái, không khóa dòng. Không có khách hàng thì rỗng. */
    Optional<PartnerContact> customerContact(UUID customerId);

    /** Như {@link #customerContact} cho nhà cung cấp. */
    Optional<PartnerContact> supplierContact(UUID supplierId);

    /**
     * Pháp nhân đứng đầu nhánh cây tổ chức chứa {@code orgUnitId}: người bán trên hóa đơn điện tử. Không có đơn vị thì rỗng.
     */
    Optional<LegalEntityInfo> legalEntityOf(UUID orgUnitId);

    /** Pháp nhân duy nhất đang hoạt động của doanh nghiệp; chưa có, hoặc có từ hai trở lên, thì rỗng. */
    Optional<LegalEntityInfo> onlyLegalEntity();

    /**
     * Doanh nghiệp in ở đầu chứng từ của đơn vị {@code orgUnitId} (ADR 0075): pháp nhân đứng đầu nhánh của nó, bộ phận là chính nó. Đơn vị
     * không thuộc pháp nhân nào thì lấy pháp nhân duy nhất đang hoạt động, không có nữa thì chỉ in tên đơn vị.
     */
    PrintedDocument.Issuer issuerOf(UUID orgUnitId);

    /** Địa chỉ của đơn vị, hoặc của cấp trên gần nhất có khai địa chỉ; chưa cấp nào khai thì rỗng. */
    Optional<String> addressOf(UUID orgUnitId);

    /** Tên đơn vị tính ở mọi trạng thái (in trên hóa đơn). Không có đơn vị tính thì rỗng. */
    Optional<String> uomName(UUID uomId);

    /**
     * Id của khách hàng có mã {@code code} (không phân biệt hoa thường) trong tenant hiện tại, ở mọi trạng thái trừ
     * bản nháp đã hủy (đã nhả mã), không khóa dòng. Dùng cho mẫu nhập ghi mã thay cho id (số dư đầu kỳ, ADR 0045); người gọi vẫn kiểm {@link #customerUsable} trước khi
     * ghi.
     */
    Optional<UUID> customerIdByCode(String code);

    /** Như {@link #customerIdByCode} cho nhà cung cấp. */
    Optional<UUID> supplierIdByCode(String code);

    /**
     * Id của mặt hàng có mã {@code code} (không phân biệt hoa thường) ở mọi trạng thái, không khóa dòng: cho tệp nhập ghi mã thay cho
     * id (ADR 0030). Người gọi đọc {@link #item} để biết còn dùng không.
     */
    Optional<UUID> itemIdByCode(String code);

    /** Như {@link #itemIdByCode} cho kho. */
    Optional<UUID> warehouseIdByCode(String code);

    /** Như {@link #itemIdByCode} cho vị trí trong một kho. */
    Optional<UUID> locationIdByCode(UUID warehouseId, String code);

    /** Như {@link #itemIdByCode} cho đơn vị tính. */
    Optional<UUID> uomIdByCode(String code);

    /** Nhóm hạch toán của nhiều mặt hàng trong một truy vấn, không khóa dòng (báo cáo, đối chiếu). Id không có thì không có khóa. */
    Map<UUID, AccountingGroup> accountingGroups(Collection<UUID> itemIds);

    /**
     * Khách hàng và nhà cung cấp có liên kết bù trừ {@code ACTIVE} nối đúng hai bên, hiệu lực từ trước hoặc đúng {@code onDate}
     * (ADR 0008, ADR 0028), dùng cho chứng từ bù trừ công nợ (ADR 0034). Đọc kèm khóa chia sẻ: liên kết không bị ngừng giữa lúc
     * kiểm và lúc ghi sổ.
     */
    boolean customerSupplierLinked(UUID customerId, UUID supplierId, LocalDate onDate);

    /**
     * Tài khoản ngân hàng của nhà cung cấp ở mọi trạng thái (ADR 0036), đọc kèm khóa chia sẻ: tài khoản không bị đổi giữa lúc
     * kiểm và lúc ghi. Không kiểm quyền {@code masterdata.supplier-bank-account:read}: chứng từ thanh toán chép bản chụp để
     * kiểm lại, người dùng đã có quyền của chứng từ đó. Không có tài khoản của nhà cung cấp này thì rỗng.
     */
    Optional<SupplierBankAccountInfo> supplierBankAccount(UUID supplierId, UUID accountId);

    /** Như {@link #supplierBankAccount} cho tài khoản nhận tiền trả lại của khách hàng (ADR 0069). */
    Optional<CustomerBankAccountInfo> customerBankAccount(UUID customerId, UUID accountId);

    /**
     * Ngoại tệ có trong tenant hiện tại và đang {@code ACTIVE} (ADR 0041), kèm số chữ số lẻ của loại tiền; đọc kèm khóa chia
     * sẻ. Mã không có trong danh mục (kể cả VND, đồng tiền ghi sổ) thì rỗng.
     */
    Optional<CurrencyInfo> usableCurrency(String code);

    /**
     * Ngoại tệ có trong tenant hiện tại ở mọi trạng thái (không khóa dòng), kèm số chữ số lẻ. Chỉ dùng khi tham chiếu đã được ghi
     * trước đó và chỉ được lặp lại, như bút toán đảo hay đánh giá lại số dư của loại tiền đã ngừng dùng (ADR 0041); tham chiếu
     * mới luôn dùng {@link #usableCurrency}.
     */
    Optional<CurrencyInfo> currency(String code);

    /**
     * Tỷ giá hiệu lực của ngoại tệ {@code code} ở {@code onDate} (ADR 0041): dòng có ngày lớn nhất không sau ngày hỏi, đọc ở
     * mọi trạng thái của ngoại tệ.
     *
     * @throws vn.mep.platform.kernel.BusinessException {@code MEP-MD-EXCHANGE-RATE-NOT-FOUND} (422) khi chưa có tỷ giá
     */
    ExchangeRateInfo exchangeRate(String code, LocalDate onDate);

    /**
     * Thuế suất GTGT (phần trăm, {@code 10} là 10%) của loại thuế {@code category} ở ngày chứng từ {@code onDate}: tra
     * {@link VatCategory#legalParamKey()} ở {@code plt.legal_param}; loại không tính thuế ({@code EXEMPT}, {@code NOT_DECLARED})
     * trả {@code 0} mà không tra. Đưa thẳng vào {@code Amounts.vndPercentOf}.
     *
     * @throws vn.mep.platform.kernel.BusinessException {@code MEP-PLT-LEGAL-PARAM-NOT-FOUND} (422) khi chưa có thuế suất có hiệu
     *     lực ở ngày đó (không có thuế suất mặc định)
     */
    BigDecimal vatRate(VatCategory category, LocalDate onDate);

    /**
     * Mặt hàng của tenant hiện tại ở mọi trạng thái, đọc kèm khóa chia sẻ ({@code FOR SHARE}) tới hết transaction của người gọi:
     * ngừng dùng mặt hàng (khóa dòng {@code FOR UPDATE}) xếp hàng sau người đang ghi phiếu kho cho nó. Gọi trong transaction
     * không chỉ đọc.
     */
    Optional<ItemInfo> item(UUID itemId);

    /**
     * Các mặt hàng có trong tenant hiện tại, ở mọi trạng thái, không khóa dòng: để hiện mã và tên trên danh sách, tem, cảnh báo. Ghi chứng từ
     * thì dùng {@link #item}.
     */
    Map<UUID, ItemInfo> items(Collection<UUID> itemIds);

    /**
     * Trong các mặt hàng {@code among}, những mặt hàng khớp chữ tìm {@code q} (trống là mọi mặt hàng), xếp theo mã; không khóa dòng (ADR
     * 0072).
     */
    List<ItemInfo> searchItems(@Nullable String q, Collection<UUID> among);

    /** Mặt hàng mà mã vạch đang dùng {@code code} đại diện, so đúng từng ký tự; không khóa dòng (GĐ 5 lát 5b). */
    Optional<BarcodeInfo> barcode(String code);

    /** Kho của tenant hiện tại ở mọi trạng thái, đọc kèm khóa chia sẻ như {@link #item}. */
    Optional<WarehouseInfo> warehouse(UUID warehouseId);

    /** Các kho thuộc những đơn vị trong {@code scope}, ở mọi trạng thái, xếp theo mã; không khóa dòng (ADR 0074). */
    List<WarehouseInfo> warehousesWithin(DataScope scope);

    /** Kho theo id, ở mọi trạng thái; id không có thì vắng trong kết quả. Không khóa dòng: chỉ để hiển thị. */
    Map<UUID, WarehouseInfo> warehouses(Collection<UUID> warehouseIds);

    /**
     * Đơn vị có trong tenant hiện tại, loại phân xưởng ({@code WORKSHOP}) và đang dùng; đọc kèm khóa chia sẻ như {@link #item}. Dùng cho
     * trung tâm công việc và lệnh sản xuất (GĐ 3).
     */
    boolean workshopUsable(UUID orgUnitId);

    /**
     * Mỗi đơn vị trong {@code rootIds} kèm chính nó và mọi đơn vị nằm dưới nó trong cây tổ chức, ở mọi trạng thái, không khóa dòng: giá
     * thành chia chi phí ghi ở nhà máy xuống các phân xưởng bên dưới (GĐ 3, TK-6). Id không có thì không có khóa.
     */
    Map<UUID, Set<UUID>> orgUnitsWithin(Collection<UUID> rootIds);

    /** Vị trí của tenant hiện tại ở mọi trạng thái, đọc kèm khóa chia sẻ như {@link #item}. */
    Optional<LocationInfo> location(UUID locationId);

    /**
     * Mọi vị trí của kho (mọi trạng thái), theo đường đi lấy hàng: thứ tự khai trước, vị trí không khai đứng sau theo mã khu, kệ, ô
     * (GĐ 5 lát 5). Không khóa dòng.
     */
    List<StorageLocation> storageLocations(UUID warehouseId);

    /**
     * Hệ số quy đổi {@code uomId} sang đơn vị cơ sở của mặt hàng: 1 {@code uomId} = hệ số đơn vị cơ sở. Đơn vị cơ sở trả 1;
     * đơn vị có quy đổi đang dùng trả hệ số của nó; còn lại rỗng.
     */
    Optional<BigDecimal> uomFactor(UUID itemId, UUID uomId);

    /**
     * Bảo đảm người dùng hiện tại giữ {@code permission} ở một phạm vi chứa {@code orgUnitId} (đơn vị đó hoặc đơn vị cha của
     * nó; quyền giao toàn tenant thì luôn qua). Không có người dùng (job, client dịch vụ) thì không lọc. Dùng cho thao tác ghi
     * theo phạm vi đơn vị như phiếu kho của thủ kho (ADR 0020, 0028).
     *
     * @param what tên dữ liệu trong câu lỗi, ví dụ "kho KHO-01"
     * @throws vn.mep.platform.kernel.BusinessException {@code MEP-API-FORBIDDEN} khi mọi lần giao quyền đều ở đơn vị khác
     */
    void requireWriteScope(String permission, UUID orgUnitId, String what);
}
