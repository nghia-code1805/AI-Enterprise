---
paths:
  - "mep-core/src/main/java/**"
  - "mep-core/src/test/java/vn/mep/ModularityTests.java"
---

# Ranh giới module Spring Modulith

Quy tắc bắt buộc ở `CLAUDE.md` gốc ("Quy tắc module"); file này nói cách áp dụng khi viết code. Hướng dẫn từng bước (thêm phương thức API, sự kiện, đảo phụ thuộc): skill `mep-module-boundary`.

## Cái gì nằm ở đâu

| Gói | Chứa | Module khác dùng được? |
|---|---|---|
| `vn.mep.<module>` (gốc) | `XxxApi` + kiểu mà API trả về/nhận vào (record DTO, enum) | Có |
| `vn.mep.<module>.events` | record sự kiện bất biến, `@NamedInterface("events")` | Có, nếu `allowedDependencies` cho phép |
| `vn.mep.<module>.internal…` | entity, repository, service, controller, cài đặt `XxxApi`, job | Không |

- Kiểu trong chữ ký của `XxxApi` không được là kiểu trong `internal` — Spring Modulith coi đó là lộ kiểu nội bộ. Đặt record DTO ở gói gốc.
- Cài đặt `XxxApi` nằm trong `internal`, có thể là lớp package-private gắn `@Service`.
- Entity JPA không bao giờ đi ra khỏi module; tham chiếu module khác chỉ bằng id.

## Phụ thuộc hiện khai báo (`package-info.java`)

- `platform`: không phụ thuộc gì. `masterdata`: chỉ `platform`.
- `accounting`: `platform`, `masterdata`, `<module> :: events` của sales, purchasing, inventory, manufacturing, hr, finance, gói gốc `sales` chỉ để cài cổng `ReceivableExposure` (đảo phụ thuộc, ADR 0047), `SalesInvoiceReplacementCheck` (ADR 0069), gói gốc `finance` chỉ để cài cổng `ManualClearings` (ADR 0067), `PartnerBalances` (ADR 0036, 0069), `CashLedger` (ADR 0035), `TaxBalances` (ADR 0071) và để đọc số thuế đã nộp (`FinanceApi.corporateIncomeTaxPayments`), gói gốc `purchasing` chỉ để cài cổng `SupplierInvoiceReversalCheck`, `SupplierCreditNoteReversalCheck` (ADR 0068), gói gốc `inventory` để đọc (`InventoryApi.valuation` cho đối chiếu tồn – sổ cái, thiết kế GĐ 2 D-18; `productionFlows` cho giá thành) và **đúng một hàm ghi** `applyProductionVariance` khi duyệt hay đảo giá thành (ADR 0052, ngoại lệ duy nhất; không gọi thêm hàm ghi nào khác), gói gốc `manufacturing` chỉ để đọc lệnh sản xuất (`ManufacturingApi.orderExists`, `orders`, `activity`, thiết kế GĐ 3 mục 1), và gói gốc `hr` chỉ để đọc bảng lương chưa duyệt và số còn phải trả (`HrApi.unapprovedPayrolls`, `unitsWithoutPayroll`, `payrollBalances`, thiết kế GĐ 4 mục 7.4 và 8).
- `purchasing`, `sales`: `platform`, `platform :: kernel`, `masterdata`, `inventory`, `inventory :: events`; không khai `accounting`.
- `finance`: `platform`, `platform :: kernel`, `masterdata`, và gói gốc `hr` để giữ, trả và nộp các khoản của bảng lương (`HrApi.claimPayable`, `settlePayable`, `releasePayable`, `contributionsDue`, `settleContributions`, ADR 0059); `hr` không bao giờ khai `finance`. Công nợ đang khớp tay hay không thì hỏi qua cổng `ManualClearings`, số đang nợ khách hàng qua cổng `CustomerCredits`, số thuế còn phải nộp qua cổng `TaxBalances`, đều ở gói gốc `finance` do `accounting` cài; `finance` không khai `accounting`.
- `hr`: `platform`, `platform :: kernel`, `masterdata`; không bao giờ khai `manufacturing` (ADR 0054); tiền khoán đọc qua cổng `PieceworkSource` ở gói gốc `hr` do `manufacturing` cài (ADR 0058). `manufacturing`: như `hr` cộng `inventory`, `inventory :: events` (lát 1) và gói gốc `hr` để tra nhân viên (lát 2), ca và ngày nghỉ (GĐ 5 lát 6), nhận diện công nhân ở trạm (GĐ 5 lát 7: `manufacturing` chỉ nhận về nhân viên, không bao giờ thấy mã băm PIN); gói gốc `sales` để đọc đơn bán chưa giao (`SalesApi`) và gói gốc `purchasing` để đọc hàng đang về và lập đề nghị mua nháp (`PurchasingApi`), cho MRP (ADR 0053); `sales`, `purchasing` không bao giờ khai `manufacturing`; không khai `accounting`.
- `reporting`: `platform`, `platform :: kernel`, `masterdata` (tên đơn vị trong phạm vi được xem); đọc số liệu của module khác bằng view của `bi` (ADR 0060), không gọi API của chúng; không module nào khai `reporting`
- `quality`: `platform`, `platform :: kernel`, `masterdata`, gói gốc `inventory` (cài cổng `ReceiptInspection`, đọc `InventoryApi.moveLine`) và gói gốc `manufacturing` (`ManufacturingApi.operation`); không module nào khai `quality` (ADR 0055).
- `maintenance`: `platform`, `platform :: kernel`, `masterdata`, gói gốc `inventory` (cài `StockMoveSource` cho phiếu xuất phụ tùng), `purchasing` (đọc dòng hóa đơn dịch vụ, cài cổng `SupplierInvoiceReversalCheck`), `manufacturing` (trung tâm công việc, giờ máy; cài cổng `MachineAvailability` cho lịch xưởng, ADR 0065, và `MachineStops` cho trạm xưởng, ADR 0066) và `accounting` (đọc thẻ tài sản cố định, được phép vì `accounting` không phụ thuộc nó); không module nào khai `maintenance`, cần dữ liệu bảo trì thì khai cổng để nó cài (ADR 0063).
- Các module còn lại chưa giới hạn bằng `allowedDependencies`, nhưng vẫn theo chiều nghiệp vụ → masterdata → platform và không tạo vòng.
- `"sales"` trong `allowedDependencies` chỉ mở gói gốc; gói events cần ghi riêng `"sales :: events"`.

## Bẫy thường gặp

- Module trong danh sách trên gọi `AccountingApi` hoặc dùng `accounting.events` → vòng phụ thuộc. Cách xử lý: đảo phụ thuộc + ADR (skill `mep-module-boundary`).
- Thêm gói cấp 1 mới dưới `vn.mep` trong `mep-core` mà không có `@ApplicationModule` → `ModularityTests` fail. Không thêm module ngoài 12 module khi chưa có ADR.
- Spring `ApplicationEventPublisher` không thay cho outbox: sự kiện hạch toán và tích hợp luôn đi qua `plt.outbox_event` (ADR 0002).
- Sau khi sửa `package-info.java`, thêm phụ thuộc mới hoặc chuyển lớp giữa các gói: chạy `/modularity`.
