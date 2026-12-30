package vn.mep.masterdata.internal.partner;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.AccountingGroup;
import vn.mep.masterdata.BarcodeInfo;
import vn.mep.masterdata.CurrencyInfo;
import vn.mep.masterdata.CustomerBankAccountInfo;
import vn.mep.masterdata.CustomerBillingInfo;
import vn.mep.masterdata.ExchangeRateInfo;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.LegalEntityInfo;
import vn.mep.masterdata.LocationInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.PartnerContact;
import vn.mep.masterdata.PartnerInfo;
import vn.mep.masterdata.StorageLocation;
import vn.mep.masterdata.SupplierBankAccountInfo;
import vn.mep.masterdata.VatCategory;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.masterdata.internal.StockReferences;
import vn.mep.masterdata.internal.currency.CurrencyReader;
import vn.mep.masterdata.internal.item.ItemSearch;
import vn.mep.masterdata.internal.item.VatRates;
import vn.mep.masterdata.internal.org.OrgScope;
import vn.mep.platform.kernel.DataScope;
import vn.mep.platform.kernel.PrintedDocument;

/**
 * Cài {@link MasterDataApi} cho module khác: khách hàng, nhà cung cấp có trong tenant hiện tại và đang dùng; ngoại tệ và tỷ giá
 * ủy quyền cho {@code CurrencyReader} (ADR 0041). Mẫu như
 * {@code OrgUnitDirectoryImpl}: tham gia transaction của người gọi (không {@code readOnly}: PostgreSQL từ chối khóa trong
 * transaction chỉ đọc) và đọc {@code FOR SHARE}, nên {@code deactivate} (khóa dòng {@code FOR UPDATE}) chờ người đang ghi bút
 * toán cho đối tượng này và ngược lại.
 */
@Component
class PartnerDirectory implements MasterDataApi {

    private final JdbcClient jdbc;
    private final CurrencyReader currencies;

    private final VatRates vatRates;
    private final StockReferences stock;
    private final ItemSearch itemSearch;
    private final OrgScope scope;
    private final Clock clock;

    PartnerDirectory(
            JdbcClient jdbc,
            CurrencyReader currencies,
            VatRates vatRates,
            StockReferences stock,
            ItemSearch itemSearch,
            OrgScope scope,
            Clock clock) {
        this.clock = clock;
        this.vatRates = vatRates;
        this.stock = stock;
        this.itemSearch = itemSearch;
        this.scope = scope;
        this.jdbc = jdbc;
        this.currencies = currencies;
    }

    @Transactional
    @Override
    public boolean customerUsable(UUID customerId) {
        return usable("select 1 from md.customer where id = :id and status = :status for share", customerId);
    }

    @Transactional
    @Override
    public boolean supplierUsable(UUID supplierId) {
        return usable("select 1 from md.supplier where id = :id and status = :status for share", supplierId);
    }

    /** Không khóa: khách hàng không bị xóa ({@code mep_app} không có {@code delete}), trạng thái không quan trọng ở đây. */
    @Transactional
    @Override
    public boolean customerExists(UUID customerId) {
        return exists("select 1 from md.customer where id = :id", customerId);
    }

    @Transactional
    @Override
    public boolean supplierExists(UUID supplierId) {
        return exists("select 1 from md.supplier where id = :id", supplierId);
    }

    @Transactional
    @Override
    public Optional<UUID> customerIdByCode(String code) {
        return jdbc.sql("select id from md.customer where lower(code) = lower(:code) and status <> 'CANCELLED'")
                .param("code", code)
                .query(UUID.class)
                .optional();
    }

    @Transactional
    @Override
    public Optional<UUID> supplierIdByCode(String code) {
        return jdbc.sql("select id from md.supplier where lower(code) = lower(:code) and status <> 'CANCELLED'")
                .param("code", code)
                .query(UUID.class)
                .optional();
    }

    @Transactional
    @Override
    public boolean customerSupplierLinked(UUID customerId, UUID supplierId, LocalDate onDate) {
        return !jdbc.sql("""
                        select 1 from md.customer_supplier_link
                        where customer_id = :customer and supplier_id = :supplier and status = :status
                          and effective_from <= :onDate
                        for share
                        """)
                .param("customer", customerId)
                .param("supplier", supplierId)
                .param("status", LinkStatus.ACTIVE.name())
                .param("onDate", onDate)
                .query(Integer.class)
                .list()
                .isEmpty();
    }

    @Transactional
    @Override
    public Optional<Integer> supplierPaymentTermDays(UUID supplierId) {
        return jdbc.sql("select payment_term_days from md.supplier where id = :id")
                .param("id", supplierId)
                .query(Integer.class)
                .optional();
    }

    @Transactional
    @Override
    public Optional<BigDecimal> customerCreditLimit(UUID customerId) {
        return jdbc.sql("select credit_limit from md.customer where id = :id")
                .param("id", customerId)
                .query(BigDecimal.class)
                .optional();
    }

    @Transactional
    @Override
    public Optional<CustomerBillingInfo> customerBilling(UUID customerId) {
        return jdbc.sql("select name, tax_code, address, payment_term_days from md.customer where id = :id")
                .param("id", customerId)
                .query((rs, row) -> new CustomerBillingInfo(
                        rs.getString("name"),
                        rs.getString("tax_code"),
                        rs.getString("address"),
                        rs.getInt("payment_term_days")))
                .optional();
    }

    @Transactional
    @Override
    public Optional<CustomerBillingInfo> customerBillingAt(UUID customerId, LocalDate date) {
        return customerBilling(customerId)
                .map(current -> jdbc.sql("""
                                select previous_name, previous_tax_code from md.partner_identity_change
                                where customer_id = :id and status = 'APPROVED' and decided_at >= :from
                                order by decided_at, id limit 1
                                """)
                        .param("id", customerId)
                        .param(
                                "from",
                                Timestamp.from(
                                        date.atStartOfDay(clock.getZone()).toInstant()))
                        .query((rs, row) -> new CustomerBillingInfo(
                                rs.getString("previous_name"),
                                rs.getString("previous_tax_code"),
                                current.address(),
                                current.paymentTermDays()))
                        .optional()
                        .orElse(current));
    }

    @Transactional
    @Override
    public Optional<PartnerInfo> customer(UUID customerId) {
        return partner("md.customer", customerId);
    }

    @Transactional
    @Override
    public Optional<PartnerInfo> supplier(UUID supplierId) {
        return partner("md.supplier", supplierId);
    }

    private Optional<PartnerInfo> partner(String table, UUID id) {
        return jdbc.sql("select code, name from " + table + " where id = :id")
                .param("id", id)
                .query((rs, row) -> new PartnerInfo(rs.getString("code"), rs.getString("name")))
                .optional();
    }

    @Transactional
    @Override
    public Optional<LegalEntityInfo> legalEntityOf(UUID orgUnitId) {
        return jdbc.sql("""
                        with recursive up as (
                            select id, parent_id, name, tax_code, address, phone from md.org_unit where id = :id
                            union
                            select p.id, p.parent_id, p.name, p.tax_code, p.address, p.phone
                            from md.org_unit p join up on p.id = up.parent_id
                        )
                        select id, name, tax_code, address, phone from up where parent_id is null
                        """)
                .param("id", orgUnitId)
                .query(PartnerDirectory::legalEntity)
                .optional();
    }

    @Transactional
    @Override
    public Optional<LegalEntityInfo> onlyLegalEntity() {
        List<LegalEntityInfo> active =
                jdbc.sql("""
                        select id, name, tax_code, address, phone from md.org_unit
                        where unit_type = 'LEGAL_ENTITY' and status = 'ACTIVE' limit 2
                        """).query(PartnerDirectory::legalEntity).list();
        return active.size() == 1 ? Optional.of(active.getFirst()) : Optional.empty();
    }

    @Transactional
    @Override
    public Optional<PartnerContact> customerContact(UUID customerId) {
        return contact("md.customer", customerId);
    }

    @Transactional
    @Override
    public Optional<PartnerContact> supplierContact(UUID supplierId) {
        return contact("md.supplier", supplierId);
    }

    private Optional<PartnerContact> contact(String table, UUID id) {
        return jdbc.sql("select name, tax_code, address from " + table + " where id = :id")
                .param("id", id)
                .query((rs, row) ->
                        new PartnerContact(rs.getString("name"), rs.getString("tax_code"), rs.getString("address")))
                .optional();
    }

    @Transactional
    @Override
    public PrintedDocument.Issuer issuerOf(UUID orgUnitId) {
        String unit = jdbc.sql("select name from md.org_unit where id = :id")
                .param("id", orgUnitId)
                .query(String.class)
                .optional()
                .orElse("");
        return legalEntityOf(orgUnitId)
                .or(this::onlyLegalEntity)
                .map(entity -> new PrintedDocument.Issuer(
                        entity.name(),
                        entity.taxCode(),
                        entity.address(),
                        entity.phone(),
                        entity.orgUnitId().equals(orgUnitId) ? null : unit))
                .orElseGet(() -> new PrintedDocument.Issuer(unit, null, null, null, null));
    }

    @Transactional
    @Override
    public Optional<String> addressOf(UUID orgUnitId) {
        return jdbc.sql("""
                        with recursive up as (
                            select id, parent_id, address, 1 as distance from md.org_unit where id = :id
                            union
                            select p.id, p.parent_id, p.address, up.distance + 1
                            from md.org_unit p join up on p.id = up.parent_id
                        )
                        select address from up where address is not null order by distance limit 1
                        """).param("id", orgUnitId).query(String.class).optional();
    }

    private static LegalEntityInfo legalEntity(ResultSet rs, int row) throws SQLException {
        return new LegalEntityInfo(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                rs.getString("tax_code"),
                rs.getString("address"),
                rs.getString("phone"));
    }

    @Transactional
    @Override
    public Optional<String> uomName(UUID uomId) {
        return jdbc.sql("select name from md.uom where id = :id")
                .param("id", uomId)
                .query(String.class)
                .optional();
    }

    @Transactional
    @Override
    public Optional<SupplierBankAccountInfo> supplierBankAccount(UUID supplierId, UUID accountId) {
        return jdbc.sql("""
                        select id, supplier_id, bank_name, account_no, account_holder, status, details_changed_at
                        from md.supplier_bank_account
                        where id = :id and supplier_id = :supplier
                        for share
                        """)
                .param("id", accountId)
                .param("supplier", supplierId)
                .query((rs, rowNum) -> new SupplierBankAccountInfo(
                        rs.getObject("id", UUID.class),
                        rs.getObject("supplier_id", UUID.class),
                        rs.getString("bank_name"),
                        rs.getString("account_no"),
                        rs.getString("account_holder"),
                        MasterStatus.ACTIVE.name().equals(rs.getString("status")),
                        rs.getTimestamp("details_changed_at").toInstant()))
                .optional();
    }

    @Transactional
    @Override
    public Optional<CustomerBankAccountInfo> customerBankAccount(UUID customerId, UUID accountId) {
        return jdbc.sql("""
                        select id, customer_id, bank_name, account_no, account_holder, status,
                            coalesce(details_changed_at, updated_at) as details_changed_at
                        from md.customer_bank_account
                        where id = :id and customer_id = :customer
                        for share
                        """)
                .param("id", accountId)
                .param("customer", customerId)
                .query((rs, rowNum) -> new CustomerBankAccountInfo(
                        rs.getObject("id", UUID.class),
                        rs.getObject("customer_id", UUID.class),
                        rs.getString("bank_name"),
                        rs.getString("account_no"),
                        rs.getString("account_holder"),
                        MasterStatus.ACTIVE.name().equals(rs.getString("status")),
                        rs.getTimestamp("details_changed_at").toInstant()))
                .optional();
    }

    /** Ủy quyền cho {@link CurrencyReader}: {@code MasterDataApi} chỉ có một bean cài đặt (ADR 0041). */
    @Override
    public Optional<CurrencyInfo> usableCurrency(String code) {
        return currencies.usableCurrency(code);
    }

    @Override
    public Optional<CurrencyInfo> currency(String code) {
        return currencies.currency(code);
    }

    @Override
    public ExchangeRateInfo exchangeRate(String code, LocalDate onDate) {
        return currencies.exchangeRate(code, onDate);
    }

    @Override
    public BigDecimal vatRate(VatCategory category, LocalDate onDate) {
        return vatRates.rate(category, onDate);
    }

    @Override
    public Optional<ItemInfo> item(UUID itemId) {
        return stock.item(itemId);
    }

    @Override
    public Optional<UUID> itemIdByCode(String code) {
        return stock.itemIdByCode(code);
    }

    @Override
    public Optional<UUID> warehouseIdByCode(String code) {
        return stock.warehouseIdByCode(code);
    }

    @Override
    public Optional<UUID> locationIdByCode(UUID warehouseId, String code) {
        return stock.locationIdByCode(warehouseId, code);
    }

    @Override
    public Optional<UUID> uomIdByCode(String code) {
        return stock.uomIdByCode(code);
    }

    @Override
    public Map<UUID, AccountingGroup> accountingGroups(Collection<UUID> itemIds) {
        return stock.accountingGroups(itemIds);
    }

    @Override
    public boolean workshopUsable(UUID orgUnitId) {
        return stock.workshopUsable(orgUnitId);
    }

    @Override
    public Map<UUID, Set<UUID>> orgUnitsWithin(Collection<UUID> rootIds) {
        return stock.orgUnitsWithin(rootIds);
    }

    @Override
    public Optional<WarehouseInfo> warehouse(UUID warehouseId) {
        return stock.warehouse(warehouseId);
    }

    @Override
    public Optional<LocationInfo> location(UUID locationId) {
        return stock.location(locationId);
    }

    @Override
    public Map<UUID, WarehouseInfo> warehouses(Collection<UUID> warehouseIds) {
        return stock.warehouses(warehouseIds);
    }

    @Override
    public List<WarehouseInfo> warehousesWithin(DataScope unitScope) {
        return stock.warehousesWithin(unitScope);
    }

    @Override
    public List<ItemInfo> searchItems(@Nullable String q, Collection<UUID> among) {
        Map<UUID, ItemInfo> found = stock.items(q == null || q.isBlank() ? among : itemSearch.matching(q, among));
        return found.values().stream()
                .sorted(Comparator.comparing(ItemInfo::code))
                .toList();
    }

    @Override
    public Map<UUID, ItemInfo> items(Collection<UUID> itemIds) {
        return stock.items(itemIds);
    }

    @Override
    public Optional<BarcodeInfo> barcode(String code) {
        return stock.barcode(code);
    }

    @Override
    public List<StorageLocation> storageLocations(UUID warehouseId) {
        return stock.storageLocations(warehouseId);
    }

    @Override
    public Optional<BigDecimal> uomFactor(UUID itemId, UUID uomId) {
        return stock.uomFactor(itemId, uomId);
    }

    @Transactional
    @Override
    public void requireWriteScope(String permission, UUID orgUnitId, String what) {
        scope.requireWriteScope(permission, orgUnitId, what);
    }

    private boolean exists(String sql, UUID id) {
        return !jdbc.sql(sql).param("id", id).query(Integer.class).list().isEmpty();
    }

    private boolean usable(String sql, UUID id) {
        return !jdbc.sql(sql)
                .param("id", id)
                .param("status", PartnerStatus.ACTIVE.name())
                .query(Integer.class)
                .list()
                .isEmpty();
    }
}
