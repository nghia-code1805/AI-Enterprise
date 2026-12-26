# GĐ 2 · Bản thiết kế: Mua – Bán – Kho

- **Trạng thái:** Đã duyệt (2026-12-22), kể cả 19 quyết định D-1…D-19 ở mục 13. Tài liệu 3/4 của GĐ 2. Bộ số liệu cổng ở [`data/`](data/README.md).
- **Đầu vào:** [bản yêu cầu](yeu-cau.md) (mã `K-`, `M-`, `B-`, `C-`, `Q-`), [ADR 0046](../../adr/0046-phieu-kho-va-gia-xuat-kho.md) (phiếu kho, giá xuất), [ADR 0047](../../adr/0047-han-muc-cong-no-dao-phu-thuoc.md) (hạn mức công nợ), [ADR 0048](../../adr/0048-hach-toan-mua-ban-hang.md) (hạch toán mua bán), [ADR 0049](../../adr/0049-hoa-don-dien-tu-va-cong-tich-hop.md) (hóa đơn điện tử), [ADR 0050](../../adr/0050-tang-han-muc-cong-no-can-duyet.md) (tăng hạn mức).
- **Cách đọc:**
  - Mục 1–2: khung chung (module, phụ thuộc, quy ước dùng chung).
  - Mục 3–9: từng phân hệ (bảng, chứng từ, API, sự kiện, khóa).
  - Mục 10: quy tắc hạch toán mặc định.
  - Mục 11: quyền.
  - Mục 12: chia lát và test.
  - Mục 13: các quyết định thiết kế **mới** (`D-…`), những điểm ADR chưa nói. Người dùng đã duyệt cả mục 13.
  - Tên bảng và lớp theo [`docs/thuat-ngu.md`](../../thuat-ngu.md). Tên chưa có ở đó sẽ được thêm khi code lát tương ứng.

## 1. Module và phụ thuộc

| Module | Làm chủ | `allowedDependencies` mới |
|---|---|---|
| `inventory` (`inv`) | Phiếu kho, tồn, lô/serial, giữ hàng, lớp giá, điều chỉnh giá trị, kiểm kê, phương pháp giá | `platform`, `platform :: kernel`, `masterdata` |
| `purchasing` (`pur`) | Đề nghị mua, RFQ, đơn mua, hóa đơn mua vào (hàng, dịch vụ, TSCĐ) | `platform`, `platform :: kernel`, `masterdata`, `inventory` |
| `sales` (`sal`) | Bảng giá, báo giá, đơn bán, hóa đơn bán, hàng trả lại | `platform`, `platform :: kernel`, `masterdata`, `inventory` |
| `accounting` (`acc`) | Quy tắc mặc định của sự kiện mới, cài `ReceivableExposure`, đối chiếu tồn – sổ cái | thêm `sales` (gói gốc, ADR 0047) và `inventory` (gói gốc, đối chiếu D-18); đã có `… :: events` |
| `finance` (`fin`) | Phiếu thu, phiếu chi đóng hóa đơn bán, mua | không đổi |
| `masterdata` (`md`) | Loại thuế GTGT của mặt hàng, đề nghị tăng hạn mức, cổng kiểm "đang được dùng" | không đổi |
| `platform` (`plt`) | Việc tích hợp và kết quả; hook chọn luồng duyệt | không đổi |
| `mep-integration` | Cổng `EInvoiceProvider`, bản giả lập, database riêng `mep_gateway` | (JAR riêng) |

Chiều phụ thuộc (mũi tên là "phụ thuộc vào"):

```text
purchasing ─┐
            ├─► inventory ─► masterdata ─► platform
sales ──────┘
finance ─────────────────► masterdata
accounting ─► masterdata, platform,
              events của sales, purchasing, inventory, finance,
              gốc của sales (ReceivableExposure) và inventory (valuation)
```

- `inventory` không biết `purchasing` hay `sales`: nguồn của phiếu kho gọi ngược qua cổng `StockMoveSource` mà `inventory` khai, module nguồn cài.
- `purchasing`, `sales`, `finance` không gọi nhau:
  - phiếu thu chỉ đích danh hóa đơn bán bằng id (như ADR 0035, `finance` không kiểm id);
  - `sales` không đọc công nợ trực tiếp, mà qua `ReceivableExposure`.

## 2. Quy ước dùng chung của GĐ 2

1. **Chứng từ** theo khung (`DocumentEntity` + `DocumentLifecycle`). Đơn mua, đơn bán, báo giá, đề nghị mua dừng ở `APPROVED` (không có bút toán, không `POSTED`). Phần còn lại của đơn đóng bằng `POST …/{id}/close` (D-15). Chứng từ sinh sự kiện hạch toán sang `POSTED` qua `DocumentPostingTarget` như GĐ 1.
2. **Tiền và số lượng:**
   - Số lượng nhập theo đơn vị của dòng; quy đổi về đơn vị cơ sở bằng `md.uom_conversion` lúc lưu dòng (cột `base_quantity`, scale 4).
   - Tồn, giữ hàng và giá chỉ dùng đơn vị cơ sở.
   - Đơn giá là VND trước thuế, scale 4.
   - Thành tiền dòng: `Amounts.lineAmount`, rồi trừ chiết khấu.
   - Thuế dòng: `Amounts.vndPercentOf(thành tiền, thuế suất)`. Tổng chứng từ là tổng các dòng (làm tròn theo dòng) [CM: làm tròn thuế theo dòng hay theo tổng hóa đơn].
3. **Thuế GTGT** (Q-8, D-19):
   - Thêm `md.item.vat_category` với các giá trị `STANDARD`, `REDUCED`, `ZERO`, `EXEMPT`, `NOT_DECLARED`.
   - Thuế suất tra `PlatformApi.legalParam("vat.rate.<category>", null, ngày chứng từ)`. `EXEMPT` và `NOT_DECLARED` không tra, thuế 0.
   - Dòng chứng từ chép loại và thuế suất lúc lưu; người lập sửa được thuế suất trên dòng (hàng được giảm thuế theo từng thời kỳ).
4. **Sự kiện mang số tiền theo nhóm hạch toán** (D-6):
   - Quy tắc không có phép tính và không có bảng ánh xạ, còn `md` chỉ lưu nhãn nhóm (ADR 0028).
   - Vì vậy sự kiện kho mang một đối tượng `byGroup` có **đủ năm khóa** `RAW_MATERIAL`, `SEMI_FINISHED`, `FINISHED_GOODS`, `MERCHANDISE`, `TOOLS`, giá trị chuỗi VND, nhóm không có hàng là `"0"`.
   - Quy tắc mặc định có một dòng mỗi nhóm, trỏ tài khoản của nhóm. Dòng 0 đồng bị bỏ.
   - Không đổi bộ hạch toán.
5. **Khóa**, theo thứ tự cố định để không deadlock:
   - khóa advisory theo khách hàng (`SalesLocks`, ADR 0047);
   - khóa dòng đầu chứng từ nguồn `FOR UPDATE`;
   - dòng `inv.stock_balance` `FOR UPDATE` theo (item_id, warehouse_id) tăng dần;
   - dòng `inv.stock_location_balance` theo (item, warehouse, location, lot);
   - dòng `inv.cost_layer` theo thứ tự nhập.
6. **Kiểm "đang được dùng" khi ngừng dùng dữ liệu chủ** (ADR 0028):
   - `masterdata` khai interface `MasterDataUsage` ở gói gốc: `List<String> usages(MasterDataKind kind, UUID id, UsageCheck check)`, với `kind` là `CUSTOMER`, `SUPPLIER`, `ITEM`, `WAREHOUSE`, `LOCATION` và `check` là `DEACTIVATE` hoặc `CHANGE_ACCOUNTING_GROUP` (lát 0 thêm `check`: một module có thể chặn ngừng dùng mà không chặn đổi nhóm, ví dụ đơn bán còn mở).
   - `inventory`, `purchasing`, `sales` cài: còn tồn, còn giữ hàng, còn đơn chưa đóng, còn phiếu nháp.
   - Ngừng dùng gọi mọi bean (qua `MasterDataUsageGuard`); có lý do nào thì `409 MEP-MD-IN-USE` (mã đã có từ GĐ 0, giữ 409), mỗi lý do một dòng `errors[]` ở trường `status`. Chiều phụ thuộc vẫn đúng: module nghiệp vụ cài cổng của `masterdata`.
7. **Đổi nhóm hạch toán của mặt hàng đã có tồn hoặc đã có phiếu kho** bị chặn (`409 MEP-MD-IN-USE` ở trường `accountingGroup`, qua `MasterDataUsage` với `CHANGE_ACCOUNTING_GROUP`). Lát 0 đổi từ `422 MEP-MD-FIELD-LOCKED` ban đầu: mã đó là "khóa sau khi duyệt" của khách hàng, nhà cung cấp (409), còn ở đây lý do là bản ghi đang được dùng. Đóng điểm mở của ADR 0028.
8. **Change feed:** mọi chỗ ghi gọi `notifyChange` với topic bằng tên bảng gốc (`inv.stock_move`, `pur.purchase_order`, `sal.sales_order`, `sal.invoice`…). Trạng thái hóa đơn điện tử đổi cũng báo `sal.invoice` (C-8).
9. **Lỗi:** mỗi module một enum mã lỗi (`InventoryErrorCode` `MEP-INV-*`, `PurchasingErrorCode` `MEP-PUR-*`, `SalesErrorCode` `MEP-SAL-*`). Thêm mã nào thì thêm cùng lúc vào `ma-loi.md`, `ErrorCodeCatalogTest` và `ERROR_POLICY`.

## 3. Khung dùng chung (lát 0)

| Việc | Ở đâu | Ghi chú |
|---|---|---|
| Hook chọn luồng duyệt `DocumentEntity.approvalFlowType()` | `platform.kernel` | Mặc định `documentType()`. `ApprovalFlowResolver` chọn luồng theo giá trị này thay cho `documentType()`. Giá trị phải ổn định suốt một lượt trình, như `extraApprovalLevels()`: tính lúc trình, lưu cột. D-9 |
| Từ chối trình khi chứng từ đòi luồng ngoại lệ mà tenant chưa cấu hình | `platform` | Hiện tại không luồng nào khớp thì rơi về một cấp. Thêm `DocumentEntity.requiresConfiguredFlow()` (mặc định `false`); `true` mà không có luồng thì `422 MEP-PLT-APPROVAL-FLOW-MISSING` |
| `md.item.vat_category`, `VatCategory` | `masterdata` | Migration thêm cột `not null default 'STANDARD'`; nhập danh mục thêm cột |
| Tham số pháp lý `vat.rate.standard`, `vat.rate.reduced`, `vat.rate.zero` | bên vận hành ghi | Test nạp bằng migration `tst`, dev bằng `DevVatRateSeeder` (profile `api & dev`, khóa đã có thì bỏ qua). [CM] mức giảm 8% theo từng thời kỳ |
| `MasterDataUsage` và kiểm khi ngừng dùng | `masterdata` | Mục 2.6 |
| Đề nghị tăng hạn mức `md.customer_credit_limit_change` | `masterdata` | ADR 0050; API `/api/customer-credit-limit-changes`; quyền `masterdata.customer-credit-limit:approve` |

## 4. Kho (`inventory`)

### 4.1 Bảng

| Bảng | Hạt | Cột chính | Ghi chú |
|---|---|---|---|
| `inv.costing_policy` | tenant | `method` (`MOVING_AVERAGE`, `FIFO`), `locked_year` | Một dòng mỗi tenant. Thiếu dòng thì coi là `MOVING_AVERAGE`. Đổi bị chặn khi năm hiện tại đã có phiếu ghi sổ (D-1) |
| `inv.lot` | tenant, mặt hàng, số lô | `kind` (`LOT`, `SERIAL`), `lot_no`, `expiry_date`, `manufactured_on` | Duy nhất `(tenant, item, lower(lot_no))`. Serial là một "lô" có tồn 0 hoặc 1 (Q-15) |
| `inv.stock_move` | chứng từ | `move_type`, `warehouse_id`, `to_warehouse_id`, `source_doc_type`, `source_doc_id`, `partner_type`/`partner_id` (thông tin), `note` | Ba loại chứng từ chung một bảng (mục 4.2). `org_unit_id` là đơn vị của kho đi. Trigger dùng chung của chứng từ |
| `inv.stock_move_line` | dòng | `item_id`, `uom_id`, `quantity`, `base_quantity`, `location_id`, `to_location_id`, `lot_id`, `unit_cost` (scale 4), `amount` (VND), `source_line_id`, `rejected_quantity`, `inspection_note` | `unit_cost` và `amount` của dòng xuất do hệ thống điền lúc ghi sổ; của dòng nhập lấy từ nguồn. Khai `DocumentLine` |
| `inv.stock_balance` | mặt hàng × kho | `quantity`, `value`, `reserved_quantity`, `last_move_at` | **Dòng khóa** của mọi biến động và giữ hàng (mục 2.5). Bình quân di động đọc giá từ đây. Kiểm `quantity ≥ 0`, `reserved ≥ 0`, `quantity = 0 ⇒ value = 0` |
| `inv.stock_location_balance` | mặt hàng × kho × vị trí × lô | `quantity` | `location_id`, `lot_id` có thể null; chỉ mục duy nhất `nulls not distinct` (PostgreSQL 17). Kiểm `quantity ≥ 0`; serial thì `≤ 1` |
| `inv.cost_layer` | lớp FIFO | `item_id`, `warehouse_id`, `source_line_id`, `received_at`, `quantity`, `remaining_quantity`, `value`, `remaining_value` | Chỉ dùng khi `FIFO`. Xuất lấy lớp `remaining_quantity > 0` cũ nhất |
| `inv.cost_adjustment` | bản ghi chỉ thêm | `item_id`, `warehouse_id`, `source_doc_type/id`, `source_line_id` (dòng phiếu nhập), `stock_amount`, `issued_amount` | Chênh lệch giá hóa đơn mua (ADR 0048, D-4). Trigger chỉ thêm |
| `inv.reservation` | dòng giữ hàng | `item_id`, `warehouse_id`, `source_doc_type/id`, `source_line_id`, `quantity`, `released_quantity`, `status` (`ACTIVE`, `CLOSED`) | Duy nhất theo `source_line_id` |
| `inv.stock_count` (+ `_line`) | chứng từ `STOCK_COUNT` | kho, ngày, dòng (mặt hàng, vị trí, lô, `system_quantity`, `counted_quantity`, `unit_cost`, `amount`) | Mục 4.6 |

Mọi bảng có `tenant_id`, RLS đủ bộ, khóa ngoại ghép đầu – dòng. `inv.stock_balance` và `inv.stock_location_balance` **không** sửa qua API, chỉ đổi khi ghi sổ phiếu kho hoặc kiểm kê. `mep_app` có `update` trên các cột số lượng và giá trị, không có `delete`.

### 4.2 Phiếu kho

| Loại (`documentType`) | Số | `move_type` | Nguồn | Sự kiện khi ghi sổ |
|---|---|---|---|---|
| `STOCK_RECEIPT` | `PNK-…` | `PURCHASE` | đơn mua | PUR-GR (do `purchasing`) |
| | | `SALES_RETURN` | hàng bán trả lại | SAL-RET-GR (do `sales`, D-7) |
| | | `OPENING` | lô nhập tồn đầu kỳ | không có (mục 9) |
| | | `PRODUCTION` | lệnh sản xuất (GĐ 3) | MFG-RCV |
| `STOCK_ISSUE` | `PXK-…` | `SALES` | đơn bán | SAL-DLV (do `sales`) |
| | | `OVERHEAD` | không | INV-OH (do `inventory`) |
| | | `PRODUCTION` | lệnh sản xuất (GĐ 3) | MFG-ISS |
| `STOCK_TRANSFER` | `PCK-…` | `TRANSFER` | không | INV-TRF, INV-CSG-OUT, INV-CSG-IN (do `inventory`, D-7) |

**Ba loại chứng từ trên một bảng** (D-2): `documentType()` suy từ cột `direction` (không đổi sau khi tạo), để dãy số `PNK`, `PXK`, `PCK` liên tục riêng. Việc đầu tiên của lát 1 là kiểm khung chịu được loại chứng từ theo dòng: job toàn vẹn (đọc loại từ metamodel), lịch sử, luồng duyệt, `DocumentPostingTarget`. Không chịu được thì tách ba lớp con kế thừa chung một bảng (single table, cột phân biệt `direction`).

**Vòng đời:**

1. **Lập.** Người giữ `inventory.stock-move:create` trong phạm vi đơn vị của kho (`OrgScope.requireWriteScope`).
   - Phiếu có nguồn được lập bằng `POST /api/stock-moves/from-source` (`sourceDocType`, `sourceDocId`). Dòng gợi ý là phần còn lại của đơn; người lập sửa số lượng, vị trí, lô.
   - Phiếu không nguồn lập bằng `POST /api/stock-moves`.
2. **Trình.** Kiểm:
   - dạng dữ liệu: mặt hàng đang dùng, không phải `SERVICE`; lô bắt buộc theo cách theo dõi; số lượng serial là 1; vị trí thuộc kho;
   - `StockMoveSource.check` nếu có nguồn;
   - đủ tồn cho dòng xuất (cảnh báo sớm; kiểm thật lúc ghi sổ).
3. **Duyệt** = thủ kho xác nhận (`inventory.stock-move:approve`, ADR 0046), tách nhiệm `FULL`, luồng theo `approvalFlowType()` = loại chứng từ, không theo số tiền (`approvalAmount()` null). Duyệt cấp cuối, trong cùng transaction:
   - khóa dòng tồn (thứ tự mục 2.5);
   - `StockMoveSource.check` lần nữa;
   - kiểm không âm;
   - tính giá (mục 4.3);
   - cập nhật `stock_balance`, `stock_location_balance`, `cost_layer`;
   - nhả giữ hàng của dòng có nguồn (phiếu xuất bán);
   - `flush`;
   - gọi `StockMoveSource.posted(phiếu, dòng đã tính giá)`, hoặc phát sự kiện của `inventory`;
   - `markPosted`.

   Không có `DocumentPostingTarget` cho phiếu kho, vì phiếu sang `POSTED` ngay lúc duyệt. Sự kiện hạch toán lỗi không làm phiếu kho lỗi (C-3).
4. **Đảo:** `POST …/{id}/reverse` lập phiếu đảo nháp: cùng loại, dòng đổi chiều, cùng số lượng, giá trị bằng đúng giá trị dòng gốc.
   - Duyệt phiếu đảo cần `StepUp.require()`.
   - Phiếu đảo của phiếu nhập kiểm còn đủ tồn để xuất ra. FIFO: lớp của dòng gốc phải còn nguyên; không còn thì `409 MEP-INV-REVERSAL-NOT-POSSIBLE`.
   - Phiếu đảo gọi `StockMoveSource.reversed`, để nguồn trừ số đã nhận hoặc đã giao và phát sự kiện đảo (mục 10).
   - Đảo phiếu xuất bán đã lập hóa đơn bị chặn: phải dùng hàng trả lại.

**Cổng `StockMoveSource`** (gói gốc `inventory`):

```java
public interface StockMoveSource {
    String sourceDocType();                                  // "PURCHASE_ORDER", "SALES_ORDER", "SALES_RETURN"
    SourceDraft draftLines(UUID sourceDocId);                // gợi ý dòng: phần còn lại
    void check(StockMoveView move, CheckPhase phase);        // ném BusinessException; phase = SUBMIT | APPROVE
    void posted(StockMoveView move, List<PostedLine> lines); // cùng transaction; nguồn cập nhật số đã nhận/giao, phát sự kiện
    void reversed(StockMoveView reversal, List<PostedLine> lines);
}
```

`PostedLine` mang id dòng phiếu, `source_line_id`, mặt hàng, nhóm hạch toán, số lượng cơ sở, giá trị, kho, cờ kho gửi bán. Tách nhiệm theo chứng từ (người duyệt phiếu nhập không phải người lập đơn mua, M-5) nằm trong `check` của `purchasing`, dựa trên `CurrentUser.require()`.

### 4.3 Giá xuất kho

| Phương pháp | Nhập | Xuất `q` khi tồn `Q`, giá trị `V` |
|---|---|---|
| `MOVING_AVERAGE` | `V += amount`, `Q += q` | `q = Q` thì `amount = V`, không thì `amount = Amounts.divide(V × q, Q, 0)` |
| `FIFO` | thêm một lớp `(q, amount)` | lấy lần lượt lớp cũ nhất: lấy hết lớp thì nhận `remaining_value`, lấy một phần thì `Amounts.divide(remaining_value × lấy, remaining_quantity, 0)`; cộng các phần |

- Đơn giá trên dòng xuất là `Amounts.divide(amount, q, 4)`, chỉ để hiển thị; số ghi sổ là `amount`.
- Chuyển kho: dòng xuất tính như trên, kho đến nhận đúng `amount` (FIFO tạo một lớp mới ở kho đến).
- Điều chỉnh giá trị (`InventoryApi.adjustCost`, gọi trong transaction duyệt hóa đơn mua, D-4):
  - Chênh lệch `d` (âm hoặc dương) của dòng phiếu nhập `L` (số lượng `qL`) được chia thành phần còn tồn `s` và phần đã xuất `d − s`.
  - **Bình quân di động:** `s = Amounts.divide(d × min(Q, qL), qL, 0)` với `Q` là tồn hiện tại của mặt hàng × kho. **FIFO:** `s = Amounts.divide(d × remaining_quantity(lớp của L), qL, 0)`.
  - Cộng `s` vào `V` (và `remaining_value` của lớp FIFO). Phần `d − s` trả về cho bên mua để ghi 632.
  - Nếu `V + s < 0` thì đưa `s` về `−V` và dồn phần còn lại sang 632.
  - [CM] Phần đã xuất mặc định ghi 632 dù có thể đã dùng cho sản xuất hay chuyển kho.

### 4.4 Giữ hàng và ATP

`InventoryApi` (gọi trong transaction của bên gọi):

| Hàm | Việc |
|---|---|
| `atp(itemId, warehouseId)` | `quantity − reserved_quantity`, không khóa (hiển thị) |
| `reserve(sourceDocType, sourceDocId, List<ReserveLine>)` | Khóa `stock_balance` theo thứ tự, giữ `min(số xin, ATP)` mỗi dòng, trả số đã giữ từng dòng (D-5). Gọi lại với cùng dòng thì cập nhật, không nhân đôi |
| `releaseReservation(sourceDocType, sourceDocId)` | Đóng phần giữ còn lại (đóng đơn, hủy đơn) |
| `adjustCost(…)` | Mục 4.3 |
| `valuation(LocalDate)` | Giá trị tồn theo nhóm hạch toán × đơn vị, cho đối chiếu (D-18) |

Xuất bán ghi sổ thì nhả phần giữ của dòng đơn: `released += min(còn giữ, số xuất)`. Xuất quá phần giữ vẫn được nếu ATP của phần thừa đủ (kiểm dưới khóa).

### 4.5 Chuyển kho và hàng gửi bán

- Cùng đơn vị, hai kho thường: không có bút toán, không phát sự kiện.
- Khác đơn vị, hai kho thường: INV-TRF (Nợ 15x đơn vị đến / Có 15x đơn vị đi, theo nhóm).
- Kho thường sang kho `CONSIGNMENT`: INV-CSG-OUT (Nợ 157 / Có 15x). Chiều ngược lại: INV-CSG-IN.
- Hai kho `CONSIGNMENT`: không cho chuyển (`422`).
- Xuất bán từ kho `CONSIGNMENT`: SAL-DLV mang `byGroup` rỗng (toàn `"0"`) và `consignmentAmount`, nên Có 157 thay Có 15x (mục 10).
- `md.warehouse` không đổi. Kho gửi bán là kho có loại `CONSIGNMENT` do người dùng tạo cho từng đại lý.

### 4.6 Kiểm kê (`STOCK_COUNT`, số `KK-…`)

- Lập cho một kho, chọn mặt hàng (hoặc cả kho).
- Hệ thống chép `system_quantity` hiện tại vào dòng; người đếm nhập `counted_quantity`.
- Trình: kiểm dòng.
- Luồng mặc định hai cấp: Kế toán trưởng rồi Giám đốc (nạp khi khởi tạo tenant, K-10).
- Duyệt cấp cuối, cùng transaction:
  - khóa tồn;
  - so `system_quantity` với tồn hiện tại; lệch thì `409 MEP-INV-STOCK-COUNT-STALE`, và `POST …/recalculate` chép lại;
  - với mỗi dòng chênh, dòng thiếu xuất theo giá xuất của phương pháp, dòng thừa nhập theo giá bình quân hiện tại (FIFO: lớp mới cùng giá bình quân; tồn 0 thì giá do người lập nhập trên dòng; [CM]);
  - cập nhật tồn;
  - phát INV-ADJ;
  - `markPosted`.
- Biên bản là chứng từ kho thứ hai làm đổi tồn (D-16). Không sinh phiếu điều chỉnh riêng, vì không ai duyệt riêng phiếu do hệ thống sinh.

### 4.7 Xuất dùng chung (INV-OH)

- `STOCK_ISSUE` `OVERHEAD`, không nguồn. Dòng mang:
  - `expenseAccountCode`, người lập chọn, kiểm bắt đầu bằng `627`, `641`, `642` hoặc `242`;
  - `expenseOrgUnitId`, đơn vị chịu chi phí.
- Dòng `242` bắt buộc thêm `allocationMonths` và `allocationStart`. Bộ hạch toán ghi Nợ 242, rồi tạo thẻ chi phí chờ phân bổ (D-17).
- Mặt hàng được xuất: `RAW_MATERIAL`, `TOOLS`. [CM] mục 6 chỉ nêu 152, 153.

### 4.8 API

`/api/stock-moves`:
- danh sách lọc theo loại, kho, trạng thái, nguồn;
- `GET {id}`, `PUT {id}` (nháp, thay cả bộ dòng), `POST {id}/submit|approve|return|reverse`, `GET {id}/history`.

Ngoài ra:
- `/api/stock-balances?itemId=&warehouseId=`: số lượng, giữ, ATP. Giá trị chỉ hiện khi có `inventory.stock-cost:read`.
- `/api/stock-location-balances`.
- `/api/lots` (đọc, tạo).
- `/api/stock-counts` (vòng đời như trên, thêm `recalculate`).
- `/api/costing-policy` (`GET`, `PUT`).

Cột giá trị (`unit_cost`, `amount`, `value`) của phản hồi **ẩn** (trả `null`) khi người xem thiếu `inventory.stock-cost:read` (quyền nhạy cảm "xem giá vốn", mục 10.1). Kiểm bằng `CurrentUser.hasPermission` ở service.

## 5. Mua hàng (`purchasing`)

### 5.1 Chứng từ

| Chứng từ | Bảng | Loại, số | Duyệt | Ghi chú |
|---|---|---|---|---|
| Đề nghị mua | `pur.requisition` (+ `_line`) | `REQUISITION`, `DNM-…`, `R5` | Trưởng bộ phận, luồng theo loại | Dòng: mặt hàng, số lượng, ngày cần, ghi chú. Chuyển thành đơn mua bằng `POST /api/purchase-orders/from-requisition` |
| Yêu cầu báo giá | `pur.rfq`, `pur.rfq_supplier`, `pur.rfq_quote_line` | **không phải chứng từ** (D-14), mã do người lập, `R5` | không | Trạng thái `OPEN`, `CLOSED`, `CANCELLED`; ghi giá từng nhà cung cấp; `close` chọn nhà cung cấp và sinh đơn mua nháp |
| Đơn mua | `pur.purchase_order` (+ `_line`) | `PURCHASE_ORDER`, `DMH-…`, `R10` [CM] | Luồng theo `approvalAmount()` = tổng sau thuế (M-3) | Dòng: mặt hàng, đơn vị, số lượng, đơn giá trước thuế, chiết khấu, thuế suất; `received_quantity`, `invoiced_quantity` (đơn vị cơ sở). Đóng bằng `close` |
| Hóa đơn mua vào | `pur.supplier_invoice` (+ `_line`) | `SUPPLIER_INVOICE`, `HDMV-…`, `R10` | Kế toán mua hàng; cấp thêm khi lệch giá vượt dung sai | Cột `kind`: `GOODS`, `SERVICE`, `ASSET`; số, ký hiệu, ngày hóa đơn của nhà cung cấp; `due_date` = ngày hóa đơn + `payment_term_days` |

- Đơn mua và hóa đơn chỉ chọn nhà cung cấp `ACTIVE` (`MasterDataApi.supplierUsable`).
- Đơn mua chọn kho nhận mặc định. Phiếu nhập được chọn kho khác cùng tenant.

### 5.2 Nhận hàng (PUR-GR)

`PurchaseOrderStockSource` cài `StockMoveSource` cho `PURCHASE_ORDER`.

- **`check`:**
  - đơn `APPROVED`, chưa đóng;
  - dòng phiếu trỏ dòng đơn của đúng đơn đó, cùng mặt hàng;
  - tổng `base_quantity + rejected_quantity` không vượt phần còn lại của dòng đơn (không có dung sai nhận thừa ở MVP);
  - lúc `APPROVE`, người duyệt không phải người đã lập đơn mua (`422 MEP-PUR-SELF-RECEIPT`, M-5).
- **Giá tạm:** `unit_cost` của dòng nhập = đơn giá sau chiết khấu của dòng đơn; `amount = Amounts.lineAmount(base_quantity, unit_cost)`.
- **Kiểm tra đầu vào (Q-6, D-8):**
  - `rejected_quantity` là số không đạt, kèm `inspection_note`. Số này không vào kho, nhưng được trừ khỏi phần còn lại của đơn khi người dùng đóng đơn.
  - Muốn giữ hàng không đạt để trả nhà cung cấp, lập phiếu nhập riêng vào kho `DEFECTIVE`.
- **`posted`:**
  - khóa đơn `FOR UPDATE`;
  - cộng `received_quantity`;
  - phát `GoodsReceived` (PUR-GR) với `byGroup`, `supplierId`, `orgUnitId` (đơn vị của kho), danh sách dòng (id dòng phiếu, dòng đơn, số lượng, giá trị) để hóa đơn đối chiếu.
- **`reversed`:** trừ `received_quantity`, phát `GoodsReceiptReversed`: bút toán đảo dấu theo một quy tắc riêng có cùng dòng nhưng đổi bên (mục 10). Chặn đảo khi dòng nhập đã có trên hóa đơn mua.

### 5.3 Hóa đơn mua vào (PUR-INV, PUR-SVC, FA-ACQ)

**`GOODS`** (đối chiếu 3 chiều, M-7):
- Mỗi dòng hóa đơn trỏ một dòng phiếu nhập (`stock_move_line_id`) của một đơn mua cùng nhà cung cấp; số lượng không vượt phần đã nhận chưa lập hóa đơn của dòng nhập đó.
- `purchasing` giữ `pur.invoiced_receipt_line` (dòng phiếu nhập, số đã lập hóa đơn) để chặn lập hai lần.
- Dung sai giá: `pur.purchasing_setting.price_tolerance_percent` (mặc định 0). Lệch đơn giá so với giá tạm vượt dung sai thì `extraApprovalLevels() = 1`, tính lúc trình rồi lưu cột `price_variance_flag`.
- **Duyệt cấp cuối:**
  - khóa đơn mua `FOR UPDATE`;
  - kiểm lại số lượng;
  - cộng `invoiced_quantity`;
  - với mỗi dòng có chênh lệch, gọi `InventoryApi.adjustCost`;
  - phát `SupplierInvoiceRecorded` (PUR-INV) mang:
    - `grClearing` (Nợ 3388) = tổng giá tạm của phần hóa đơn đóng;
    - `vatAmount` (Nợ 1331);
    - `payable` (Có 331 theo nhà cung cấp, kèm `dueDate`);
    - `priceIncreaseByGroup` / `priceDecreaseByGroup` (Nợ / Có 15x);
    - `cogsIncrease` / `cogsDecrease` (Nợ / Có 632).
  - Hai chiều tách riêng vì số tiền của sự kiện phải không âm.
  - Kiểm cân ngay lúc dựng sự kiện: `payable = grClearing + vatAmount + tăng − giảm`.
- `SupplierInvoicePostingTarget` đặt `POSTED` sau khi bút toán ghi được.

**`SERVICE`** (PUR-SVC):
- Dòng không có mặt hàng kho: diễn giải, `expenseAccountCode` (bắt đầu `627`, `641`, `642`), đơn vị chịu chi phí, tiền trước thuế, thuế suất.
- Sự kiện `ServiceInvoiceRecorded` mang danh sách dòng chi phí (Nợ theo `account_field` của từng dòng), `vatAmount`, `payable`.

**`ASSET`** (FA-ACQ, Q-10 hướng (b), D-17):
- Một dòng: tên tài sản, tài khoản 211x hoặc 213x, thời gian sử dụng (tháng), ngày đưa vào sử dụng, bộ phận, tài khoản chi phí khấu hao. Kiểm như chứng từ ghi tăng GĐ 1 (ADR 0038).
- Sự kiện `FixedAssetPurchased`. Handler kế toán:
  - ghi bút toán theo quy tắc (Nợ 211x, Nợ 1332 / Có 331);
  - **cùng transaction** tạo thẻ `acc.fixed_asset` bằng công thức GĐ 1;
  - thẻ không tạo được thì cả việc thành dòng `ERROR`.
- Chứng từ ghi tăng `ASSET_ACQUISITION` của GĐ 1 vẫn giữ cho tài sản không qua đơn mua.

**Hóa đơn giảm giá, trả lại hàng mua:** ngoài MVP (ghi vào giới hạn). Sai thì kế toán lập phiếu kế toán điều chỉnh.

### 5.4 Phiếu chi đóng hóa đơn mua (FIN-PAY)

- `PaymentService.SETTLEABLE_TYPES` thêm `SUPPLIER_INVOICE`.
- Sự kiện `SupplierPaymentMade` thêm danh sách `supplierInvoiceLines` (luôn có, có thể rỗng).
- Quy tắc mặc định FIN-PAY thêm một dòng Nợ 331 lặp `supplierInvoiceLines`, `settle_doc_type = SUPPLIER_INVOICE`.
- Tenant đã có thêm tay một bản quy tắc mới, `effective_from` là ngày phát hành, để sự kiện cũ (không có trường) vẫn đi theo bản cũ.
- Giao diện chọn hóa đơn từ `/api/open-items?partnerId=` (đã có).

## 6. Bán hàng (`sales`)

### 6.1 Bảng giá (Q-9, D-13)

- `sal.price_list` (+ `_line`): mã, tên, `customer_id` (trống là bảng chung), `valid_from`, `valid_to`, trạng thái. Dòng: mặt hàng, đơn vị, đơn giá trước thuế.
- Không phải chứng từ, có `@AuditTrail`. Quyền `sales.price-list:read|create|update`.
- Giá gợi ý cho một dòng: bảng của khách hàng còn hiệu lực ở ngày chứng từ, không có thì bảng chung; nhiều bảng cùng loại chồng ngày thì lấy `valid_from` lớn nhất.
- Không có giá thì người lập nhập tay.
- Nhóm khách hàng chưa có ở `md`, làm sau.

### 6.2 Chứng từ

| Chứng từ | Bảng | Loại, số | Duyệt |
|---|---|---|---|
| Báo giá | `sal.quotation` (+ `_line`) | `QUOTATION`, `BG-…`, `R5` | Trưởng phòng kinh doanh, một cấp. Chuyển thành đơn bán bằng `POST /api/sales-orders/from-quotation` |
| Đơn bán | `sal.sales_order` (+ `_line`) | `SALES_ORDER`, `DBH-…`, `R10` [CM] | Mục 6.3 |
| Hóa đơn bán | `sal.invoice` (+ `_line`) | `SALES_INVOICE`, `HDB-…`, `R10` | Kế toán bán hàng; rồi phát hành điện tử (mục 7) |
| Hàng bán bị trả lại, giảm giá | `sal.sales_return` (+ `_line`) | `SALES_RETURN`, `TL-…`, `R10` | Trưởng phòng kinh doanh (mục 6.6) |

Dòng đơn bán gồm: mặt hàng, đơn vị, số lượng, đơn giá, `discount_percent` (scale 4), thuế suất, thành tiền, thuế. Cùng các cột theo dõi `reserved_quantity`, `delivered_quantity`, `invoiced_quantity` (đơn vị cơ sở).

### 6.3 Đơn bán: hạn mức, chiết khấu, ATP, giữ hàng

**Lúc trình** (khóa `SalesLocks.customer(id)` trước):
1. Khách hàng `ACTIVE`; kho đi thuộc tenant.
2. Mức dùng hạn mức theo ADR 0047:
   - `ReceivableExposure.openReceivable(khách)`;
   - cộng phần chưa lập hóa đơn (sau thuế) của các đơn `APPROVED` chưa đóng;
   - cộng tổng sau thuế của chính đơn này.
3. Chiết khấu: dòng có `discount_percent` lớn hơn `sal.sales_setting.max_discount_percent` (mặc định 0) là vượt mức.
4. Vượt hạn mức hoặc vượt chiết khấu: cột `exception_reason` (`CREDIT_LIMIT`, `DISCOUNT`, cả hai) được đặt. `approvalFlowType()` trả `SALES_ORDER_EXCEPTION`, `requiresConfiguredFlow()` trả `true` (mục 3).
5. ATP: trả cảnh báo thiếu hàng trong phản hồi (`shortages[]`), không chặn (D-5).

**Lúc duyệt cấp cuối** (khóa khách hàng, rồi đơn):
- Tính lại mức dùng. Đơn đi luồng thường mà nay vượt thì `409 MEP-SAL-CREDIT-LIMIT-EXCEEDED`; người lập trả về nháp và trình lại.
- Gọi `InventoryApi.reserve` rồi ghi `reserved_quantity` từng dòng.

**Luồng mặc định** khi khởi tạo tenant (`SalesTenantInitializer`):
- `SALES_ORDER`: một cấp, Trưởng phòng kinh doanh;
- `SALES_ORDER_EXCEPTION`: Trưởng phòng kinh doanh rồi Giám đốc;
- `QUOTATION`: một cấp.

Tenant đã có thêm tay (nhắc ở ghi chú phát hành).

**Đóng đơn** (`close`): nhả giữ hàng, đơn không nhận phiếu xuất hay hóa đơn mới.

### 6.4 Giao hàng (SAL-DLV)

`SalesOrderStockSource` cài `StockMoveSource` cho `SALES_ORDER`.

- **`check`:** đơn `APPROVED`, chưa đóng; dòng trỏ dòng đơn; số xuất không vượt phần chưa giao.
- **`posted`:**
  - khóa đơn;
  - cộng `delivered_quantity`, trừ `reserved_quantity` theo phần đã nhả;
  - phát `GoodsDelivered` (SAL-DLV) mang `byGroup` (giá vốn theo nhóm từ kho thường), `consignmentAmount` (từ kho gửi bán), `customerId`, `orgUnitId`, dòng (id dòng phiếu, dòng đơn, số lượng, giá vốn).
- **`reversed`:** chặn khi dòng đã lập hóa đơn; không thì trừ `delivered_quantity` và phát `GoodsDeliveryReversed`.

### 6.5 Hóa đơn bán (SAL-INV)

- Lập từ phần **đã giao chưa lập hóa đơn** của một hoặc nhiều đơn cùng khách hàng (`POST /api/sales-invoices/from-deliveries`). Dòng trỏ dòng phiếu xuất.
- `sal.invoiced_delivery_line` chặn lập hai lần.
- Giá và thuế chép từ dòng đơn; ngày chứng từ do người lập chọn.
- **Duyệt cấp cuối:**
  - kiểm lại phần chưa lập hóa đơn;
  - cộng `invoiced_quantity`;
  - đặt `einvoice_status = PENDING_ISSUE`;
  - `IntegrationJobs.create("EINVOICE_ISSUE", "SALES_INVOICE", id, payload)` (mục 7).
  - Chưa phát SAL-INV, hóa đơn ở `APPROVED`.
- **Hóa đơn đã phát hành** (`IntegrationResultHandler`):
  - ghi số, ký hiệu, ngày hóa đơn điện tử, XML;
  - `einvoice_status = ISSUED`;
  - phát `SalesInvoiceIssued` (SAL-INV) với `docDate` = ngày hóa đơn điện tử (D-12), `receivable` (Nợ 131 theo khách hàng, `dueDate`), `revenue` (Có 511), `vatAmount` (Có 33311);
  - `SalesInvoicePostingTarget` đặt `POSTED`.
- **Thất bại:** `einvoice_status = FAILED` kèm lỗi; `POST …/{id}/reissue` tạo việc mới. Hóa đơn chưa phát hành không có bút toán, nên không có gì để đảo.
- Hóa đơn đã phát hành không sửa, không đảo. Sai thì dùng hàng trả lại hoặc giảm giá (mục 6.6). Hóa đơn thay thế để sau ([CM], NĐ 254/2026 và TT 91/2026, thay NĐ 123/2020).

### 6.6 Hàng bán bị trả lại và giảm giá (SAL-RET, SAL-RET-GR)

`sal.sales_return`, cột `kind`:

- **`RETURN`** (trả lại hàng):
  - dòng trỏ dòng hóa đơn đã phát hành, số lượng không vượt phần đã lập hóa đơn chưa trả;
  - duyệt cấp cuối tạo việc `EINVOICE_ADJUST` (hóa đơn điều chỉnh giảm);
  - phát hành xong thì phát `SalesReturned` (SAL-RET): Nợ 521, Nợ 33311 / Có 131, chỉ đích danh hóa đơn gốc (`settle_doc_type = SALES_INVOICE`).
  - Hàng về kho bằng phiếu nhập `SALES_RETURN` lập từ chứng từ trả lại (`SalesReturnStockSource`). Giá nhập = giá vốn của dòng phiếu xuất gốc theo tỷ lệ số lượng; `sales` lấy giá vốn từ dòng phiếu xuất gốc qua `InventoryApi`.
  - Ghi sổ phiếu nhập thì phát `SalesReturnReceived` (SAL-RET-GR): Nợ 15x theo nhóm / Có 632 (D-7).
  - Hai việc độc lập về thời điểm: hàng có thể về trước hoặc sau hóa đơn điều chỉnh.
- **`ALLOWANCE`** (giảm giá sau bán, Q-18): dòng là số tiền giảm trên dòng hóa đơn. Hóa đơn điều chỉnh rồi SAL-RET như trên, không có phiếu kho.

### 6.7 Phiếu thu đóng hóa đơn bán (FIN-RCV)

Như mục 5.4:
- `ReceiptService.SETTLEABLE_TYPES` thêm `SALES_INVOICE`;
- `CustomerPaymentReceived` thêm `salesInvoiceLines`;
- quy tắc FIN-RCV thêm dòng Có 131 lặp `salesInvoiceLines` với `settle_doc_type = SALES_INVOICE`.

## 7. Hóa đơn điện tử và cổng tích hợp (`platform`, `mep-integration`)

**Trong lõi (`platform`):**

| Phần | Nội dung |
|---|---|
| `plt.integration_job` | `job_type`, `source_doc_type`, `source_doc_id`, `payload` (jsonb), `status` (`PENDING`, `SENDING`, `SENT`, `SUCCEEDED`, `FAILED`), `attempts`, `next_attempt_at`, `last_error` (không chứa SQL). RLS theo tenant |
| `plt.integration_result` | `job_id` (duy nhất), `outcome` (`SUCCEEDED`, `FAILED`), `data` (jsonb), `document` (`bytea`, XML, tối đa 2 MiB), `sha256`, `applied_at`. Chỉ thêm, trừ cột `applied_at` |
| `IntegrationJobs` (cổng `platform.kernel`) | `create(jobType, sourceDocType, sourceDocId, payload)` trong transaction đang chạy |
| `IntegrationResultHandler` (cổng `platform.kernel`) | `jobType()`, `apply(IntegrationResultView)`. Một bean mỗi loại việc, thiếu thì lõi không khởi động |
| Job `integration-dispatch` (worker) | Theo từng tenant:<br>1. Transaction ngắn: `FOR UPDATE SKIP LOCKED` các việc `PENDING` đến hạn → `SENDING`, `attempts + 1`.<br>2. Gọi `POST {gateway}/api/integration/jobs` **ngoài** transaction, kèm `Idempotency-Key: <job id>`.<br>3. Transaction ngắn: `SENT`, hoặc `PENDING` với `next_attempt_at` lùi dần (1, 5, 30 phút, tối đa 6 lần, rồi `FAILED`).<br>Việc kẹt ở `SENDING` quá 10 phút trở lại `PENDING`; gửi lại an toàn vì gateway chống trùng theo id |
| Đường kết quả | `POST /api/integration/jobs/{id}/result` (client dịch vụ, `integration.callback:write`, service kiểm principal là `ServiceClient`) → hàm `SECURITY DEFINER` `plt.accept_integration_result` (ADR 0049) |
| Job `integration-results` (worker) | Theo từng tenant, mỗi kết quả chưa áp một transaction: gọi `IntegrationResultHandler.apply`, đặt `applied_at`, đổi trạng thái việc. Handler ném lỗi kỹ thuật thì lần sau thử lại; lỗi nghiệp vụ (hóa đơn đã hủy…) thì ghi vào việc và đánh dấu đã áp |
| Theo dõi | `GET /api/integration-jobs?status=` (`platform.integration-job:read`); metric `mep_integration_jobs{type,status}` (không nhãn tenant) |

Job ở `platform` dùng `JobRunner` và `WorkerScope` như các job sẵn có. Điểm chưa chốt "job của module nghiệp vụ" không bị chạm.

**Gateway (`mep-integration`, D-11):**
- Database riêng `mep_gateway` (role `mep_gateway`), tạo bằng `infra/db/init/04-gateway.sql`; volume dev có sẵn thì chạy tay như `03-cross-tenant.sql`. Flyway riêng của gateway.
- Bảng `gw.einvoice_job` (id việc của lõi là khóa chính, tenant, trạng thái, số lần gọi nhà cung cấp, kết quả) và nhật ký gửi/nhận (mục 9.1).
- `POST /api/integration/jobs`:
  - nhận token của client dịch vụ mới `mep-core-worker` (client credentials, audience `mep-integration`; realm thêm client nên phải xóa và nạp lại realm dev);
  - trùng id thì trả `202` như lần đầu.
- Worker nội bộ của gateway gọi `EInvoiceProvider.issue|adjust`, rồi gọi đường kết quả của lõi bằng token `mep-integration` (đã có, `CoreApiClient`). Gọi kết quả thất bại thì thử lại theo lịch.
- `SimulatedEInvoiceProvider` (bật bằng `mep.einvoice.provider=simulated`, mặc định ở `dev` và test):
  - cấp số tăng dần theo (tenant, ký hiệu), ngày phát hành = ngày nhận;
  - XML mẫu có trường chính của NĐ 123/2020, nay là NĐ 254/2026 (không có chữ ký thật);
  - cấu hình được để trả lỗi (thử luồng "chờ phát hành").
- Production không có nhà cung cấp thật thì gateway từ chối khởi động (giống `GatewayStartupGuard`).

## 8. Kế toán (`accounting`)

- **`ReceivableExposure`:** `OpenItemReceivableExposure` (gói `openitem`) đọc tổng `remaining` có dấu của khoản mở tài khoản cấp 1 `131` theo khách hàng, trong transaction của người gọi. Không khóa: khoản mở chỉ đổi theo bút toán, và kiểm hạn mức chấp nhận đọc số đã commit (ADR 0047).
- **Handler mới** (mỗi mã sự kiện một bean `PostingEventHandler`): PUR-GR, PUR-GR-REV, PUR-INV, PUR-SVC, FA-ACQ, SAL-DLV, SAL-DLV-REV, SAL-INV, SAL-RET, SAL-RET-GR, INV-OH, INV-ADJ, INV-TRF, INV-CSG-OUT, INV-CSG-IN. Đây là loại sự kiện mới, nên không cần `STOP_WORKERS_FIRST`.
- **Hậu xử lý tạo thẻ** (D-17):
  - Thêm điểm mở rộng trong `posting`: `PostingFollowUp` (theo mã sự kiện), chạy sau `GeneralLedger.post` trong cùng transaction.
  - Lỗi nghiệp vụ của nó trả về như `problemsOf`, để cả việc thành `ERROR` và bút toán rollback cùng.
  - Dùng cho FA-ACQ (thẻ TSCĐ) và INV-OH dòng 242 (thẻ chi phí chờ phân bổ).
- **Đối chiếu tồn – sổ cái** (K-12, D-18): `GET /api/inventory-reconciliation?date=` (`accounting.inventory-reconciliation:read`) so:
  - `InventoryApi.valuation(date)` theo nhóm × đơn vị;
  - với số dư sổ cái 152, 153, 155, 156, 157 theo đơn vị, tài khoản của nhóm lấy từ quy tắc mặc định đang dùng;
  - kèm số sự kiện kho chưa hạch toán hoặc lỗi.

  Đây là bằng chứng cho cổng 2. `valuation` của một ngày quá khứ tính lùi từ tồn hiện tại trừ các dòng phiếu ghi sổ sau ngày đó.
- **Khóa kỳ:** không thêm điều kiện mới. Sự kiện kho lỗi đã chặn khóa kỳ qua `PostingEventCloseCheck`. [CM] bước 1 và bước 7 của mục 7 chỉ có ý nghĩa khi có bình quân cuối kỳ (để sau).

## 9. Số dư đầu kỳ của GĐ 2 (mục 11.1, lát 6)

- **Tồn kho đầu kỳ:**
  - `ImportTarget` `OPENING_STOCK` của `inventory`: mặt hàng × kho × vị trí × lô × số lượng × giá trị.
  - Commit tạo một phiếu `STOCK_RECEIPT` `OPENING` nháp mỗi kho. Ngày phiếu do người tải tệp chọn, phải là ngày đầu tháng, và phải trùng ngày chuyển đổi của chứng từ số dư đầu kỳ. Màn đối chiếu ở mục 8 cho thấy chỗ lệch, vì `inventory` không đọc được chứng từ của `accounting`.
  - Duyệt như phiếu thường, **không phát sự kiện**, vì bút toán đầu kỳ do `OPENING_BALANCE` của kế toán ghi.
  - Đối chiếu: màn đối chiếu ở mục 8 phải ra 0 ở ngày chuyển đổi.
- **Đơn dở:**
  - `ImportTarget` `OPENING_PURCHASE_ORDER` và `OPENING_SALES_ORDER`, chỉ phần còn lại.
  - Tạo đơn nháp có cờ `opening = true`: bỏ kiểm hạn mức, giữ hàng khi duyệt như thường.
  - Duyệt bởi người khác người tải tệp lên.
- **Công nợ mở 131/331 đầu kỳ** đã có ở GĐ 1. Phiếu thu, phiếu chi đóng chúng bằng khớp tay (giới hạn của ADR 0045).

## 10. Quy tắc hạch toán mặc định (`DefaultPostingRules`)

Ký hiệu:
- `G` là năm khóa nhóm, theo thứ tự: 152 `RAW_MATERIAL`, 154 `SEMI_FINISHED` [CM], 155 `FINISHED_GOODS`, 156 `MERCHANDISE`, 153 `TOOLS`.
- "× G" nghĩa là năm dòng, một dòng mỗi nhóm.
- Đối tượng: KH là khách hàng, NCC là nhà cung cấp.
- Đơn vị là `orgUnitId` của sự kiện, trừ khi ghi khác.

| Mã | Nợ | Có | Ghi chú |
|---|---|---|---|
| PUR-GR | tài khoản của nhóm × G (`byGroup.*`) | 3388 theo NCC (`total`) | ADR 0048 |
| PUR-GR-REV | 3388 theo NCC | tài khoản của nhóm × G | Đảo phiếu nhập |
| PUR-INV | 3388 theo NCC (`grClearing`); 1331 (`vatAmount`); nhóm × G (`priceIncreaseByGroup.*`); 632 (`cogsIncrease`) | 331 theo NCC (`payable`, `dueDate`); nhóm × G (`priceDecreaseByGroup.*`); 632 (`cogsDecrease`) | |
| PUR-SVC | `line.expenseAccountCode` lặp `expenseLines` (đơn vị của dòng); 1331 | 331 theo NCC | |
| FA-ACQ | `assetAccountCode` (211x/213x); 1332 | 331 theo NCC | + tạo thẻ (D-17) |
| SAL-DLV | 632 (`totalCost`) | nhóm × G (`byGroup.*`); 157 (`consignmentAmount`) | |
| SAL-DLV-REV | nhóm × G; 157 | 632 | Đảo phiếu xuất |
| SAL-INV | 131 theo KH (`receivable`, `dueDate`) | 511 (`revenue`); 33311 (`vatAmount`) | Khoản mở 131 của hóa đơn |
| SAL-RET | 521 (`revenueReduction`); 33311 (`vatAmount`) | 131 theo KH, đóng hóa đơn gốc | |
| SAL-RET-GR | nhóm × G | 632 | |
| INV-OH | `line.expenseAccountCode` lặp `lines` (đơn vị chịu chi phí) | nhóm × G | Dòng 242 + thẻ (D-17) |
| INV-ADJ | 1381 (`shortageTotal`); nhóm × G (`surplusByGroup.*`) | nhóm × G (`shortageByGroup.*`); 3381 (`surplusTotal`) | [CM] |
| INV-TRF | nhóm × G, đơn vị `toOrgUnitId` | nhóm × G, đơn vị `fromOrgUnitId` | Chỉ khi khác đơn vị |
| INV-CSG-OUT | 157 | nhóm × G | |
| INV-CSG-IN | nhóm × G | 157 | |
| FIN-RCV | (như cũ) | thêm: 131 theo KH lặp `salesInvoiceLines`, đóng `SALES_INVOICE` | |
| FIN-PAY | thêm: 331 theo NCC lặp `supplierInvoiceLines`, đóng `SUPPLIER_INVOICE` | (như cũ) | |

- Dòng `SEMI_FINISHED` có ở mọi quy tắc nhưng GĐ 2 không sinh số khác 0 cho nó: chưa có sản xuất, mặt hàng bán thành phẩm chỉ nhập qua tồn đầu kỳ. [CM] TT99 ghi bán thành phẩm nhập kho vào 155 hay 154; danh mục TT99 155 là "Sản phẩm".
- Mỗi sự kiện mang `total`, hoặc tổng tương ứng, để quy tắc có dòng đối ứng một số tiền mà không phải cộng.
- Mục 6 của đặc tả (md và docx) sửa cùng lát cài quy tắc: PUR-GR Có 3388; thêm SAL-RET-GR, INV-TRF, INV-CSG-OUT, INV-CSG-IN, PUR-GR-REV, SAL-DLV-REV; 33311 thay 3331.

## 11. Quyền

Thêm vào `plt.permission` cùng migration của lát.

| Mã | Nhạy cảm, MFA | Vai trò mẫu |
|---|---|---|
| `inventory.stock-move:read\|create\|update\|approve` | | Thủ kho: tất cả; NV mua, NV bán: `read`, `create` (lập phiếu từ đơn) |
| `inventory.stock-balance:read` | | Thủ kho, NV bán, NV mua, kế toán |
| `inventory.stock-cost:read` | nhạy cảm | Kế toán, Kế toán trưởng, Giám đốc; **không** NV bán (mục 10.2) |
| `inventory.stock-count:read\|create\|approve` | | Thủ kho `create`; Kế toán trưởng, Giám đốc `approve` |
| `inventory.costing-policy:read\|update` | `update` cần MFA | Kế toán trưởng |
| `purchasing.requisition:read\|create\|approve` | | Mọi bộ phận `create`; trưởng bộ phận `approve` |
| `purchasing.rfq:read\|create\|update` | | NV mua |
| `purchasing.order:read\|create\|approve\|cancel` | | NV mua `create`; TP mua, Giám đốc `approve` |
| `purchasing.purchase-price:read` | nhạy cảm | NV mua, TP mua, kế toán; không NV bán, không thủ kho (mục 10.2: thủ kho không sửa đơn giá) |
| `purchasing.supplier-invoice:read\|create\|approve` | | Kế toán mua hàng; Kế toán trưởng `approve` |
| `purchasing.setting:read\|update` | | Kế toán trưởng |
| `sales.price-list:read\|create\|update` | | TP kinh doanh |
| `sales.quotation:read\|create\|approve` | | NV bán `create`; TPKD `approve` |
| `sales.order:read\|create\|approve\|cancel` | | NV bán `create`; TPKD, Giám đốc `approve` |
| `sales.invoice:read\|create\|approve` | | Kế toán bán hàng; TPKD **không** `update` hóa đơn đã phát hành (mục 10.2) |
| `sales.return:read\|create\|approve` | | NV bán `create`; TPKD `approve` |
| `sales.setting:read\|update` | | Giám đốc |
| `masterdata.customer-credit-limit:approve` | | Giám đốc, Kế toán trưởng (ADR 0050) |
| `platform.integration-job:read` | | Kế toán trưởng, quản trị |
| `accounting.inventory-reconciliation:read` | | Kế toán, Kế toán trưởng |

- Giá mua trên đơn mua, hóa đơn mua và giá vốn trên phiếu kho ẩn theo hai quyền nhạy cảm (trả `null`), không chặn cả chứng từ.
- `DutyPairs` giữ nguyên mã. `inventory.stock-move:post` trong `SOD-STOCK-LEDGER` không có trong danh mục, vì phiếu kho không có bước `post` riêng; cặp vẫn có tác dụng qua `create`, `update`, `approve`.
- Tenant đã có phải giao tay mọi quyền mới.

## 12. Chia lát, thứ tự và test

Mỗi lát một commit lớn (hoặc vài commit), qua `/verify` toàn bộ và review `mep-rule-reviewer` trước khi sang lát sau. Lát nào thêm handler thì thêm quy tắc mặc định, test hạch toán và mã lỗi cùng lát.

| Lát | Nội dung | Test chính |
|---|---|---|
| **0. Nền** | Hook `approvalFlowType()`, `requiresConfiguredFlow()`; `md.item.vat_category` và tham số `vat.rate.*`; `MasterDataUsage` và chặn đổi nhóm hạch toán; đề nghị tăng hạn mức (ADR 0050) | `ApprovalFlowResolver` chọn theo loại ngoại lệ; thiếu luồng thì 422; thuế suất tra theo ngày (hai mức chuyển giao); tăng hạn mức tự duyệt bị chặn, giảm có hiệu lực ngay, hạn mức đổi giữa chừng thì xung đột; cách ly tenant của bảng mới |
| **1. Kho lõi** | `inv.*` mục 4.1 (trừ kiểm kê); ba loại phiếu kho; `StockMoveSource`; giá bình quân di động và FIFO; lô, serial; giữ hàng; chuyển kho, gửi bán; INV-TRF, INV-CSG-OUT, INV-CSG-IN; `InventoryApi` | Kiểm khung chịu loại chứng từ theo dòng (việc đầu tiên); tồn không âm khi hai phiếu xuất đồng thời (hai luồng, PostgreSQL thật); giá bình quân và FIFO tính tay, xuất hết thì giá trị về 0; FIFO lấy nhiều lớp; serial tồn ≤ 1; giữ hàng đồng thời không vượt ATP; đảo phiếu nhập khi đã xuất bị chặn; phạm vi đơn vị của thủ kho (`OrgScope`); ẩn giá trị khi thiếu quyền; hạch toán INV-TRF và gửi bán đúng Nợ/Có; nguồn thử bằng `StockMoveSource` của test |
| **2. Mua** | Đề nghị mua, đơn mua, nhận hàng PUR-GR, hóa đơn mua `GOODS` PUR-INV với `adjustCost`, dung sai và cấp thêm, FIN-PAY đóng `SUPPLIER_INVOICE` | Duyệt đơn mua theo ngưỡng; người lập đơn mua không duyệt được phiếu nhập của đơn (M-5); nhận quá phần còn lại bị chặn; hai phiếu nhập đồng thời cùng dòng đơn không vượt; hàng không đạt không vào kho; 3388 về 0 sau hóa đơn; chênh lệch giá chia phần tồn và 632 (bình quân và FIFO, số tính tay); một khoản mở 331 mỗi hóa đơn và phiếu chi đóng được; hóa đơn lập hai lần một dòng nhập bị chặn |
| **3. Bán** | Bảng giá, báo giá, đơn bán (hạn mức qua `ReceivableExposure`, chiết khấu, luồng ngoại lệ, ATP, giữ hàng, đóng), giao hàng SAL-DLV, xuất từ kho gửi bán | Hai đơn cùng khách hàng đồng thời không cùng lọt hạn mức; đơn vượt hạn mức đi hai cấp TPKD rồi GĐ; đơn đi luồng thường mà vượt lúc duyệt thì 409; giữ phần có khi thiếu hàng; giao nhả giữ hàng; SAL-DLV Nợ 632 / Có 156 và Có 157 từ kho gửi bán; `ModularityTests` với `accounting → sales` |
| **4. Hóa đơn điện tử** | `plt.integration_job`/`_result`, hai job, hàm `SECURITY DEFINER`, đường kết quả; gateway: database, bảng, `EInvoiceProvider`, bản giả lập, client `mep-core-worker`; hóa đơn bán, SAL-INV; FIN-RCV đóng `SALES_INVOICE` | Việc ghi cùng transaction với hóa đơn và mất theo khi rollback; gửi lại cùng id không phát hành hai lần (gateway); lỗi nhà cung cấp → "chờ phát hành" → gửi lại thành công; kết quả gửi hai lần chỉ áp một lần; người dùng tenant gọi đường kết quả bị từ chối; hàm `SECURITY DEFINER` qua ba luật `SchemaLintIT`; SAL-INV ghi 131/511/33311 và một khoản mở; phiếu thu đóng hóa đơn; e2e vòng bán trên stack thật (`KeycloakIT` kiểu) |
| **5. Bổ sung** | Hàng trả lại và giảm giá (SAL-RET, SAL-RET-GR), kiểm kê INV-ADJ, INV-OH (cả dòng 242), PUR-SVC, FA-ACQ, RFQ, `PostingFollowUp` | Kiểm kê: số hệ thống đổi giữa chừng thì 409, thiếu/thừa hạch toán đúng, duyệt hai cấp; SAL-RET đóng hóa đơn gốc, giá vốn hàng trả theo lần giao gốc; FA-ACQ tạo thẻ và thẻ lỗi thì bút toán không ghi; INV-OH 242 tạo thẻ |
| **6. Đầu kỳ và cổng** | `OPENING_STOCK`, `OPENING_PURCHASE_ORDER`, `OPENING_SALES_ORDER`; đối chiếu tồn – sổ cái; bộ số liệu `docs/phases/gd2/data/`; test cổng `Gd2GateIT` | Vòng mua và vòng bán theo bộ số liệu khớp số tính tay; đối chiếu ra 0 ở ngày chuyển đổi và cuối kỳ mẫu; `OpenApiDocumentIT`, `npm run verify` |

Mỗi lát còn có các việc cố định:
- `SchemaLintIT` (bảng mới đúng quy ước, trigger chứng từ);
- `PermissionCatalogIT`;
- `ErrorCodeCatalogTest` và `check:error-codes`;
- `openapi.json` và `npm run gen:api`;
- `docs/thuat-ngu.md`, đặc tả mục 5 (md và docx) cho bảng mới;
- checklist và nhật ký GĐ 2;
- `CLAUDE.md` và `.claude/rules/` khi quy tắc đổi.

Giao diện của GĐ 2 không nằm trong các lát này (GĐ 0–1 cũng chỉ làm API). Cổng "chạy hết vòng" chứng minh bằng test API và e2e gọi API.

## 13. Quyết định thiết kế mới (cần duyệt)

| Mã | Quyết định | Lý do ngắn | Phương án khác |
|---|---|---|---|
| D-1 | Phương pháp giá ở `inv.costing_policy` (không ở `plt.tenant_setting`); ADR 0046 đã sửa theo | Cài đặt nghiệp vụ của kho; khóa tenant setting là của `platform.internal` | Mở API đọc tenant setting ở `PlatformApi` |
| D-2 | Ba loại chứng từ kho `STOCK_RECEIPT`/`STOCK_ISSUE`/`STOCK_TRANSFER` trên một bảng | Dãy số `PNK`, `PXK`, `PCK` liên tục riêng (ADR 0025 cấp số theo loại) | Một loại `STOCK_MOVE`, số chung một dãy |
| D-3 | Người lập phiếu kho là bộ phận đề nghị hoặc thủ kho; thủ kho xác nhận bằng duyệt; ADR 0046 đã sửa theo | Khớp `DutyPairs` (`stock-move:approve` là "xác nhận nhập kho") và tách nhiệm `FULL` | Chỉ thủ kho lập (khi đó người duyệt phải là thủ kho khác) |
| D-4 | Chênh lệch giá hóa đơn mua là bản ghi `inv.cost_adjustment`, không phải phiếu kho; ADR 0046 và 0048 đã sửa theo | Phiếu do hệ thống sinh không có ai duyệt riêng | Phiếu điều chỉnh giá trị số lượng 0 tự ghi sổ |
| D-5 | Đơn bán thiếu hàng không bị chặn: cảnh báo lúc trình, giữ phần có lúc duyệt | Đặc tả chỉ nói "kiểm ATP"; chặn cứng làm không bán được hàng sắp về | Chặn khi thiếu (`422`) |
| D-6 | Sự kiện kho mang số tiền theo năm nhóm hạch toán, quy tắc mỗi nhóm một dòng | Giữ ADR 0028 (`md` không biết tài khoản), không đổi bộ hạch toán | Thêm bảng ánh xạ nhóm → tài khoản ở `acc` |
| D-7 | Sáu mã sự kiện ngoài mục 6: SAL-RET-GR, INV-TRF, INV-CSG-OUT, INV-CSG-IN, PUR-GR-REV, SAL-DLV-REV | Quy tắc không rẽ nhánh được; hàng về và hóa đơn điều chỉnh là hai thời điểm | Dồn vào ít mã hơn, đổi bộ hạch toán để có điều kiện |
| D-8 | IQC: số lượng không đạt ghi trên dòng phiếu nhập, không vào kho | Đủ cho MVP, `qms` làm ở GĐ 3 | Nhận cả vào kho `DEFECTIVE` |
| D-9 | Luồng riêng của đơn ngoại lệ bằng hook `approvalFlowType()`; thiếu luồng thì từ chối trình; luồng mặc định nạp khi khởi tạo tenant | Luồng hiện chọn theo loại và số tiền, không theo điều kiện; rơi về một cấp là lỗ hổng | Cấp thêm `extraApprovalLevels` (dùng vai trò cấp cuối, không ra TPKD rồi GĐ được) |
| D-10 | Gửi việc tích hợp bằng job của `platform`, HTTP ngoài transaction; ADR 0049 đã sửa theo | Quy tắc "không gọi HTTP trong transaction ghi" | Handler outbox gọi HTTP trong transaction |
| D-11 | Gateway có database riêng `mep_gateway` (mục 9.1); lõi gọi gateway bằng client mới `mep-core-worker` | Gateway phải giữ việc và nhật ký; gateway hiện từ chối mọi đường | Gateway không lưu gì, lõi chờ đồng bộ |
| D-12 | Ngày hạch toán SAL-INV = ngày hóa đơn điện tử | Hóa đơn có hiệu lực từ ngày phát hành [CM] | Ngày chứng từ do người lập chọn |
| D-13 | Bảng giá chung và theo khách hàng; theo nhóm khách hàng để sau | `md` chưa có nhóm khách hàng | Thêm nhóm khách hàng vào `md` ngay |
| D-14 | RFQ không phải chứng từ | Không duyệt, không bút toán | Chứng từ có duyệt |
| D-15 | Đơn mua, đơn bán dừng ở `APPROVED`, đóng phần còn lại bằng `close`; không sửa đơn đã duyệt | Đơn không có bút toán; sửa đơn đã duyệt cần vòng duyệt lại (để sau) | Phiên bản đơn (amendment) |
| D-16 | Kiểm kê là chứng từ kho tự đổi tồn khi duyệt; số hệ thống so lại lúc duyệt | Một lần duyệt hai cấp là đủ; tránh phiếu điều chỉnh không người duyệt | Sinh phiếu điều chỉnh nháp sau kiểm kê |
| D-17 | FA-ACQ và CCDC 242 tạo thẻ trong handler kế toán (`PostingFollowUp`), cùng transaction bút toán | Q-10 (b); thẻ và bút toán cùng có hoặc cùng không | Hóa đơn tạo chứng từ ghi tăng nháp (Q-10 (a)) |
| D-18 | Đối chiếu tồn – sổ cái ở `accounting`, đọc `InventoryApi.valuation`; `accounting` thêm phụ thuộc gói gốc `inventory` | `inventory` không đọc được sổ cái (vòng) | Báo cáo ở `reporting` (GĐ 5) |
| D-19 | `md.item.vat_category` + tham số `vat.rate.<loại>`; dòng chứng từ chép thuế suất, sửa được | Thuế suất là tham số pháp lý (nguyên tắc 4); có thời kỳ giảm thuế theo mặt hàng | Thuế suất cố định trên mặt hàng |

## 14. Giới hạn đã biết của GĐ 2

- Chỉ VND (Q-12). Hóa đơn, công nợ ngoại tệ là lát sau cổng MVP.
- Không bình quân cuối kỳ, không giá đích danh theo lô.
- Không sửa đơn đã duyệt; không trả lại hàng mua, giảm giá hàng mua (dùng phiếu kế toán).
- Không hóa đơn thay thế; hóa đơn điện tử chỉ có bản giả lập cho tới khi chọn nhà cung cấp thật.
- Giao và lập hóa đơn lệch tháng thì 632 và 511 khác kỳ (ADR 0048).
- Chênh lệch giá phần đã xuất luôn vào 632.
- Tồn đầu kỳ không tự đối chiếu với chứng từ số dư đầu kỳ lúc duyệt, chỉ qua màn đối chiếu.
- Chưa có giao diện cho GĐ 2.

## 15. Cập nhật khi cài lát 1 (2026-12-22)

Điểm làm khác hoặc chi tiết hơn bản thiết kế ở trên:

- **Ba lớp con trên một bảng ngay từ đầu** (mục 4.2): `StockMove` trừu tượng, `@Inheritance(SINGLE_TABLE)`, cột phân biệt `direction`, lớp con `StockReceipt`, `StockIssue`, `StockTransfer`. Lý do: `documentType()` phải ổn định với khung (job toàn vẹn đọc loại từ metamodel JPA và truy vấn theo thực thể). Job `document-integrity` bỏ qua thực thể trừu tượng, nên mỗi lớp con được băm riêng. `@AuditTrail` gắn trên từng lớp con, vì annotation không kế thừa.
- **Quyền xem giá vốn là `inventory.cost:read`**, không phải `inventory.stock-cost:read`. Mã này đã có từ GĐ 0, là quyền nhạy cảm, đã nằm trong vai trò mẫu. Ẩn giá trị làm ở controller (`CostVisibility`), service vẫn trả thực thể đủ số.
- **Khóa của `byGroup` là camelCase**: `rawMaterial`, `semiFinished`, `finishedGoods`, `merchandise`, `tools` (mục 2.4). Đường dẫn trường của quy tắc (`FieldPaths`) không nhận dấu gạch dưới. Record dùng chung là `vn.mep.inventory.events.GroupAmounts`; sự kiện mua, bán của lát sau dùng lại nó.
- **Mã sự kiện ba phần** (INV-CSG-OUT, và sau này PUR-GR-REV, SAL-DLV-REV, SAL-RET-GR): mẫu mã ở `PostingEventHandler`, `PostingRuleController` và ràng buộc của `acc.posting_rule` nới thành `^[A-Z]{2,4}(-[A-Z]{2,6}){1,2}$` bằng migration mới `V202612241120`.
- **Một record cho ba sự kiện chuyển kho**: `StockTransferred` với ba loại outbox (`inv.StockTransferred`, `inv.ConsignmentGoodsSent`, `inv.ConsignmentGoodsReturned`), mỗi loại một handler. Loại chọn theo chiều thực của hàng: phiếu đảo của phiếu gửi bán phát INV-CSG-IN, vì kho đi và kho đến đổi chỗ. Giá trị 0 thì không phát.
- **Phiếu lập tay chỉ có `OPENING` và `TRANSFER`.** `PURCHASE`, `SALES_RETURN`, `SALES` chỉ lập từ nguồn. `OVERHEAD` (lát 5) và `PRODUCTION` (GĐ 3) bị từ chối `422 MEP-INV-STOCK-MOVE-INVALID`. Nhập thẳng vào kho `CONSIGNMENT` bị từ chối: hàng vào đó chỉ qua phiếu chuyển kho, để luôn có Nợ 157.
- **Đơn giá:** dòng nhập lấy đơn giá từ nguồn, hoặc do người lập nhập với `OPENING`. Dòng xuất và dòng chuyển không nhận đơn giá; giá do kho tính lúc ghi sổ.
- **Lô** tạo khi lưu dòng nhập (`Lots.findOrCreate`). Dòng xuất và dòng chuyển phải trỏ một lô đã có. `/api/lots` chỉ có đọc.
- **Phạm vi đơn vị** kiểm theo kho đi (đơn vị của phiếu) ở mọi thao tác ghi (`MasterDataApi.requireWriteScope`). Phiếu chuyển sang kho của đơn vị khác không cần quyền ở đơn vị đến.
- **Lúc trình** chỉ kiểm dữ liệu và gọi `StockMoveSource.check`, không cảnh báo sớm thiếu tồn. Tồn kiểm thật lúc ghi sổ, dưới khóa dòng.
- **Phiếu đảo không gọi `check` của nguồn.** Nguồn muốn chặn đảo (ví dụ phiếu xuất đã lập hóa đơn) thì ném lỗi trong `reversed`: lỗi đó rollback cả lần duyệt.
- **Phương pháp giá:** `inv.costing_policy` không có `locked_year`. Đổi phương pháp kiểm thẳng "năm hiện tại có phiếu `POSTED` nào không". Chưa có dòng thì phiên bản (`ETag`) là 0.
- **Giới hạn đã biết:** tenant chưa từng có dòng `inv.costing_policy` thì lần đổi phương pháp đầu tiên không khóa được dòng nào. Nếu nó trùng lúc với phiếu kho ghi sổ đầu tiên của năm, cả hai có thể cùng qua (phiếu ghi theo bình quân, rồi lớp FIFO dựng từ tồn sau phiếu đó). Cách sửa nếu cần: nạp sẵn một dòng `MOVING_AVERAGE` khi khởi tạo tenant.
- **Chưa làm ở lát 1:** `adjustCost` (lát 2), `valuation` (lát 6), kiểm kê (lát 5), xuất dùng chung (lát 5).

## 16. Cập nhật khi cài lát 2 (2026-12-23)

Điểm làm khác hoặc chi tiết hơn bản thiết kế ở trên:

- **Bảng dòng nhận hàng tên `pur.receipt_line`**, không phải `pur.invoiced_receipt_line` (mục 5.3). Mỗi dòng phiếu nhập mua đã ghi sổ thành một dòng (`stock_move_line_id` duy nhất), nhớ đơn mua, mặt hàng, kho, đơn vị, số đã nhận theo đơn vị cơ sở, giá tạm (`amount`), số và giá tạm đã lập hóa đơn, cờ `reversed`. Không phải chứng từ, không `@AuditTrail`, `mep_app` không xóa được. Dòng ghi lúc `StockMoveSource.posted`, cờ đảo lúc `reversed`. Lớp Java là `GoodsReceiptLine` (finance đã có thực thể `ReceiptLine` của phiếu thu, Hibernate không cho trùng tên thực thể). Khóa ngoại là khóa ghép (`tenant_id`, `purchase_order_id`, `purchase_order_line_id`) sang `pur.purchase_order_line`, không trỏ thẳng sang `pur.purchase_order`: dòng nhận hàng không phải dòng của đơn mua (`SchemaLintIT`, `DOCUMENT_LINE_WITHOUT_GUARD_TRIGGER`).
- **Số đã nhận và số không đạt của dòng đơn mua ghi bằng JDBC** (`updatable = false` ở thực thể), đọc lại bằng JDBC dưới khóa `FOR UPDATE` của đơn mua. Lý do: cập nhật qua JPA làm listener của khung ghi một dòng `EDIT` vào lịch sử của đơn đã duyệt. Thứ tự khóa luôn là đơn mua (theo id) → `pur.receipt_line` (theo id) → `inv.stock_balance`, ở cả nhận hàng, đảo phiếu nhập và duyệt hóa đơn.
- **Thêm `CheckPhase.REVERSE`**: phiếu đảo gọi `StockMoveSource.check(…, REVERSE)` sau bước đăng nhập hai lớp và trước khi khóa tồn (lát 1 không gọi `check` cho phiếu đảo). Đơn mua dùng nó để chặn đảo phiếu nhập đã có dòng nằm trên hóa đơn (`409 MEP-PUR-RECEIPT-INVOICED`) trước khi đụng tồn.
- **Kho của phiếu nhập là kho của đơn mua**, không đổi được (mục 5.2 cho nhận vào kho khác). Mỗi dòng phiếu nhập trỏ một dòng đơn mua, cùng mặt hàng. Lúc trình và mỗi lần duyệt, tổng (đạt + không đạt) của các dòng trỏ một dòng đơn không vượt phần còn lại (`409 MEP-PUR-RECEIPT-EXCEEDS-ORDER`). Lúc duyệt, người duyệt khác người lập đơn mua (`422 MEP-PUR-SELF-RECEIPT`, M-5). Lập phiếu vượt phần còn lại thì `422 MEP-INV-STOCK-MOVE-INVALID` ngay lúc lập.
- **Hóa đơn mua lát 2 chỉ có loại `GOODS`.** Mỗi dòng trỏ một dòng nhận hàng chưa đảo. Dòng nhận hàng phải thuộc đơn mua của cùng nhà cung cấp và kho của cùng đơn vị với hóa đơn. Số lượng tính theo đơn vị cơ sở, đơn giá cho một đơn vị cơ sở. Một dòng nhận hàng chỉ xuất hiện một lần trên một hóa đơn. Loại thuế GTGT lấy theo dòng đơn mua, thuế suất tra ở ngày hóa đơn. Hạn thanh toán là ngày hóa đơn cộng `paymentTermDays` của nhà cung cấp (`MasterDataApi.supplierPaymentTermDays`). Số hóa đơn (ký hiệu + số) không trùng theo nhà cung cấp, không phân biệt hoa thường. Chưa có phiếu đảo hóa đơn mua: sai thì lập phiếu kế toán điều chỉnh.
- **Giá tạm của dòng hóa đơn** = `amount × số lập / số đã nhận`, làm tròn VND. Lần lập hóa đơn cuối của một dòng nhận hàng nhận phần giá tạm còn lại, nên 3388 về đúng 0. Giá tạm tính lại lúc trình. Mỗi lần duyệt nó được tính lại dưới khóa: lệch thì `409 MEP-PUR-INVOICE-STALE` (một hóa đơn khác của cùng dòng nhận hàng vừa ghi; trả về nháp rồi trình lại). Vượt số còn lại là `409 MEP-PUR-INVOICE-QUANTITY-EXCEEDED`.
- **Lệch giá** quyết định lúc trình: có dòng mà |đơn giá − giá tạm/số lượng| × 100 / (giá tạm/số lượng) vượt dung sai, hoặc giá tạm 0 mà đơn giá dương. Lệch thì `extraApprovalLevels() = 1`, cố định tới lần trình sau (cột `price_variance`, `extra_approval_levels`). Dung sai mặc định 0%, đổi ở `PUT /api/purchasing-settings` (`purchasing.setting:update`, có `If-Match`; chưa có dòng thì phiên bản là 0).
- **Duyệt đủ cấp**: ghi số đã lập hóa đơn vào dòng nhận hàng, gọi `InventoryApi.adjustCost` cho dòng có chênh lệch, ghi phần chia vào dòng hóa đơn (`stock_adjustment`, `issued_adjustment`, bằng JDBC; dòng không chênh lệch nhận 0/0), rồi phát PUR-INV cùng transaction. Sự kiện mang `grClearing` (tổng giá tạm), `vatAmount`, `payable` (tổng hóa đơn), `priceIncreaseByGroup`/`priceDecreaseByGroup` (phần vào tồn theo nhóm, số dương) và `cogsIncrease`/`cogsDecrease` (632). Bút toán và `POSTED` do bộ hạch toán (`SupplierInvoicePostingTarget`). Một dòng 331 mỗi hóa đơn nên mỗi hóa đơn một khoản mở mang `dueDate`.
- **`adjustCost` (mục 4.3)**: phần vào tồn của chênh lệch `delta` của một dòng phiếu nhập (số nhập `qL`) là `delta × min(Q, qL) / qL` với bình quân di động (`Q` là tồn hiện tại của mặt hàng ở kho), `delta × còn lại của lớp do dòng tạo / qL` với FIFO (cộng cả vào lớp đó), làm tròn VND; phần còn lại vào 632. Phần giảm không đưa giá trị tồn hay lớp xuống dưới 0, phần thừa dồn sang hàng đã xuất. Mỗi dòng chứng từ nguồn một dòng `inv.cost_adjustment` (chỉ thêm). Ví dụ tính tay ở `PurchasingIT`: nhận 10 × 100, xuất 4, hóa đơn 10 × 110 → 60 vào tồn, 40 vào 632 ở cả hai phương pháp.
- **Quyền xem giá mua là `purchasing.price:read`**, không phải `purchasing.purchase-price:read` (mục 11). Mã này đã có từ GĐ 0, là quyền nhạy cảm, đã có trong vai trò mẫu. Giá ẩn ở controller (`PriceVisibility`), cùng cách với `CostVisibility` của kho. Quyền mới (không nhạy cảm, không MFA): `purchasing.requisition:read|create|approve`, `purchasing.order:read|create|approve|cancel`, `purchasing.supplier-invoice:read|create|approve`, `purchasing.setting:read|update`. Đóng đơn mua (`POST …/close`, lý do 10–500 ký tự) dùng `:cancel`.
- **Đề nghị mua thành đơn mua** (`POST /api/purchase-orders/from-requisition`): một đề nghị một đơn (`409 MEP-PUR-REQUISITION-USED`). Dòng chép từ đề nghị với đơn giá 0, người mua sửa giá rồi trình. Chưa có RFQ (giới hạn đã biết của GĐ 2).
- **FIN-PAY đóng hóa đơn mua**: `PaymentService` nhận `settleDocType = SUPPLIER_INVOICE`. `SupplierPaymentMade` có thêm danh sách `supplierInvoiceLines` (dòng quy tắc chỉ định loại cố định nên mỗi loại một danh sách). Quy tắc FIN-PAY mặc định có thêm một dòng Nợ 331 theo danh sách đó. Tenant đã có thì phải thêm tay dòng này vào quy tắc FIN-PAY, cùng ba quy tắc PUR-GR, PUR-GR-REV, PUR-INV.
- **Bản phát hành có ba loại sự kiện mới** (PUR-GR, PUR-GR-REV, PUR-INV) **phải dừng hết core-worker cũ trước khi thay core-api** (`STOP_WORKERS_FIRST=1`). Mục 10 (dòng "Handler mới") nói loại sự kiện mới không cần bước này: sai. `OutboxProcessor` đặt `DONE` cho sự kiện mà worker không có handler nào, nên worker cũ còn chạy khi core-api mới đã phát PUR-GR sẽ đóng sự kiện mà bộ hạch toán chưa bao giờ xử lý, không báo lỗi. Bản phát hành của lát 1 (INV-TRF, INV-CSG-OUT, INV-CSG-IN) cũng vậy; `docs/ops/trien-khai.md` mở rộng quy tắc cho cả loại sự kiện mới. Sự kiện FIN-PAY thêm trường `supplierInvoiceLines`: bộ hạch toán đọc payload theo quy tắc nên worker cũ vẫn hạch toán được, nhưng bước dừng worker đã bao cả trường hợp này.

## 17. Cập nhật khi cài lát 3 (2026-12-23)

Điểm làm khác hoặc chi tiết hơn bản thiết kế ở trên:

- **Báo giá dùng chức năng `sales.quote`**, không phải `sales.quotation` (mục 11): `sales.quote:create` đã có trong danh mục và vai trò mẫu từ GĐ 0. Quyền mới (không nhạy cảm, không MFA): `sales.price-list:read|create|update`, `sales.quote:read|approve`, `sales.order:cancel` (đóng đơn bán), `sales.setting:read|update`. `sales.order:read|create|approve` đã có từ GĐ 0. Vai trò mẫu: Nhân viên bán hàng thêm xem bảng giá, báo giá và kho; vai trò mới **Trưởng phòng kinh doanh** (`DefaultRoleTemplates.SALES_MANAGER`, đã có từ GĐ 0, nay giữ thêm quyền) giữ bảng giá, duyệt báo giá và đơn bán, đóng đơn, xem cài đặt, tồn và danh mục; Giám đốc thêm xem bảng giá, báo giá và sửa cài đặt bán hàng.
- **Luồng duyệt mẫu nằm ở `platform`** (`DefaultApprovalFlows`, gọi từ `TenantProvisioner` ngay sau vai trò mẫu), không phải `SalesTenantInitializer` (mục 6.3): luồng tham chiếu vai trò, mà vai trò mẫu do `platform` tạo; `TenantInitializer` của module khác không biết id vai trò. Ba luồng: `SALES_ORDER` (Trưởng phòng kinh doanh), `SALES_ORDER_EXCEPTION` (Trưởng phòng kinh doanh rồi Giám đốc), `QUOTATION` (Trưởng phòng kinh doanh), không giới hạn khoản tiền. Loại đã có luồng thì bỏ qua, vai trò không còn thì bỏ qua mẫu đó. Tenant đã khởi tạo từ trước phải tạo tay ba luồng ở `/api/approval-flows`; thiếu luồng `SALES_ORDER_EXCEPTION` thì đơn vượt hạn mức hoặc chiết khấu không trình được (`422 MEP-PLT-APPROVAL-FLOW-MISSING`), còn đơn thường rơi về một cấp.
- **Mức dùng hạn mức** (ADR 0047) = công nợ 131 còn mở của khách hàng (`ReceivableExposure`, `accounting` cài bằng `acc.open_item`, transaction `MANDATORY` của người gọi) + phần chưa lập hóa đơn (gồm thuế, chia theo số lượng cơ sở) của các đơn `APPROVED` khác của khách hàng + tổng gồm thuế của chính đơn. Phần chưa lập hóa đơn của đơn đã đóng tính theo số đã giao, của đơn chưa đóng theo số đặt. Hạn mức đọc qua `MasterDataApi.customerCreditLimit` (mới). Kiểm ở lúc trình và lúc duyệt cấp cuối, cả hai dưới khóa advisory theo khách hàng (`SalesLocks.customer`), nên hai đơn duyệt đồng thời xếp hàng và đơn sau thấy đơn trước. Đơn lưu `credit_limit` và `credit_exposure` lúc trình cho người duyệt xem.
- **Lý do ngoại lệ quyết lúc trình** (`exception_reason`: `CREDIT_LIMIT`, `DISCOUNT`, `CREDIT_LIMIT_AND_DISCOUNT`), cố định đến khi trả về nháp. Lúc duyệt cấp cuối, đơn có lý do bao hạn mức thì không kiểm lại hạn mức (Giám đốc đã duyệt vượt); đơn không có lý do đó mà nay vượt thì `409 MEP-SAL-CREDIT-LIMIT-EXCEEDED` (đơn ở lại `PENDING_APPROVAL`, người duyệt trả về nháp, trình lại thì đi luồng ngoại lệ). Mức chiết khấu tối đa ở `PUT /api/sales-settings` (`sales.setting:update`, `If-Match`, chưa có dòng thì phiên bản 0, mặc định 0%).
- **Thiếu hàng chỉ cảnh báo**: phản hồi `POST …/submit` là `{order, shortages[]}` (mặt hàng, số cần theo đơn vị cơ sở, ATP). **Giữ hàng lúc duyệt cấp cuối** đúng số đặt (đơn vị cơ sở) mỗi dòng; `InventoryApi.reserve` giữ phần có (`min(số xin, ATP)`), số giữ được ghi vào `reserved_quantity` bằng JDBC (như số đã nhận của đơn mua, mục 16, để không thành dòng `EDIT` của đơn đã duyệt). Đóng đơn (`POST …/close`, lý do 10–500 ký tự, `sales.order:cancel`) nhả hết phần còn giữ và đặt `reserved_quantity` về 0. Chưa có giữ bù khi hàng về sau lúc duyệt.
- **Giao hàng**: kho của phiếu xuất là kho của đơn bán; mỗi dòng phiếu trỏ một dòng đơn, cùng mặt hàng; tổng của các dòng trỏ một dòng đơn (đơn vị cơ sở) không vượt phần chưa giao lúc trình và mỗi lần duyệt (`409 MEP-SAL-DELIVERY-EXCEEDS-ORDER`, kiểm dưới khóa `FOR UPDATE` của đơn). Ghi sổ phiếu xuất thêm một dòng `sal.delivery_line` mỗi dòng phiếu (giá vốn lúc xuất, cờ kho gửi bán, số đã lập hóa đơn cho lát 4), cộng `delivered_quantity` và trừ `reserved_quantity` đúng phần kho đã nhả (phiếu xuất có nguồn tiêu phần giữ của chính dòng nguồn). Khóa ngoại của `sal.delivery_line` là khóa ghép sang `sal.sales_order_line` (như `pur.receipt_line`, mục 16).
- **SAL-DLV** (`sal.GoodsDelivered`): Nợ 632 `totalCost`, Có nhóm × G `byGroup` (phiếu từ kho thường), Có 157 `consignmentAmount` (phiếu từ kho gửi bán: hàng đã ở 157 từ lúc chuyển INV-CSG-OUT). Đảo phiếu xuất phát **SAL-DLV-REV** (`sal.GoodsDeliveryReversed`, cùng record, `reversal = true`), quy tắc đối xứng; bị chặn khi một dòng giao đã lên hóa đơn (`409 MEP-SAL-DELIVERY-INVOICED`, ở `CheckPhase.REVERSE`). Hai loại sự kiện mới nên bản phát hành dừng core-worker cũ trước (`STOP_WORKERS_FIRST=1`); tenant đã có thêm tay hai quy tắc.
- **`accounting → sales`** chỉ để cài `ReceivableExposure` (ADR 0047); `sales` không phụ thuộc `accounting`.
- **Lát 3 chỉ bán mặt hàng lưu kho**: dịch vụ trên đơn bán và báo giá bị từ chối (`MEP-SAL-ORDER-INVALID`/`QUOTATION-INVALID`), làm cùng hóa đơn bán dịch vụ ở lát sau.
- **`sales` cài `MasterDataUsage`** (`SalesMasterDataUsage`): chặn ngừng dùng khách hàng còn đơn bán chưa đóng (nháp, chờ duyệt, đã duyệt chưa đóng) hoặc báo giá nháp, chờ duyệt; mặt hàng và kho còn trên đơn bán chưa đóng.
- **Bảng giá** (đầu và dòng có `@AuditTrail`): sửa thay cả bộ dòng, nạp đầu bằng `PESSIMISTIC_FORCE_INCREMENT` rồi so `If-Match + 1` để ETag tăng theo dòng; ngừng dùng và dùng lại ở `POST …/deactivate|reactivate`. Giá gợi ý (`GET /api/price-lists/suggested-price`) và giá điền sẵn khi dòng không có đơn giá: bảng riêng của khách hàng còn hiệu lực trước, rồi bảng chung, mỗi loại lấy `valid_from` lớn nhất.

## 18. Cập nhật khi cài lát 4 (2026-12-23)

Điểm làm khác hoặc chi tiết hơn bản thiết kế ở trên:

- **Bảng là `sal.invoice`, `sal.invoice_line`, `sal.einvoice_document`**; loại chứng từ `SALES_INVOICE`, số `HDB-…`, `FULL`, luồng theo tổng thanh toán. Không có `sal.invoiced_delivery_line` (mục 6.5): cột `invoiced_quantity` của `sal.delivery_line` (lát 3) đã chặn lập hai lần, kiểm dưới khóa đơn bán → dòng giao hàng ở mỗi lần duyệt (`409 MEP-SAL-INVOICE-QUANTITY-EXCEEDED`). API lập là `POST /api/sales-invoices` với các dòng `{deliveryLineId, quantity}`, chọn dòng ở `GET /api/delivery-lines?customerId=` (như hóa đơn mua), không phải `…/from-deliveries`.
- **Số tiền dòng** = thành tiền sau chiết khấu của dòng đơn × số lập / số đặt, làm tròn VND từng dòng. Đơn lập nhiều hóa đơn thì tổng các hóa đơn có thể lệch tổng đơn vài đồng. Số lượng và đơn giá trên hóa đơn theo **đơn vị cơ sở**.
- **Thuế suất tra theo ngày hóa đơn**, không chép từ dòng đơn (mục 6.5): thuế suất đổi giữa ngày đơn và ngày hóa đơn thì chép là sai luật; hóa đơn mua (lát 2) cũng làm vậy. Loại thuế vẫn lấy của dòng đơn. [CM] Ngày hóa đơn điện tử do nhà cung cấp trả có thể sang ngày sau ngày chứng từ.
- **Người bán** là pháp nhân đứng đầu nhánh cây tổ chức của đơn vị bán hàng (`MasterDataApi.legalEntityOf`), phải có mã số thuế mới trình được. Địa chỉ người bán là cấu hình của nhà cung cấp ở gateway.
- **SAL-INV mang `docNo` là số hóa đơn điện tử** `<ký hiệu>-<số>`, nên bút toán và khoản mở 131 hiện số hóa đơn (ADR 0049, mục 6); số nội bộ `HDB-…` ở `internalNo`. Hạn thu = ngày hóa đơn điện tử + số ngày được nợ của khách hàng lúc lập.
- **Các cột `einvoice_*` ghi bằng JDBC** (`EInvoiceState`), tăng `version`, như số đã nhận của đơn mua (mục 16): chúng đổi sau khi duyệt, ghi qua JPA thì thành dòng `EDIT` của hóa đơn đã duyệt.
- **Mức dùng hạn mức công nợ thêm hóa đơn `APPROVED` chưa ghi sổ.** Hóa đơn duyệt xong thì đơn bán hết "chưa lập hóa đơn", nhưng khoản mở 131 chỉ có khi hóa đơn đã phát hành và hạch toán. Không cộng thì khách hàng có hóa đơn chờ phát hành được bán vượt hạn mức.
- **Ba kết quả của một việc** (`IntegrationResultHandler.Outcome`): `SUCCEEDED`, `REJECTED` (hệ thống ngoài từ chối dứt khoát) và `UNDELIVERED` (hết 6 lần gửi mà gateway chưa xác nhận). Nguyên tắc: **không biết chắc thì không bao giờ tạo việc mới**, vì gateway chống trùng theo id việc.
  - Gửi lại (`POST …/{id}/reissue`, `sales.invoice:approve`, `If-Match`) sau `REJECTED` tạo việc mới với thông tin người mua, người bán hiện tại; sau `UNDELIVERED` đặt lại đúng việc cũ, giữ nội dung cũ.
  - Kết quả thật về muộn cho một việc `UNDELIVERED` vẫn được áp.
  - Gateway không bao giờ đổi lỗi tạm thời của nhà cung cấp thành từ chối: nó thử lại mãi, giãn dần tới một giờ; hóa đơn ở lõi vẫn "chờ phát hành".
- **Job gửi dừng ở lỗi đầu tiên nói rằng cả gateway đang hỏng** (không với tới, 5xx, 401, 403) và lần chạy đó `FAILED` (cảnh báo `JobFailing`). Việc khác không tốn lượt thử, job không chờ timeout hàng loạt. Hai job chạy mỗi phút, lệch nhau 30 giây.
- **Khóa:** gửi lại khóa việc trước rồi mới khóa hóa đơn, cùng thứ tự với job áp kết quả.
- **Worker không có `MEP_WORKER_CLIENT_SECRET`** thì vẫn khởi động; việc nằm chờ và job `integration-dispatch` `FAILED` khi có việc đến hạn.
- **Gateway:** database `mep_gateway` (role cùng tên là chủ), bảng `gw.einvoice_job`, `gw.exchange_log`, `gw.simulated_invoice`. Nhận việc xong là 202; bộ chạy nội bộ (5 giây) gọi nhà cung cấp rồi báo lõi. Bản gateway giữ một việc bằng cách đẩy `next_attempt_at` tới 5 phút, nên chết giữa chừng thì việc tự được nhận lại. `EInvoiceProvider.issue` nhận id việc làm khóa chống trùng và bản cài thật phải tôn trọng nó. `EInvoiceProviderGuard` từ chối khởi động khi không có nhà cung cấp, hoặc `simulated` mà thiếu profile `dev`: **chưa chạy được gateway ở production** cho tới khi có nhà cung cấp thật.
- **Readiness của gateway vẫn chỉ là trạng thái tiến trình:** database hỏng thì core-worker nhận 5xx và gửi lại sau.
- **FIN-RCV** thêm danh sách `salesInvoiceLines` và một dòng Có 131 đóng `SALES_INVOICE`, như FIN-PAY ở lát 2.
- **`sales` chặn ngừng dùng khách hàng** còn hóa đơn bán chưa ghi sổ.
- **Một loại sự kiện mới (SAL-INV)** nên bản phát hành dừng core-worker cũ trước (`STOP_WORKERS_FIRST=1`). Tenant đã có thêm tay quy tắc SAL-INV, dòng `salesInvoiceLines` của FIN-RCV và giao quyền `sales.invoice:*`, `platform.integration-job:read`.

Giới hạn đã biết: chưa hủy được hóa đơn bị từ chối mà không sửa được nguyên nhân (ví dụ mã số thuế người mua sai, đã khóa sau khi duyệt khách hàng), nó ở lại `APPROVED` và giữ số đã lập hóa đơn; làm khi chọn nhà cung cấp thật, vì hủy cần biết chắc nhà cung cấp chưa phát hành. Tệp XML nằm ở cả `plt.integration_result` lẫn `sal.einvoice_document`; bản của `sal` là bản lưu trữ.

## 19. Cập nhật khi cài lát 5 (2026-12-23)

Lát 5 làm theo ba phần, mỗi phần một commit: **5a** hàng bán bị trả lại và giảm giá, **5b** kiểm kê và xuất dùng chung, **5c** mua dịch vụ, tài sản cố định và RFQ.

**5a. Hàng bán bị trả lại và giảm giá (mục 6.6):**

- `sal.sales_return` (`SALES_RETURN`, số `TL-…`, `FULL`, luồng theo tổng giảm), `sal.sales_return_line`, `sal.return_receipt_line`. **Mỗi chứng từ của đúng một hóa đơn đã phát hành**: hóa đơn điều chỉnh trỏ về một hóa đơn gốc và SAL-RET đóng khoản mở của nó.
- **Số tiền trả lại do hệ thống tính** từ phần còn lại của dòng hóa đơn (sau các lần trả, giảm đã duyệt), chia theo số lượng: lần trả cuối nhận đúng phần dư, tổng giảm không bao giờ lệch hóa đơn. Giảm giá thì người lập nhập số tiền. Thuế theo **thuế suất của hóa đơn gốc**, không tra lại theo ngày.
- Mỗi lần duyệt khóa hóa đơn gốc rồi tính lại: vượt phần còn lại là `409 MEP-SAL-RETURN-EXCEEDS-INVOICE`, số tiền đã đổi vì chứng từ khác vừa duyệt là `409 MEP-SAL-RETURN-STALE`.
- **Hóa đơn điều chỉnh** đi cùng đường với hóa đơn bán: loại việc `EINVOICE_ADJUST`, `EInvoiceProvider.adjust`, gửi lại, tệp XML (`sal.einvoice_document` thêm cột `sales_return_id`). Hóa đơn điều chỉnh giả lập ghi số âm và dùng chung dãy số.
- **Hàng về kho độc lập với hóa đơn điều chỉnh**: phiếu nhập `SALES_RETURN` lập được từ khi chứng từ duyệt đủ cấp, vào kho của chứng từ (không phải kho gửi bán), theo đơn vị cơ sở, giá là giá vốn một đơn vị của lần giao gốc. Số đã về ở bảng riêng `sal.return_receipt_line` chứ không phải cột đếm, vì chứng từ có thể đã ghi sổ (trigger khóa dòng).
- **Thêm mã `SAL-RET-REV`** (ngoài sáu mã của D-7) cho phiếu đảo của phiếu nhập hàng trả lại: phiếu kho nào cũng đảo được nên phải có bút toán đảo. Mã sự kiện tối đa ba phần nên không đặt được `SAL-RET-GR-REV`.
- Hóa đơn đã thu đủ tiền rồi mới trả hàng: phần Có 131 không còn gì để đóng, nằm lại làm khoản phải trả khách. Trả tiền lại cho khách bằng phiếu kế toán (phiếu chi chỉ trả nhà cung cấp).
- Quyền `sales.return:read|create|approve` (NV bán lập, Trưởng phòng kinh doanh duyệt). Tenant đã có làm tay quyền và ba quy tắc SAL-RET, SAL-RET-GR, SAL-RET-REV; ba loại sự kiện mới nên dừng core-worker cũ trước.

**5b. Kiểm kê và xuất dùng chung (mục 4.6, 4.7):**

- **Xuất dùng chung** là phiếu xuất `OVERHEAD` lập tay. Nơi chịu chi phí nằm ở năm cột mới của `inv.stock_move_line`. So với mục 4.7 có thêm `allocation_expense_account` (627, 641, 642): dòng qua 242 phải nói trước chi phí sẽ phân bổ vào tài khoản nào, vì thẻ chi phí chờ phân bổ cần nó. Số tháng phân bổ từ 2 đến 120, tháng bắt đầu không trước tháng của phiếu.
- `PostingFollowUp` (mục 8) có hai bước: `problemsOf` kiểm trước khi ghi bút toán và **trả** lỗi (sự kiện vào hàng đợi lỗi, không có bút toán, không có thẻ), `apply` tạo thẻ sau khi ghi. Thẻ mang mã `<số phiếu>-<số dòng>` và chứng từ nguồn (`acc.deferred_expense.source_doc_type`, `source_doc_id`).
- **Thêm mã `INV-OH-REV`** (ngoài sáu mã của D-7) cho phiếu đảo của phiếu xuất dùng chung, như SAL-RET-REV. **Phiếu có dòng qua 242 không đảo được** (`422 MEP-INV-NOT-REVERSIBLE`): thẻ không có đường hủy và có thể đã phân bổ; sai thì điều chỉnh bằng phiếu kế toán.
- **Kiểm kê** `inv.stock_count` (`STOCK_COUNT`, số `KK-…`, `R10`, `FULL`), API `/api/stock-counts`. Dòng là một chỗ để hàng (mặt hàng, vị trí, lô), theo đơn vị cơ sở. Lập thì hệ thống chép mọi chỗ còn tồn của kho hoặc của các mặt hàng chọn; người đếm thêm được dòng cho hàng thấy ở chỗ hệ thống không có. Mặt hàng có hạn dùng chỉ thêm được lô đã có.
- Trình cần mọi dòng có số đếm. Hàng thừa của mặt hàng không còn tồn ở kho cần đơn giá do người lập nhập.
- **Bắt buộc có luồng duyệt cấu hình** (`requiresConfiguredFlow`): thiếu luồng thì không trình được, không rơi về một cấp. Luồng mẫu `STOCK_COUNT` hai cấp, Kế toán trưởng rồi Giám đốc.
- Số hệ thống so lại lúc trình và ở **mỗi** lần duyệt; lệch là `409 MEP-INV-STOCK-COUNT-STALE`. Chỉ các dòng có trên biên bản được so: hàng nhập vào một chỗ mới sau lúc chép không làm biên bản cũ đi.
- Ghi sổ: hàng thiếu trước, hàng thừa sau (serial để nhầm vị trí thì rời chỗ cũ rồi mới vào chỗ mới). Giá của hàng thừa là giá bình quân chụp trước khi điều chỉnh. Hàng thiếu lấn vào phần đang giữ cho đơn bán là `409 MEP-INV-INSUFFICIENT-STOCK`: đóng đơn để nhả hàng rồi duyệt lại.
- Không có phiếu đảo: kiểm sai thì kiểm kê lại. Không kiểm kê kho hàng gửi bán (tồn ở 157, đối chiếu với đại lý).
- Quyền `inventory.stock-count:read|create|approve` (Thủ kho lập; Kế toán trưởng, Giám đốc duyệt). Tenant đã có làm tay quyền, luồng `STOCK_COUNT` và ba quy tắc INV-OH, INV-OH-REV, INV-ADJ; ba loại sự kiện mới nên dừng core-worker cũ trước.

**5c. Mua dịch vụ, mua tài sản cố định và yêu cầu báo giá (mục 5.1, 5.3):**

- **Hóa đơn `SERVICE` và `ASSET`** dùng chung chứng từ, API và vòng đời của hóa đơn hàng hóa (`/api/supplier-invoices`, thêm `kind`, mặc định `GOODS`). Dòng nằm ở hai bảng riêng `pur.supplier_invoice_service_line`, `pur.supplier_invoice_asset_line`, vì bảng dòng hàng hóa bắt buộc trỏ dòng nhận hàng. Mỗi hóa đơn chỉ có dòng của đúng loại của nó, loại không đổi sau khi lập.
- **Một hóa đơn tài sản có nhiều tài sản** (mục 5.3 viết "một dòng"): số hóa đơn không trùng theo nhà cung cấp, nên hóa đơn có hai máy mà chỉ cho một dòng thì không nhập được. Mỗi dòng một thẻ, mã `<số hóa đơn>-<số dòng>`.
- Người lập nhập tiền trước thuế (VND nguyên), thuế suất tra theo ngày hóa đơn. Mỗi lần duyệt kiểm lại tham chiếu và thuế suất (`409 MEP-PUR-INVOICE-STALE`). Không có giá tạm nên không có chênh lệch giá và cấp duyệt thêm.
- Mua hàng chỉ kiểm số hiệu tài khoản theo nhóm (627, 641, 642; 211, 213; 214). Tài khoản không hạch toán được thì sự kiện vào hàng đợi lỗi của kế toán, hóa đơn ở lại `APPROVED`.
- **Thẻ TSCĐ** do `PurchasedAssetCards` (`PostingFollowUp` của FA-ACQ) tạo cùng transaction với bút toán. Nó thử trước cặp chi phí khấu hao và hao mòn: tài khoản sai thì không có bút toán và không có thẻ. Thẻ nhớ chứng từ nguồn (`acc.fixed_asset.source_doc_type`, `source_doc_id`), khấu hao như thẻ của chứng từ ghi tăng. Chứng từ ghi tăng `acc.asset_acquisition` (ADR 0038) vẫn dùng được; nhập cùng một hóa đơn ở cả hai nơi sẽ ghi hai lần, hệ thống không chặn.
- **Yêu cầu báo giá** `pur.rfq` (`/api/rfqs`): dòng nhập tay hoặc chép từ đề nghị mua đã duyệt, không đổi sau khi lập. Giá của từng nhà cung cấp ghi ở `PUT …/quotes/{supplierId}` (thay cả báo giá), phản hồi có tổng tiền của nơi báo đủ để so sánh. Không bỏ được nhà cung cấp đã báo giá.
- `POST …/close` chọn nhà cung cấp đã báo đủ mọi dòng, sinh đơn mua nháp theo giá đó (người đóng cần thêm `purchasing.order:create`); đơn giữ `rfq_id` và đề nghị mua gốc. Đơn nháp bị xóa thì đóng lại được, để chọn nơi khác. Hủy cần lý do 10–500 ký tự.
- **`purchasing` cài `MasterDataUsage`** (`PurchasingMasterDataUsage`; mục 2.6, sót ở lát 2): chặn ngừng dùng nhà cung cấp còn đơn mua dở, còn hàng đã nhận chưa có hóa đơn, còn hóa đơn mua chưa ghi sổ hoặc còn trong yêu cầu báo giá đang mở; mặt hàng, kho còn trên đơn mua dở; mặt hàng còn trong yêu cầu báo giá đang mở.
- Quyền `purchasing.rfq:read|create|update` (NV mua hàng đủ ba, người duyệt đơn mua được đọc). Ba mã `MEP-PUR-RFQ-*`. Tenant đã có làm tay quyền và hai quy tắc PUR-SVC, FA-ACQ; hai loại sự kiện mới nên dừng core-worker cũ trước.
- Chưa làm: một hóa đơn lẫn hàng hóa với dịch vụ, chi phí mua (vận chuyển) cộng vào giá trị tồn, phiếu đảo hóa đơn mua, gửi yêu cầu báo giá qua email.

## 20. Cài đặt lát 6: khác và bổ sung so với thiết kế

Lát 6 làm theo ba phần: 6a tồn đầu kỳ và đối chiếu tồn – sổ cái, 6b đơn mua và đơn bán đang dở, 6c cổng GĐ 2.

**6a. Tồn đầu kỳ và đối chiếu tồn – sổ cái (mục 8, 9):**

- **Mẫu nhập `OPENING_STOCK`** (`OpeningStockImportTarget`, `inventory`): ngày chuyển đổi là một cột của tệp, vì khung nhập không có tham số nào ngoài tệp. Ngày phải là ngày đầu tháng và giống nhau ở mọi dòng. Số lượng theo đơn vị cơ sở, mỗi serial một dòng. Quyền `inventory.stock-move:create`, và phạm vi đơn vị của kho được kiểm khi ghi.
- **Nhập tổng giá trị, không nhập đơn giá:** dòng phiếu tồn đầu kỳ nhận thêm `amount` (cả ở `POST /api/stock-moves`), đơn giá suy ra. Nhập theo đơn giá bốn số lẻ thì tổng lệch vài đồng so với số dư tài khoản. Chỉ dòng `OPENING` nhận `amount`, và không nhận cùng `unitCost`.
- Mỗi kho một phiếu nháp; kho có hơn 500 dòng thì chia thành nhiều phiếu, vì một phiếu tối đa 500 dòng.
- **Chặn nạp trùng:** cùng mặt hàng, kho, vị trí, lô đã có trên một phiếu tồn đầu kỳ khác (kể cả nháp, trừ phiếu đã bị đảo) thì dòng báo lỗi. Muốn nạp lại thì xóa bản nháp hoặc đảo phiếu cũ.
- **Đối chiếu** `GET /api/inventory-reconciliation?date=` (`accounting.internal.reconciliation`, quyền `accounting.inventory-reconciliation:read`): sáu tài khoản cấp 1 là 152–157. Thiết kế liệt kê năm; 154 thêm vào vì nhóm bán thành phẩm hạch toán vào 154. So theo tài khoản cấp 1, nên quy tắc dùng tài khoản chi tiết (1521) vẫn khớp.
- Mỗi tài khoản có tổng và phần chia theo đơn vị; `matched` xét trên tổng. Số dư đầu kỳ của sổ cái ghi ở đơn vị của chứng từ số dư đầu kỳ, còn tồn nằm ở đơn vị của kho, nên hai đơn vị có thể lệch ngược nhau trong khi tài khoản khớp.
- Kèm số sự kiện kho chưa hạch toán: `waitingEvents` (chưa nhận, tính mọi ngày vì outbox không mang ngày chứng từ), `errorEvents`, `ignoredEvents` (tới ngày đối chiếu). Danh sách mã sự kiện suy từ quy tắc mặc định có dòng ở sáu tài khoản đó.
- `InventoryApi.valuation(date)` lấy tồn hiện tại trừ phiếu kho, điều chỉnh giá trị và biên bản kiểm kê đã ghi sổ có ngày sau `date`.
- `MasterDataApi` thêm tra mặt hàng, kho, vị trí, đơn vị tính theo mã (`itemIdByCode`…) và `accountingGroups`; `platform.kernel` thêm `ImportRowReader` cho mẫu nhập của module nghiệp vụ.
- Tenant đã có phải giao tay quyền `accounting.inventory-reconciliation:read`. Không có loại sự kiện mới.
- Giới hạn: phần chi phí dở dang của sản xuất trên 154 (GĐ 3) sẽ hiện thành chênh lệch; tenant đổi quy tắc sang tài khoản cấp 1 khác cho một nhóm hàng thì đối chiếu cũng lệch.

**6b. Đơn bán và đơn mua đang dở (mục 9):**

- **Hai mẫu nhập** `OPENING_SALES_ORDER` (`OpeningSalesOrderImportTarget`, `sales`) và `OPENING_PURCHASE_ORDER` (`OpeningPurchaseOrderImportTarget`, `purchasing`). Mỗi dòng tệp là một dòng đơn, chỉ phần còn lại; các dòng cùng số đơn ở sổ cũ thành một đơn nháp, tối đa 200 dòng. Quyền `sales.order:create`, `purchasing.order:create`.
- **Cột `opening_ref` thay cho cờ `opening`:** giữ số đơn ở sổ cũ, có số là đơn đầu kỳ. Số này duy nhất trong tenant (không phân biệt hoa thường), nên một đơn cũ chỉ nạp một lần; xóa bản nháp thì nạp lại được. API trả `openingRef` ở đơn bán và đơn mua.
- **Ngày đơn là ngày chuyển đổi** (cột của tệp, ngày đầu tháng, giống nhau ở mọi dòng), không phải ngày ở sổ cũ: số chứng từ và thuế suất theo ngày đơn. Đơn bán đã trễ hẹn giao thì để trống ngày giao.
- **Đơn bán đầu kỳ không kiểm hạn mức công nợ** lúc trình và lúc duyệt, và không ghi mức dùng hạn mức. Đơn đã duyệt vẫn chiếm hạn mức của các đơn sau, và giữ hàng khi duyệt như thường. Chiết khấu vẫn kiểm theo mức tối đa: vượt thì đi luồng ngoại lệ.
- **Bản nháp đơn bán đầu kỳ không sửa được** (`422 MEP-SAL-ORDER-INVALID`): nếu sửa được thì ai có `sales.order:create` cũng bán vượt hạn mức qua nó. Sai thì xóa bản nháp và nhập lại tệp. Đơn mua đầu kỳ sửa như đơn thường.
- Mẫu nhập không khóa theo thời gian: ai có quyền nhập tệp và quyền lập đơn bán thì sau này vẫn nạp được đơn không kiểm hạn mức. Chặn bằng quyền (`platform.import-batch:*` chỉ có ở vai trò mẫu Quản trị doanh nghiệp) và người duyệt thấy `openingRef` trên đơn.
- Đơn vị của đơn lấy theo `org_unit_code`, trống thì là đơn vị của kho.
- Phần tính dòng đơn mua tách ra `PurchaseOrderPricing`, để mẫu nhập và đơn lập tay kiểm như nhau (bán đã có `SalesLinePricing`).
- Không có quyền mới, loại sự kiện mới hay việc làm tay cho tenant đã có.
- Chưa làm: hàng đã nhận hoặc đã giao trước ngày chuyển đổi mà chưa có hóa đơn (nằm ở số dư 3388, 131 đầu kỳ, xử lý bằng phiếu kế toán).

**6c. Cổng GĐ 2:**

- **`Gd2GateIT`** (`mep-core/src/test/java/vn/mep`) chạy 26 nghiệp vụ của [bộ số liệu](data/README.md) hai lần: bình quân di động và FIFO. Tenant được đăng ký và khởi tạo bằng job thật; mọi thao tác nghiệp vụ đi qua REST, người dùng chỉ có quyền của **vai trò mẫu** đọc từ bảng `plt` (thêm vai trò "Trưởng phòng mua" do quản trị doanh nghiệp tạo).
- So với số tính tay: từng bút toán, số dư mọi tài khoản, tồn và lô, khoản mở, số đã nhận, đã giao, đã lập hóa đơn của đơn, đối chiếu tồn – sổ cái tại 31/01 và 31/03, không sự kiện nào ở hàng đợi lỗi, mã băm chứng từ còn khớp.
- **`GET /api/updates`:** mỗi lần trình một chứng từ (mọi loại trong vòng), id của nó có ở lần hỏi kế tiếp; hóa đơn điện tử phát hành xong cũng vậy.
- **Hóa đơn điện tử trong test này** đi qua gateway giả của `mep-core` (`StubIntegrationGateway`). Bản giả lập `SimulatedEInvoiceProvider` nằm ở tiến trình gateway, do `infra/docker/smoke.sh` chạy.
- **Bộ số liệu sửa một chỗ:** xuất dùng chung (nghiệp vụ 23) ghi vào 6272, không phải 627. Số tiền không đổi. 627 là tài khoản tổng hợp của danh mục TT99 nên không hạch toán thẳng được.
- **Giới hạn thấy khi chạy cổng:** phiếu xuất dùng chung nhận 627 mà không báo lỗi, vì `inventory` chỉ kiểm theo nhóm số hiệu và không gọi `accounting`. Phiếu ghi sổ tồn xong, sự kiện mới vào hàng đợi lỗi hạch toán. Khi đó đảo phiếu rồi lập lại với tài khoản chi tiết, và bỏ qua hai sự kiện lỗi (suy từ code, chưa có test cho đường này). Giao diện nên chỉ cho chọn tài khoản hạch toán được.
- Khi đơn đã nhận đủ, bản nháp phiếu nhập thêm bị từ chối ngay lúc lập (`422 MEP-INV-STOCK-MOVE-INVALID`). `409 MEP-PUR-RECEIPT-EXCEEDS-ORDER` là của phiếu đã lập trước đó mà chưa duyệt. Test kiểm cả hai.
