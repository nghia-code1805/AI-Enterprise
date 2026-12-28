# GĐ 5 · Bản thiết kế: Báo cáo và sổ kế toán (lát 0–1)

- **Trạng thái:** Đã duyệt (2026-12-25): người dùng duyệt cả 16 quyết định `TK-1`…`TK-16` ở mục 13. Các lát 2–7 có phần thiết kế riêng, viết khi tới lượt.
- **Đầu vào:** [bản yêu cầu](yeu-cau.md) (mã `BC-`, `Q-`), [ADR 0060](../../adr/0060-bao-cao-doc-cheo-schema-bang-view.md) (view trong `bi`), [ADR 0019](../../adr/0019-van-hanh-quan-sat-va-cong-quan-ly.md) mục "Cập nhật 2026-12-25" (kiểm quyền mềm), [ADR 0043](../../adr/0043-bao-cao-tai-chinh-tt99.md) (báo cáo tài chính). Số liệu tính tay ở [data/README.md](data/README.md).
- **Cách đọc:** mục 1–3 là nền chung; mục 4–9 từng báo cáo; mục 10 sổ kế toán; mục 13 các quyết định đã duyệt (`TK-…`). **[CM]** là điểm chuyên môn cần kế toán hoặc quản lý sản xuất đối chiếu.

## 1. Module và phụ thuộc

| Module | Làm gì | `allowedDependencies` |
|---|---|---|
| `reporting` | Báo cáo quản trị, chỉ đọc view `bi.*` | `platform`, `platform :: kernel`, `masterdata` (gói gốc, chỉ để biết đơn vị cấp dưới) |
| `platform` | Cổng đọc trên kết nối chỉ đọc, kiểm quyền mềm, danh mục quyền, vai trò mẫu | không đổi |
| `accounting` | Sổ kế toán theo mẫu; lưu phần chênh lệch giá thành của hàng đã rời kho (mục 4.3) | không đổi |

Không module nào khai `reporting`. `reporting` không ghi bảng nào, không có sự kiện, không chạy ở worker.

## 2. Đọc dữ liệu

### 2.1 Cổng đọc

`vn.mep.platform.kernel.ReportingQueries`, do `platform.internal.persistence` cài:

```java
<T> Snapshot<T> read(Function<JdbcClient, T> query);   // Snapshot(value, dataAsOf)
```

Mỗi lần gọi:

1. Lấy tenant từ `TenantContext`. Không có thì ném lỗi, không trả kết quả rỗng.
2. Mở một transaction `READ ONLY`, `REPEATABLE READ` trên kết nối chỉ đọc. Mọi câu lệnh của một báo cáo thấy cùng một ảnh dữ liệu.
3. Đặt `app.tenant_id` và `statement_timeout` (`mep.reporting.query.statement-timeout`, mặc định 15 giây) cho riêng transaction đó.
4. Lấy `dataAsOf`: trên bản sao là giờ của giao dịch cuối đã phát lại, trên database chính là giờ hiện tại. Khi hệ thống không có giao dịch mới, giờ này cũ hơn thực tế; nó không bao giờ mới hơn thực tế.

### 2.2 Khi bản sao hỏng

| Tình huống | Hệ thống làm gì |
|---|---|
| Lúc khởi động, không nối được | Ghi cảnh báo, vẫn khởi động |
| Lúc khởi động, nối được nhưng tài khoản bỏ qua được RLS | **Từ chối khởi động**, như hiện nay |
| Lần đọc đầu tiên sau khi nối lại được | Kiểm quyền tài khoản trước, đạt thì nhớ và đọc |
| Kiểm quyền lúc đang chạy không đạt | Ghi lỗi, báo cáo trả 503 cho tới khi khởi động lại; phần khác vẫn chạy |
| Không nối được lúc đọc | 503 `MEP-BI-UNAVAILABLE`; 10 giây kế tiếp (`mep.reporting.query.retry-after`) trả 503 ngay, không thử nối, để không giữ hết luồng xử lý |
| Câu lệnh quá 15 giây, hoặc bị bản sao hủy | 503 `MEP-BI-UNAVAILABLE` |

Kết nối chỉ đọc thêm: thời gian chờ nối 5 giây ở tầng driver, phát hiện kết nối bị giữ quá 60 giây, và tên pool trong thông báo lỗi.

### 2.3 Giữ kết quả 15 giây

`ReportReader` trong `reporting`, đường đọc duy nhất của mọi báo cáo, dùng Caffeine đã có sẵn trong dự án (`mep.reporting.cache.*`):

- Khóa: tenant, tên báo cáo, tập đơn vị (rỗng nghĩa là cả doanh nghiệp), có xem giá vốn hay không, tham số.
- Hết hạn sau 15 giây kể từ lúc tính. Tối đa 500 kết quả.
- Nhiều người cùng hỏi một khóa thì chỉ một câu truy vấn chạy.
- Không giữ lỗi.
- Kiểm quyền và phạm vi **trước** khi hỏi bộ nhớ.

Độ trễ tối đa: bản sao (thường dưới 1 giây) cộng 15 giây, trong hạn 20 giây của BC-9.

### 2.4 Phạm vi đơn vị và giá vốn

- Quyền giao cho cả doanh nghiệp: thấy mọi đơn vị, kể cả phần chưa chia được cho đơn vị nào.
- Quyền giao ở một số đơn vị: chỉ thấy các đơn vị đó và cấp dưới (`MasterDataApi.orgUnitsWithin`). Tham số `orgUnitId` ngoài phạm vi là `403 MEP-API-FORBIDDEN`.
- Giá vốn, lãi gộp, giá trị tồn, chi phí nhân công chỉ hiện khi phạm vi của `inventory.cost:read` **bao trùm** phạm vi đang xem. Người xem doanh thu cả doanh nghiệp nhưng chỉ được xem giá vốn của một chi nhánh thì ô giá vốn để trống, trừ khi lọc đúng chi nhánh đó.

### 2.5 Quyền

| Quyền | Vai trò mẫu nhận |
|---|---|
| `reporting.sales:read`, `:export` | Trưởng phòng kinh doanh, Kế toán trưởng, Giám đốc |
| `reporting.inventory:read`, `:export` | Thủ kho (chỉ xem), Quản đốc (chỉ xem), Kế toán trưởng, Giám đốc |
| `reporting.production:read`, `:export` | Quản đốc, Kế toán trưởng, Giám đốc |
| `reporting.cash:read`, `:export` | Kế toán trưởng, Giám đốc |
| `accounting.ledger-book:read`, `:export` | Kế toán viên, Kế toán trưởng, Giám đốc |

Không quyền nào cần đăng nhập hai lớp. Doanh nghiệp đã có phải giao tay.

### 2.6 Quy ước API

- `GET /api/reports/<tên>` và `GET /api/reports/<tên>/export` (Excel, đồng bộ).
- `from`, `to` bao gồm hai đầu, tối đa 24 tháng. Sai là `400 MEP-API-VALIDATION`.
- Kết quả: `dataAsOf`, `total`, `rows` phân trang bằng `PageQuery`. Dòng tổng tính trên toàn bộ, không phải trên trang đang xem.
- Tối đa 10.000 dòng nhóm mỗi báo cáo; vượt thì `422 MEP-BI-TOO-LARGE`, người dùng thu hẹp điều kiện.
- Dòng không chia được cho nhóm nào đứng cuối với `key` trống, tên "Chưa phân bổ". Không giấu nó, để tổng luôn khớp.
- Tiền làm tròn một lần ở mỗi số hiện ra, qua `Amounts`. Cộng các dòng có thể lệch dòng tổng vài đồng.

## 3. View và luật kiểm

| View | Mỗi dòng là | Bảng gốc | Lát |
|---|---|---|---|
| `bi.sales_line` | Một phần doanh thu hoặc giá vốn của một mặt hàng ở một ngày (mục 4) | `sal.invoice(_line)`, `sal.sales_return(_line)`, `sal.delivery_line`, `sal.return_receipt_line`, `inv.cost_adjustment`, `acc.costing_run(_variance)`, `acc.costing_run_late_variance` | 0 |
| `bi.cost_movement` | Giá vốn theo ngày hàng ra, vào kho | `sal.delivery_line`, `sal.return_receipt_line` | 0 |
| `bi.ledger_movement` | Một dòng sổ cái, kèm nguồn và loại chứng từ | `acc.journal_entry`, `acc.journal_line` | 0 |
| `bi.delivery_invoicing` | Một lần giao, lên hóa đơn hoặc đảo của một dòng giao hàng; cộng dồn là phần chưa lên hóa đơn | `sal.delivery_line`, `sal.invoice(_line)`, `inv.stock_move` | 0 |
| `bi.costing_excess` | Chi phí vượt mức của một chứng từ giá thành | `acc.costing_run` | 0 |
| `bi.item`, `bi.customer`, `bi.org_unit`, `bi.warehouse` | Tên để hiển thị | `md.*` | 0 |
| `bi.stock_flow` | Một lần tăng hoặc giảm tồn của một mặt hàng ở một kho | `inv.stock_move(_line)`, `inv.cost_adjustment`, `inv.stock_count(_line)`, `acc.costing_run(_variance)`, `acc.costing_run_late_variance` | 1 |
| `bi.stock_on_hand` | Tồn hiện tại theo mặt hàng, kho | `inv.stock_balance` | 1 |
| `bi.operation_output` | Một dòng phiếu báo công đoạn đã ghi sổ; phiếu đảo mang dấu âm | `mfg.operation_report(_line)`, `mfg.production_order(_operation)`, `mfg.work_center` | 1 |
| `bi.labor_cost` | Chi phí nhân công và số nhập kho của một lệnh trong một tháng | `acc.costing_run`, `acc.cost_sheet` | 1 |
| `bi.cash_line` | Một dòng sổ cái của tài khoản tiền, kèm quỹ nếu biết | `acc.journal_*`, `fin.receipt`, `fin.payment`, `fin.cash_account` | 1 |
| `bi.open_item` | Một khoản công nợ còn mở | `acc.open_item` | 1 |
| `bi.production_order` | Một lệnh sản xuất đang mở (trang tổng quan) | `mfg.production_order` | 1 |
| `bi.cash_account` | Mã, tên quỹ và số hiệu sổ cái để hiển thị; không có số tài khoản ngân hàng | `fin.cash_account` | 1 |

Quy ước: liệt kê cột tường minh, có `tenant_id`, có `org_unit_id` (trống khi không chia được), không tham số. Mọi chứng từ chỉ lấy khi đã ghi sổ.

**Migration đầu tiên** thu quyền mặc định của `mep_app` ở schema `bi`. Hiện `mep_app` được cấp cả thêm, sửa, xóa ở đó; view đơn giản của PostgreSQL ghi xuyên được xuống bảng gốc, nên không để ngỏ.

**Luật mới của `SchemaLintIT`:** `VIEW_OUTSIDE_BI`, `VIEW_WITHOUT_SECURITY_INVOKER`, `VIEW_WITHOUT_TENANT_ID`, `VIEW_GRANTED_TO_APP`, `MATERIALIZED_VIEW`. Mỗi luật có ca cố ý vi phạm trong test của bộ lint. Thêm một test đọc mã nguồn `reporting`: câu SQL không được nhắc schema nào ngoài `bi`.

**Chỉ mục thêm ở schema của module chủ** (chọn lại theo kế hoạch truy vấn thật khi đo): `sal.invoice (tenant_id, einvoice_date)`, `sal.sales_return (tenant_id, einvoice_date)`, `sal.delivery_line (tenant_id, delivered_on)`.

## 4. Doanh thu và lãi gộp (BC-1, BC-2) **[CM]**

### 4.1 Từng thành phần

| Thành phần | Ngày | Doanh thu | Giá vốn |
|---|---|---|---|
| Hóa đơn bán đã phát hành | Ngày hóa đơn điện tử | + tiền hàng chưa thuế | + giá vốn dòng giao × số lên hóa đơn / số đã giao |
| Hàng trả lại | Ngày hóa đơn điều chỉnh | − tiền trả lại | − giá vốn hàng đã về kho của dòng đó |
| Giảm giá | Ngày hóa đơn điều chỉnh | − tiền giảm | 0 |
| Hóa đơn mua lệch giá, phần hàng đã xuất | Ngày hóa đơn mua | 0 | + phần vào 632 |
| Chênh lệch giá thành, phần vào giá vốn | Cuối tháng giá thành; phần phát hiện sau là ngày duyệt | 0 | + phần vào 632 |

Hai loại cuối biết mặt hàng nhưng không biết khách hàng, nên theo khách hàng thì nằm ở dòng "Chưa phân bổ".

Giá vốn chia theo tỷ lệ được **giữ nguyên số lẻ** trong phép tính, chỉ làm tròn ở số hiện ra. Nhờ vậy một dòng giao lên hai hóa đơn vẫn cộng đủ giá vốn.

### 4.2 API

`GET /api/reports/sales?from=&to=&groupBy=MONTH|CUSTOMER|ITEM|ORG_UNIT&orgUnitId=&customerId=&itemId=`

Mỗi dòng: doanh thu, giảm trừ, doanh thu thuần, giá vốn, lãi gộp, tỷ lệ lãi gộp (%, hai số lẻ; trống khi doanh thu thuần không dương). Theo mặt hàng thì thêm số lượng thuần.

### 4.3 Chỗ thiếu phải bù: chênh lệch giá thành của hàng đã rời kho

Khi chốt giá thành, phần chênh lệch của hàng bán **sau** cuối tháng được ghi thẳng vào sổ cái (`COSTING_LATE`) mà không lưu nó thuộc mặt hàng nào. Lát 0 thêm bảng `acc.costing_run_late_variance` (chứng từ giá thành, mặt hàng, nơi nhận: giá vốn hoặc lệnh, số tiền, ngày), chỉ thêm, ghi trong đúng lần duyệt. Chưa có dữ liệu thật nên không nạp bù.

### 4.4 Đối chiếu với sổ cái

`GET /api/reports/sales/reconciliation?from=&to=`, chỉ khi xem cả doanh nghiệp. Sổ cái lấy phát sinh thuần, bỏ bút toán kết chuyển và số dư đầu kỳ.

| Dòng | Ý nghĩa |
|---|---|
| Doanh thu thuần trên báo cáo; 511 trừ 521 trên sổ cái; chênh | Chênh khác 0 là có phiếu kế toán ghi tay hoặc sự kiện chưa hạch toán |
| Giá vốn trên báo cáo | |
| Lệch thời điểm | Giá vốn theo ngày hàng ra, vào kho trừ giá vốn theo ngày hóa đơn |
| Giá thành vượt mức | Phần loại khỏi giá thành, không thuộc mặt hàng nào |
| 632 trên sổ cái; chênh còn lại | Như dòng đầu |
| Đã giao chưa xuất hóa đơn tới `to` | Số dòng và giá vốn, để biết doanh thu còn treo |

## 5. Tồn kho (BC-3) **[CM]**

- **Giá trị xuất** = giá trị xuất bán, xuất sản xuất, xuất dùng chung, trừ hàng trả lại, cộng phần điều chỉnh giá của hàng đã xuất. Không tính chuyển kho, kiểm kê, nhập đầu kỳ. Chênh lệch giá thành của hàng đã xuất biết mặt hàng nhưng không biết kho, nên theo kho thì nằm ở dòng "Chưa phân bổ".
- **Tồn bình quân** = trung bình cộng của giá trị tồn đầu kỳ và cuối từng tháng trong kỳ. Kỳ là các tháng tròn.
- **Vòng quay** = giá trị xuất / tồn bình quân. **Số ngày tồn** = số ngày của kỳ / vòng quay. Trống khi mẫu số bằng 0.
- Tồn ở một ngày quá khứ = tồn hiện tại trừ các lần tăng giảm sau ngày đó, đúng cách `InventoryApi.valuation` đang tính. Test buộc hai bên bằng nhau.

`GET /api/reports/inventory-turnover?fromMonth=&toMonth=&groupBy=ITEM|ITEM_TYPE|WAREHOUSE`.

`GET /api/reports/slow-moving-stock?days=90`: mặt hàng còn tồn mà không có lần xuất nào trong `days` ngày gần nhất, kèm ngày xuất cuối, số lượng, giá trị.

## 6. Sản xuất (BC-4, BC-5, BC-7) **[CM]**

**Tỷ lệ phế phẩm** `GET /api/reports/scrap?from=&to=&groupBy=OPERATION|ITEM|WORKSHOP`: số hỏng / (số đạt + số hỏng), từ phiếu báo công đoạn đã ghi sổ. Gộp nhiều công đoạn là cộng số của từng công đoạn, nên một sản phẩm qua ba công đoạn được đếm ba lần. Không gồm số không đạt của phiếu nhập kho.

**Chi phí nhân công trên một sản phẩm** `GET /api/reports/labor-cost?fromMonth=&toMonth=`: chi phí 622 đã chia cho các lệnh / số nhập kho, theo mặt hàng, từ chứng từ giá thành đã ghi sổ. Hai giới hạn ghi ngay trên báo cáo:

- Tháng có nhiều dở dang thì số của riêng tháng đó lệch; xem khoảng dài thì đúng dần.
- Nhân công nằm trong bán thành phẩm không cộng vào sản phẩm dùng nó.

**Hiệu suất thiết bị** `GET /api/reports/equipment-efficiency?from=&to=`, theo trung tâm công việc:

- Hiệu suất = giờ máy chuẩn × (số đạt + số hỏng) / giờ máy đã báo.
- Chất lượng = số đạt / (số đạt + số hỏng).
- Khả dụng để trống tới lát 4 và 6; chưa hiện OEE tổng, để không ai hiểu nhầm hai phần là đủ ba.

## 7. Dòng tiền (BC-6)

`GET /api/reports/cash-flow?from=&to=&groupBy=DAY|MONTH|CASH_ACCOUNT` lấy từ **sổ cái** (tài khoản 111, 112, 113), không từ phiếu thu, chi. Lý do: góp vốn, lãi tiền gửi, phí ngân hàng đang ghi bằng phiếu kế toán, lấy theo phiếu thì tiền không khớp.

- Mỗi dòng: đầu kỳ, thu, chi, cuối kỳ. Số dư đầu kỳ (bút toán `OPENING`) tính vào ngày trước ngày chuyển đổi, không phải khoản thu.
- Chênh lệch đánh giá lại ngoại tệ (ACC-FX) làm đổi số dư tiền nên nằm trong thu hoặc chi.
- Chuyển giữa hai tài khoản tiền trong cùng một bút toán không tính vào thu, chi của tổng; hiện ở cột riêng "Chuyển nội bộ".
- Theo quỹ: dòng sinh từ phiếu thu, chi thì biết quỹ. Dòng ghi tay chỉ biết số hiệu tài khoản: nếu đúng một quỹ dùng số hiệu đó thì tính cho quỹ ấy, nếu nhiều quỹ dùng chung thì vào "Chưa phân bổ" của số hiệu đó.

`GET /api/reports/cash-forecast`: công nợ đang mở, chia nhóm quá hạn, 7 ngày tới, 8–30 ngày, sau 30 ngày, không có hạn; cột thu từ 131 bên Nợ, chi từ 331 bên Có. Tiền ứng trước hiện riêng, không trừ vào. Báo cáo ghi rõ là **chưa gồm lương, bảo hiểm và thuế**.

## 8. Trang tổng quan (BC-8)

`GET /api/reports/overview` gộp các số của hôm nay và tháng này. Mỗi ô chỉ có khi người xem giữ quyền của nhóm đó; không giữ quyền nào thì 403.

| Nhóm quyền | Ô |
|---|---|
| Bán hàng | Doanh thu thuần hôm nay, tháng này; lãi gộp tháng này (cần quyền giá vốn); đã giao chưa xuất hóa đơn |
| Tồn kho | Giá trị tồn (cần quyền giá vốn); số mặt hàng chậm luân chuyển |
| Sản xuất | Số lệnh đang mở, số lệnh quá ngày kết thúc; tỷ lệ phế phẩm tháng này |
| Tiền | Số dư tiền; phải thu quá hạn; phải trả quá hạn |

## 9. Xuất Excel (BC-12)

Dùng fastexcel như báo cáo tài chính. Tệp có tên báo cáo, điều kiện lọc, `dataAsOf`, người xuất. Số là ô số, không phải chữ. Ô bị ẩn vì thiếu quyền ghi "Không có quyền xem", không ghi 0.

## 10. Sổ kế toán theo mẫu (Q-25)

Đặt ở `accounting` (`internal.report`), đọc database chính như báo cáo tài chính, tính lúc xem, không lưu bản.

### 10.1 Mẫu nào

Cột lấy từ bản quét Phụ lục III Thông tư 99/2025/TT-BTC, đã đọc trực tiếp từng trang mẫu. Phụ lục có 42 mẫu cho bốn hình thức; hệ thống theo hình thức **Nhật ký chung**.

| Mẫu | Tên | Cột |
|---|---|---|
| S03a-DN | Sổ Nhật ký chung | Ngày ghi sổ; chứng từ (số, ngày); diễn giải; đã ghi Sổ Cái; STT dòng; số hiệu TK; phát sinh Nợ, Có |
| S03b-DN | Sổ Cái | Ngày ghi sổ; chứng từ (số, ngày); diễn giải; Nhật ký chung (trang, STT dòng); TK đối ứng; Nợ, Có |
| S06-DN | Bảng cân đối số phát sinh | Số hiệu, tên TK; dư đầu, phát sinh, dư cuối (mỗi cặp Nợ, Có) |
| S07a-DN | Sổ kế toán chi tiết quỹ tiền mặt | Ngày ghi sổ; ngày chứng từ; số phiếu thu, chi; diễn giải; TK đối ứng; Nợ, Có; tồn; ghi chú |
| S08-DN | Sổ tiền gửi không kỳ hạn | Ngày ghi sổ; chứng từ; diễn giải; TK đối ứng; thu, chi, còn lại; ghi chú |
| S31-DN | Sổ chi tiết thanh toán với người mua (người bán) | Ngày ghi sổ; chứng từ; diễn giải; TK đối ứng; thời hạn được chiết khấu; phát sinh Nợ, Có; dư Nợ, Có |
| S38-DN | Sổ chi tiết các tài khoản | Như S31, không có cột chiết khấu |

Mỗi sổ in đủ phần đầu (đơn vị, địa chỉ, mẫu số, căn cứ), dòng số dư đầu, cộng phát sinh, số dư cuối, và phần cuối theo mẫu: số trang, ngày mở sổ, chữ ký người ghi sổ, kế toán trưởng, người đại diện theo pháp luật. S03b có thêm "Cộng lũy kế từ đầu quý".

**Chưa làm:** sổ kho (S10, S11, S12), sổ tài sản cố định (S21–S23), sổ ngoại tệ (S32, S33) và các sổ chuyên đề còn lại. Cột "Thời hạn được chiết khấu" để trống vì hệ thống chưa quản lý chiết khấu thanh toán. Địa chỉ doanh nghiệp in được từ C1 lát 2 của đợt giao diện (ADR 0028, cập nhật 2026-12-28). Cũng để chỗ trống: nơi mở và số tài khoản ngân hàng trên S08 (dữ liệu của `finance`, `accounting` không đọc). Sổ cái không giữ ngày chứng từ riêng nên cột ngày chứng từ lấy ngày hạch toán. "Ngày mở sổ" in ngày 01/01 của năm.

Trang tổng hợp của MISA cho biết Điều 12 cho phép sửa mẫu nếu đủ nội dung của Điều 24 Luật Kế toán. Tôi chưa đọc được toàn văn Điều 12, 13 nên giữ nguyên cột của mẫu, và yêu cầu về ký, lưu sổ điện tử còn phải đối chiếu **[CM]**.

### 10.2 Quy tắc dựng sổ **[CM]**

1. **Thứ tự dòng:** ngày hạch toán, giờ ghi sổ, số dòng trong bút toán. STT dòng của Nhật ký chung đánh từ 1 mỗi năm. Kỳ còn mở mà ghi thêm bút toán lùi ngày thì STT đổi; kỳ đã khóa thì cố định.
2. **Trang của Nhật ký chung:** cố định 30 dòng mỗi trang, trang = STT chia 30 làm tròn lên. Nhờ vậy Sổ Cái dẫn đúng trang mà không cần in Nhật ký chung trước. In một khoảng ngày giữa năm thì trang mang đúng số của cả năm.
3. **Tài khoản đối ứng:**
   - Một bên có đúng một dòng: dòng đó tách theo từng tài khoản của bên kia, số tiền tách là số của bên kia.
   - Cả hai bên nhiều dòng: ghi mọi số hiệu của bên kia, **không tách tiền**, vì tách theo tỷ lệ là bịa ra quan hệ không có trong bút toán.
4. **Số dư đầu kỳ** (`OPENING`) là số dư, không phải phát sinh, như báo cáo tài chính.
5. **131, 331 trên S06 và S03b** hiện dư cả hai bên, không bù trừ giữa các đối tượng, để khớp B01.
6. **Bản chính thức hay tạm:** mọi kỳ trong khoảng đã khóa thì là bản chính thức; chưa khóa thì in dòng "Số liệu tạm, kỳ chưa khóa".

### 10.3 API

- `GET /api/ledger-books/{form}?from=&to=&accountCode=&partnerId=`: đầu kỳ, cộng, cuối kỳ, và dòng theo con trỏ (`CursorQuery`).
- `GET /api/ledger-books/{form}/export?…&format=PDF|XLSX`.
- Khoảng ngày trong cùng một năm. S03b, S38 cần `accountCode` (cấp nào cũng được, gồm cả tài khoản con); S31 cần `partnerId`; S07a chỉ nhận tài khoản 111, S08 chỉ nhận 112.
- Giới hạn một lần xuất: PDF 20.000 dòng, Excel 100.000 dòng. Vượt là `422 MEP-ACC-LEDGER-BOOK-TOO-LARGE`, chia nhỏ khoảng ngày.

## 11. Test

| Việc | Test |
|---|---|
| View không lộ dữ liệu | Hai doanh nghiệp cùng dữ liệu, mỗi bên chỉ thấy của mình ở **mọi** view; không đặt tenant thì 0 dòng. Test duyệt danh mục view, nên thêm view mà quên là đỏ |
| Phạm vi, giá vốn | Người của một chi nhánh; người thiếu quyền giá vốn; hai người khác quyền hỏi liền nhau trong 15 giây |
| Bản sao hỏng | Trỏ kết nối đọc vào cổng đóng: lõi vẫn khởi động, API thường chạy, báo cáo 503; mở cổng lại thì báo cáo chạy mà không cần khởi động lại |
| Tài khoản sai quyền | Nối được lúc khởi động thì từ chối; nối được muộn thì 503 |
| Khớp số | Chạy dữ liệu của `Gd2GateIT`, `Gd3GateIT` rồi so với số tính tay; bộ GĐ 1 cho dòng tiền và sổ kế toán |
| Hiệu năng | 100.000 dòng hóa đơn: mỗi báo cáo dưới 2 giây, đo riêng, không nằm trong `verify` |

Đọc từ bản sao thật (PostgreSQL chạy ở chế độ phát lại) kiểm bằng kịch bản `infra/staging/replica-scenario.sh`, chạy tay và ghi kết quả vào nhật ký, vì dựng bản sao trong mỗi lượt test quá nặng.

## 12. Chia lát

| Lát | Nội dung | Xong khi |
|---|---|---|
| **0a** | Cổng đọc, kiểm quyền mềm, quyền trên schema `bi`, luật lint, bộ nhớ 15 giây, phạm vi đơn vị; các view tên. Mã quyền `reporting.*` (mục 2.5) thêm cùng endpoint đầu tiên dùng nó, ở 0b và 1a | Test cách ly, bản sao hỏng, phạm vi xanh |
| **0b** | Doanh thu, lãi gộp, đối chiếu; bảng chênh lệch giá thành; xuất Excel | Khớp số tính tay GĐ 2, GĐ 3 |
| **1a** | Tồn kho, sản xuất, dòng tiền, tổng quan | Khớp số tính tay GĐ 1, GĐ 2, GĐ 3; đo 100.000 dòng |
| **1b** | Sổ kế toán theo mẫu | Khớp bộ GĐ 1 |

Mỗi lát sửa cùng lúc `CLAUDE.md`, `.claude/rules/`, `docs/db/quy-uoc.md`, `docs/ops/trien-khai.md`, `docs/thuat-ngu.md` khi quy tắc đổi.

## 13. Quyết định đã duyệt

| Mã | Quyết định | Vì sao | Mục |
|---|---|---|---|
| TK-1 | Kiểm quyền tài khoản đọc: không nối được thì cho khởi động; nối được mà sai quyền thì vẫn từ chối | Bản sao hỏng không kéo sập hệ thống, nhưng cấu hình sai vẫn lộ ngay | 2.2 |
| TK-2 | Bản sao hỏng thì 10 giây sau mới thử nối lại | Không để mỗi yêu cầu chờ 5 giây và giữ hết luồng xử lý | 2.2 |
| TK-3 | Giá vốn chỉ hiện khi phạm vi quyền giá vốn bao trùm phạm vi đang xem | Quyền có thể giao theo từng đơn vị | 2.4 |
| TK-4 | `mep_app` mất mọi quyền ở `bi` | View đơn giản ghi xuyên được xuống bảng gốc | 3 |
| TK-5 | Giá vốn hàng trả lại theo ngày hóa đơn điều chỉnh, cùng ngày với doanh thu bị trừ **[CM]** | Cùng nguyên tắc Q-6 | 4.1 |
| TK-6 | Phần không chia được cho khách hàng hay đơn vị hiện ở dòng "Chưa phân bổ" | Tổng luôn khớp | 2.6, 4.1 |
| TK-7 | Thêm bảng lưu chênh lệch giá thành theo mặt hàng của hàng đã rời kho | Hiện chỉ có trong sổ cái, không biết mặt hàng | 4.3 |
| TK-8 | Vòng quay: tồn bình quân theo các mốc cuối tháng; không tính chuyển kho và kiểm kê **[CM]** | Hai mốc đầu, cuối dễ sai khi kỳ dài | 5 |
| TK-9 | Tỷ lệ phế phẩm chỉ lấy từ phiếu báo công đoạn | Số không đạt lúc nhập kho đếm lại cùng sản phẩm | 6 |
| TK-10 | Chi phí nhân công trên sản phẩm = 622 phát sinh / số nhập, không quy đổi dở dang **[CM]** | Đơn giản, đúng dần theo khoảng dài | 6 |
| TK-11 | Chưa hiện OEE tổng khi mới có hai phần | Tránh hiểu nhầm | 6 |
| TK-12 | Dòng tiền lấy từ sổ cái, không từ phiếu thu, chi | Chỉ sổ cái có đủ mọi khoản tiền | 7 |
| TK-13 | Bảy mẫu sổ ở mục 10.1; sổ kho, tài sản, ngoại tệ để sau | Bảy mẫu đều dựng từ sổ cái | 10.1 |
| TK-14 | Bút toán nhiều Nợ, nhiều Có: liệt kê tài khoản đối ứng, không tách tiền **[CM]** | Không bịa quan hệ | 10.2 |
| TK-15 | Nhật ký chung cố định 30 dòng mỗi trang | Sổ Cái dẫn được số trang | 10.2 |
| TK-16 | 131, 331 trên bảng cân đối hiện dư hai bên **[CM]** | Khớp B01 | 10.2 |
