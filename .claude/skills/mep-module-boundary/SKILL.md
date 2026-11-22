---
name: mep-module-boundary
description: Làm việc với ranh giới module Spring Modulith của MEP — thêm phương thức vào XxxApi, đặt DTO đúng gói, tạo record sự kiện trong gói events, khai báo allowedDependencies, đọc dữ liệu của module khác, và đảo phụ thuộc khi module nghiệp vụ cần dữ liệu kế toán (không được gọi AccountingApi). Dùng khi ModularityTests hỏng ("depends on non-exposed type", "cycle", "not allowed"), khi một module cần gọi module khác, khi hook báo vi phạm ranh giới, hoặc khi người dùng hỏi "module A gọi module B thế nào", "sao lại vòng phụ thuộc", "thêm API cho module…". Không dùng cho thiết kế bảng (mep-migration) hay vòng đời chứng từ (mep-document).
---

# Ranh giới module trong MEP

Quy tắc: `CLAUDE.md` gốc ("Quy tắc module", "Bẫy đã biết"), `.claude/rules/module-boundaries.md`, mục 9.3, ADR 0003. Kiểu id trong ví dụ (`UUID`) là minh họa — dùng kiểu đã chốt ở GĐ 0.

## Module A cần đọc dữ liệu của module B

1. Kiểm tra chiều phụ thuộc có hợp lệ không: nghiệp vụ → masterdata → platform; không vòng; accounting chỉ đọc sự kiện của module nghiệp vụ.
2. Thêm phương thức vào `BApi` (gói gốc của B). Kiểu trả về là record đặt ở gói gốc của B, không phải entity hay kiểu trong `internal`.
3. Cài đặt trong `internal` của B.
4. A inject `BApi`. Nếu B có `allowedDependencies`, không cần sửa gì ở A; nếu **A** có `allowedDependencies` thì thêm `"b"` vào đó.

```java
// vn/mep/masterdata/MasterDataApi.java — API công khai
public interface MasterDataApi {
    /** Khách hàng theo id, trong tenant của phiên hiện tại. */
    Optional<CustomerRef> findCustomer(UUID customerId);
}

// vn/mep/masterdata/CustomerRef.java — kiểu trả về cũng ở gói gốc
public record CustomerRef(UUID id, String code, String name, String taxCode) {
}

// vn/mep/masterdata/internal/customer/MasterDataApiImpl.java — cài đặt nội bộ
@Service
@Transactional(readOnly = true)
class MasterDataApiImpl implements MasterDataApi {
    private final CustomerRepository customers;
    MasterDataApiImpl(CustomerRepository customers) { this.customers = customers; }

    @Override
    public Optional<CustomerRef> findCustomer(UUID customerId) {
        return customers.findById(customerId).map(c -> new CustomerRef(c.getId(), c.getCode(), c.getName(), c.getTaxCode()));
    }
}
```

## Thêm sự kiện của một module nghiệp vụ

Record bất biến trong `vn.mep.<module>.events`, ghi vào `plt.outbox_event` cùng transaction với chứng từ (qua `PlatformApi`). Chi tiết payload và posting rule: skill `mep-posting`.

```java
// vn/mep/sales/events/SalesInvoiceIssued.java
/** SAL-INV: hóa đơn bán đã duyệt — Nợ 131 / Có 511, 3331 (docs/spec/06-hach-toan.md). */
public record SalesInvoiceIssued(
        UUID tenantId, UUID invoiceId, String invoiceNo, LocalDate docDate,
        UUID customerId, BigDecimal totalWithTax, List<Line> lines) {

    public record Line(UUID itemId, UUID costCenterId, BigDecimal amountBeforeTax, String taxCode, BigDecimal taxAmount) {
    }
}
```

## Module nghiệp vụ cần dữ liệu kế toán — đảo phụ thuộc

sales, purchasing, inventory, manufacturing, hr, finance **không được** gọi `AccountingApi` hay dùng `accounting.events` (accounting đã phụ thuộc events của chúng → vòng). Khi cần (ví dụ sales kiểm tra hạn mức công nợ cần dư nợ phải thu — GĐ 2):

1. Module nghiệp vụ khai báo **nhu cầu** bằng interface ở gói gốc của mình.
2. accounting cài đặt interface đó trong `internal`, và thêm module nghiệp vụ (gói gốc) vào `allowedDependencies`.
3. Viết ADR ghi lại lựa chọn (bắt buộc theo hệ quả ADR 0003). Phương án khác cần cân nhắc trong ADR: đưa dữ liệu dùng chung xuống tầng dưới.

```java
// vn/mep/sales/ReceivableExposure.java — sales nói nó cần gì
public interface ReceivableExposure {
    /** Dư nợ phải thu hiện tại của khách hàng (VND, scale 0). */
    BigDecimal outstanding(UUID customerId);
}

// vn/mep/accounting/internal/receivable/ReceivableExposureAdapter.java — accounting cung cấp
@Component
class ReceivableExposureAdapter implements ReceivableExposure { /* đọc acc.open_item */ }

// vn/mep/accounting/package-info.java
@ApplicationModule(displayName = "Kế toán", allowedDependencies = {
        "platform", "masterdata",
        "sales", "sales :: events",   // "sales" mới thêm: để cài đặt ReceivableExposure
        "purchasing :: events", "inventory :: events", "manufacturing :: events", "hr :: events", "finance :: events" })
```

Test module của sales (`@ApplicationModuleTest`) không có bean accounting → cung cấp `ReceivableExposure` giả bằng `@MockitoBean`.

## Đọc lỗi `ModularityTests`

| Thông điệp (đại ý) | Nguyên nhân | Sửa |
|---|---|---|
| depends on non-exposed type `…internal…` | Dùng lớp trong `internal` của module khác, hoặc API trả về kiểu nội bộ | Đưa kiểu cần lộ ra gói gốc dưới dạng record; gọi qua `XxxApi` |
| Cycle detected … | Hai module phụ thuộc nhau (thường là với accounting) | Đảo phụ thuộc như trên, hoặc chuyển dữ liệu xuống tầng dưới |
| depends on … not allowed / not an allowed dependency | Vi phạm `allowedDependencies` (ví dụ masterdata gọi sales) | Sửa chiều phụ thuộc; chỉ thêm vào `allowedDependencies` khi thiết kế thật sự cần và có lý do |
| `coreHasExactlyTheElevenModulesOfTheSpec` / `everyTopLevelPackageOfCoreIsADeclaredModule` | Thêm gói cấp 1 mới dưới `vn.mep` | Chuyển lớp vào module có sẵn; module mới cần ADR |

Chạy riêng: `/modularity`. Sơ đồ module sinh ở `mep-core/target/spring-modulith-docs`.
