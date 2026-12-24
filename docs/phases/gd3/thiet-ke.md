# GĐ 3 · Bản thiết kế: Sản xuất và giá thành

- **Trạng thái:** Đã duyệt (2026-12-23), kể cả 16 quyết định `TK-1`…`TK-16` ở mục 13. Tài liệu 3/4 của GĐ 3; [bộ số liệu cổng](data/README.md) đã có, tiếp theo là code theo lát.
- **Đầu vào:** [bản yêu cầu](yeu-cau.md) (mã `D-`, `H-`, `L-`, `CL-`, `G-`, `C-`, `Q-`), [ADR 0051](../../adr/0051-lenh-san-xuat-va-phieu-kho-cua-lenh.md) (lệnh và phiếu kho), [ADR 0052](../../adr/0052-gia-thanh-theo-lenh.md) (giá thành), [ADR 0053](../../adr/0053-mps-mrp-chay-theo-yeu-cau.md) (MPS, MRP), [ADR 0054](../../adr/0054-nguoi-lam-o-xuong-va-nhan-vien-toi-thieu.md) (người làm, nhân viên), [ADR 0055](../../adr/0055-kiem-tra-chat-luong-chan-nhap-kho.md) (chất lượng).
- **Cách đọc:** mục 1–2 là khung chung; mục 3–8 từng phần; mục 9 là giá thành, phần khó nhất, có ví dụ tính tay; mục 12 chia lát; mục 13 là các quyết định ADR chưa nói, người dùng đã duyệt. Tên bảng và lớp mới thêm vào [`docs/thuat-ngu.md`](../../thuat-ngu.md) ở lát tương ứng.

## 1. Module và phụ thuộc

| Module | Làm chủ ở GĐ 3 | `allowedDependencies` |
|---|---|---|
| `hr` | Nhân viên tối thiểu | `platform`, `platform :: kernel`, `masterdata` |
| `manufacturing` | Trung tâm công việc, BOM, routing, thông số hoạch định, giá kế hoạch, dự báo, MPS, MRP, lệnh, báo công đoạn | `platform`, `platform :: kernel`, `masterdata`, `inventory`, `inventory :: events`, `sales`, `purchasing`, `hr` |
| `quality` | Tiêu chuẩn, phiếu kiểm tra, NCR | `platform`, `platform :: kernel`, `masterdata`, `inventory`, `manufacturing` |
| `accounting` | Chiều lệnh trên sổ cái, chứng từ giá thành, chốt ngày, đối chiếu 154 | thêm `manufacturing` (gói gốc, chỉ đọc); `inventory` thêm quyền gọi hàm điều chỉnh giá thành |
| `inventory` | Bốn loại phiếu của lệnh, cổng kiểm tra chất lượng, điều chỉnh giá trị theo giá thành | không đổi |

```text
accounting ─► manufacturing ─► sales, purchasing ─► inventory ─► masterdata ─► platform
                    │                                   ▲
                    └─► hr ─► masterdata                │
quality ─► manufacturing, inventory ────────────────────┘
```

Không module nghiệp vụ nào gọi `accounting`. Kho và sản xuất hỏi "tháng này đã chốt giá thành chưa" qua cổng ở `platform.kernel` (mục 9.7).

## 2. Quy ước dùng chung

1. **Chứng từ** theo khung: lệnh sản xuất dừng ở `APPROVED` rồi `close`; phiếu báo công đoạn và chứng từ giá thành sang `POSTED` ngay trong lần duyệt cấp cuối.
2. **Số lượng** quy về đơn vị cơ sở như GĐ 2 (`base_quantity`, scale 4). Giờ máy, giờ công là số giờ scale 4.
3. **Phân bổ:** mỗi phần làm tròn VND qua `Amounts`, phần lẻ dồn vào dòng cuối có tiêu thức khác 0. Tổng các phần luôn đúng bằng số đem chia.
4. **Khóa**, theo thứ tự cố định:
   - khóa advisory "chốt giá thành" (chia sẻ với phiếu kho và phiếu báo; độc quyền với chứng từ giá thành);
   - khóa cây tài khoản `ACCOUNT_TREE` (chỉ kế toán);
   - dòng đầu lệnh sản xuất `FOR UPDATE`, nhiều lệnh thì theo id tăng dần;
   - dòng tồn, vị trí, lớp giá như GĐ 2 mục 2.5.
5. **Số đếm trên lệnh** (đã xuất, đã trả, đã nhập, đã báo) ghi bằng JDBC dưới khóa lệnh, không qua thực thể, để không thành dòng "sửa" của lệnh đã duyệt.
6. **Mã lỗi:** `ManufacturingErrorCode` (`MEP-MFG-*`), `QualityErrorCode` (`MEP-QMS-*`), `HrErrorCode` (`MEP-HR-*`); giá thành dùng `AccountingErrorCode`.
7. **Phạm vi đơn vị:** lệnh và phiếu báo thuộc đơn vị của phân xưởng; ghi thì kiểm `MasterDataApi.requireWriteScope`, như phiếu kho.
8. **Ẩn giá trị:** giá tạm tính, giá kế hoạch, giá thành ẩn khi thiếu quyền tương ứng (G-10). Phản hồi của lệnh và phiếu báo không có trường giá vốn.

## 3. Nhân viên (`hr`)

Bảng `hr.employee`: `code` (duy nhất, không phân biệt hoa thường, không đổi), `full_name`, `org_unit_id`, `status`. `@AuditTrail`, không xóa. API `/api/employees`; mẫu nhập `EMPLOYEE`. `HrApi`: `employee(id)` (trả cả trạng thái, giữ `FOR SHARE`), `employeeIdByCode(code)`.

## 4. Định mức (`mfg`)

| Bảng | Cột chính | Ghi chú |
|---|---|---|
| `mfg.work_center` | `code`, `name`, `org_unit_id` (loại `WORKSHOP`), `status` | |
| `mfg.bom` | `item_id`, `version_no`, `output_quantity`, `effective_from`, `status` (`DRAFT`, `ACTIVE`, `INACTIVE`) | Bản hiệu lực ở một ngày là bản `ACTIVE` có `effective_from` lớn nhất không sau ngày đó. Hai bản `ACTIVE` không trùng ngày |
| `mfg.bom_line` | `kind` (`MATERIAL`, `SCRAP`), `item_id`, `uom_id`, `quantity`, `base_quantity`, `scrap_percent`, `estimated_unit_value` | Dòng `SCRAP` là phế liệu thu hồi dự kiến và giá ước tính (TK-1) |
| `mfg.routing` | như `bom` | |
| `mfg.routing_op` | `op_no`, `name`, `work_center_id`, `machine_hours`, `labor_hours`, `piece_rate` | Giờ và tiền khoán cho một đơn vị sản phẩm |
| `mfg.item_planning` | `item_id`, `procurement` (`MAKE`, `BUY`), `lead_time_days`, `safety_stock`, `lot_multiple` | Thiếu dòng: có BOM hiệu lực thì `MAKE`, không thì `BUY`; các số còn lại coi là 0 |
| `mfg.planned_cost` | `item_id`, `effective_from`, `unit_cost` | Chỉ thêm, dòng sau thay dòng trước. Quyền nhạy cảm (Q-7) |

- `POST …/activate` khóa phiên bản. Muốn đổi thì chép thành phiên bản mới (`POST …/copy`). Mặt hàng của BOM là bán thành phẩm hoặc sản phẩm.
- **Chặn vòng:** lúc đưa vào dùng, duyệt đồ thị trên mọi phiên bản `ACTIVE` dưới khóa advisory theo tenant; có vòng thì `422 MEP-MFG-BOM-CYCLE`. Nhờ vậy cấp BOM luôn tính được.
- Nhu cầu của một dòng = số lượng làm / `output_quantity` × `base_quantity` × (1 + hao hụt), làm tròn scale 4.
- Mẫu nhập `BOM`, `ROUTING`: ghi thành bản nháp.
- `manufacturing` cài `MasterDataUsage`: chặn ngừng dùng mặt hàng còn trên BOM đang dùng hoặc lệnh chưa đóng, và kho còn trên lệnh chưa đóng.

## 5. Lệnh sản xuất (`mfg`)

### 5.1 Bảng

| Bảng | Nội dung |
|---|---|
| `mfg.production_order` | Chứng từ: `item_id`, `quantity`, `bom_id`, `routing_id` (có thể trống), `material_warehouse_id`, `receipt_warehouse_id`, `start_date`, `due_date`, `sales_order_line_id` (chỉ để tham chiếu MTO), `opening_ref`, `received_quantity`, `rejected_quantity`, `closed_on`, `close_reason` |
| `mfg.production_order_material` | Dòng định mức chép từ BOM: `kind`, mặt hàng, `required_quantity`, `issued_quantity`, `issued_amount`, `returned_quantity`, `returned_amount` |
| `mfg.production_order_operation` | Dòng công đoạn chép từ routing: giờ chuẩn, `piece_rate`, `good_quantity`, `rejected_quantity` |
| `mfg.order_stock_line` | Chỉ thêm, mỗi dòng phiếu kho đã ghi sổ một dòng: loại, số lượng, giá trị, ngày bị đảo |
| `mfg.production_setting` | `over_production_percent`, `over_issue_percent` (mặc định 0) |

### 5.2 Vòng đời

- Lập `POST /api/production-orders`: hệ thống điền dòng từ BOM và routing hiệu lực ở ngày bắt đầu. Người lập sửa được dòng định mức khi còn nháp (thay vật tư cho một lệnh). Không có BOM hiệu lực thì `422 MEP-MFG-BOM-NOT-FOUND`.
- Duyệt đủ cấp: giữ NVL (`InventoryApi.reserve`), phản hồi kèm danh sách thiếu.
- `POST …/close` (`:cancel`): cần `closed_on`, và lý do khi nhập chưa đủ số của lệnh. Từ chối khi còn phiếu kho hay phiếu báo của lệnh chưa ghi sổ. Nhả hết phần giữ. Không mở lại.
- Không sửa lệnh đã duyệt (như đơn mua, đơn bán).

### 5.3 Bốn loại phiếu kho

Mỗi loại một bean `StockMoveSource`, chung một lớp nền.

| Loại phiếu | Kiểm | Khi ghi sổ |
|---|---|---|
| `PRODUCTION_ISSUE` | Lệnh đang mở; mặt hàng đúng dòng định mức. Đã xuất trừ đã trả cộng phiếu này vượt `required × (1 + over_issue_percent)` thì là phiếu vượt định mức | Cộng số và giá trị đã xuất, phát MFG-ISS |
| `MATERIAL_RETURN` | Không vượt đã xuất trừ đã trả | Đơn giá = (giá trị đã xuất − đã trả) / (số đã xuất − đã trả); trả hết thì nhận đúng phần còn lại. Phát MFG-RET |
| `PRODUCTION_RECEIPT` | Đã nhập + không đạt + phiếu này ≤ số đạt công đoạn cuối (không có routing: ≤ số lượng lệnh × (1 + `over_production_percent`)) | Giá tạm tính (5.4), phát MFG-RCV |
| `PRODUCTION_SCRAP` | Dòng `SCRAP` của lệnh; giá trị > 0 | Phát MFG-SCR |

- **Vượt định mức:** cổng thêm `boolean needsException(StockMoveView)` (mặc định `false`). Kho gọi lúc trình, lưu `inv.stock_move.source_exception`; khi `true` thì `approvalFlowType()` là `STOCK_ISSUE_OVER_NORM` và `requiresConfiguredFlow()` là `true`. Lúc duyệt mà phiếu thường thành vượt: `409 MEP-MFG-ISSUE-EXCEEDS-NORM`.
- Phiếu đảo: trừ lại số đếm, phát mã đảo theo ADR 0051. Đảo phiếu nhập sản phẩm bị chặn sau khi chốt giá thành (mục 9.7).
- `POST /api/stock-moves/from-source` thêm trường `moveType`, bắt buộc khi nguồn có nhiều loại.

### 5.4 Giá tạm tính

Lúc ghi sổ phiếu nhập: giá kế hoạch hiệu lực ở ngày phiếu; không có thì tính: Σ (định mức dòng × giá tồn hiện tại của vật tư, trừ phế liệu dự kiến) + Σ `piece_rate`, chia ra một đơn vị. Vật tư hết tồn thì lấy giá xuất bình quân của chính lệnh. Mọi cách đều ra 0 thì `422 MEP-MFG-PLANNED-COST-MISSING`: kế toán nhập giá kế hoạch. `InventoryApi` thêm hàm đọc đơn giá tồn.

## 6. Báo công đoạn (`mfg`)

`mfg.operation_report` (phân xưởng, ngày, ca) và `mfg.operation_report_line`: công đoạn của lệnh, nhân viên, `machine_hours`, `labor_hours`, `good_quantity`, `rejected_quantity`, `piece_rate` (chép).

- Mỗi lần duyệt khóa các lệnh liên quan rồi kiểm: lệnh đang mở; công đoạn thuộc phân xưởng của phiếu; nhân viên đang dùng; số đạt lũy kế của công đoạn không vượt số đạt của công đoạn trước; công đoạn đầu không vượt số lượng lệnh × (1 + `over_production_percent`). Sai thì `409 MEP-MFG-REPORT-EXCEEDS`.
- Duyệt đủ cấp: cộng số đếm, `markPosted`.
- Phiếu đảo mang đúng dòng của phiếu gốc, trừ lại số đếm; bị chặn khi công đoạn sau hoặc số đã nhập kho đã dùng tới phần đó.
- Tiến độ lệnh = số đạt từng công đoạn, ở `GET /api/production-orders/{id}`; change feed báo `mfg.production_order`.
- `ManufacturingApi` cho kế toán: `orders(ids)`, `orderExists`, `activity(tháng)` trả giờ máy, giờ công, tiền khoán, số đạt lũy kế từng công đoạn, số nhập, số không đạt, trạng thái đóng của mỗi lệnh.

## 7. Kế hoạch (`mfg`)

| Bảng | Nội dung |
|---|---|
| `mfg.demand_forecast` | Mặt hàng, tháng, số lượng; một dòng mỗi cặp |
| `mfg.plan_line` | MPS: mặt hàng, ngày cần, số lượng, ghi chú |
| `mfg.mrp_run` | Khoảng ngày, trạng thái (`REQUESTED`, `DONE`, `FAILED`), thời điểm, danh sách vấn đề |
| `mfg.mrp_suggestion` | Loại (`BUY`, `MAKE`), mặt hàng, số lượng, ngày bắt đầu, ngày cần, nguồn nhu cầu, trạng thái (`OPEN`, `CONVERTED`), chứng từ đã sinh |

- **Gợi ý MPS** `GET /api/production-plan/suggestions?from=&to=`: mỗi tháng lấy số lớn hơn giữa dự báo và đơn bán chưa giao theo `delivery_date` (đơn không có ngày giao tính vào tháng hiện tại; phần quá hạn cũng vậy).
- **MRP**, từ cấp BOM cao xuống thấp, từng mặt hàng, theo ngày:
  - Nhu cầu: kế hoạch, cộng phần NVL chưa xuất của lệnh đang mở, cộng nhu cầu nổ từ lệnh dự kiến cấp trên.
  - Nguồn: tồn ở kho `STANDARD` (tồn thực, không trừ phần giữ vì nhu cầu giữ đã nằm ở vế trên), đơn mua chưa nhận, lệnh đang mở chưa nhập.
  - Thiếu so với tồn an toàn thì ra đề xuất, làm tròn lên theo `lot_multiple`, ngày bắt đầu = ngày cần − thời gian chờ. Ngày bắt đầu đã qua thì vẫn đề xuất và đánh dấu trễ.
- **Đơn mua chưa có ngày nhận dự kiến:** thêm `expected_date` (có thể trống) vào `pur.purchase_order_line`; trống thì coi như về ngay (TK-9).
- **Chuyển đổi** `POST /api/mrp-suggestions/convert`: các dòng `BUY` thành một đề nghị mua nháp qua `PurchasingApi.createRequisition` (cần thêm `purchasing.requisition:create`), mỗi dòng `MAKE` thành một lệnh nháp.
- Vấn đề nghiệp vụ (mặt hàng `MAKE` không có BOM hiệu lực…) ghi vào lần chạy, không ném lỗi.

## 8. Chất lượng (`qms`)

| Bảng | Nội dung |
|---|---|
| `qms.inspection_plan` (+ `_criterion`) | Mặt hàng, khâu (`IQC`, `IPQC`, `FQC`), cỡ mẫu, trạng thái; chỉ tiêu đo (dưới, trên) hoặc đạt/không đạt. Mỗi mặt hàng và khâu một bản đang dùng |
| `qms.inspection` (+ `_result`) | Phiếu kiểm tra: khâu, dòng phiếu nhập hoặc công đoạn của lệnh, số kiểm, số đạt, số không đạt, kết quả từng chỉ tiêu, trạng thái (`DRAFT`, `CONCLUDED`) |
| `qms.ncr` | Chứng từ `NCR`: nguồn, mặt hàng, số lượng, mô tả lỗi, nguyên nhân, cách xử lý (`RETURN_TO_SUPPLIER`, `REWORK`, `SCRAP`, `ACCEPT_AS_IS`) |

- Cổng `ReceiptInspection.check(StockMoveView, CheckPhase)` ở gói gốc `inventory`. Thiếu phiếu kiểm tra đã kết luận hoặc số không khớp: `409 MEP-QMS-INSPECTION-REQUIRED`, mỗi dòng một mục `errors[]`.
- Sửa số lượng dòng phiếu nhập sau khi đã kết luận thì số không khớp nữa, phải kiểm lại.
- `inv.stock_move_line.rejected_quantity` mở cho cả `PRODUCTION_RECEIPT`.

## 9. Giá thành (`acc`)

### 9.1 Chiều lệnh trên sổ cái

- `acc.journal_line`, `acc.journal_voucher_line`: thêm `production_order_id`. `acc.posting_rule_line`: thêm `production_order_field`. `LedgerLine` thêm trường tương ứng.
- `GeneralLedger` kiểm: lệnh có trong tenant; chỉ 154, 621, 622, 627 được mang lệnh; 621 bắt buộc mang lệnh (`422 MEP-ACC-PRODUCTION-ORDER-INVALID`, theo dòng). Phiếu đảo giữ nguyên lệnh.
- Bút toán giá thành có nguồn mới `COSTING` (bút toán của tháng) và `COSTING_LATE` (mục 9.5), mỗi chứng từ tối đa một bút toán mỗi nguồn.

### 9.2 Bảng

| Bảng | Nội dung |
|---|---|
| `acc.cost_allocation_basis` | Đơn vị, khoản mục (`LABOR`, `OVERHEAD`), tiêu thức (`LABOR_HOURS`, `MACHINE_HOURS`, `PIECEWORK`, `MATERIAL_COST`). Thiếu thì theo giờ công |
| `acc.costing_run` | Chứng từ `COSTING_RUN`: tháng, phương pháp dở dang (`MATERIAL`, `EQUIVALENT_UNITS`), tổng |
| `acc.cost_sheet` | Một dòng mỗi lệnh: cấp BOM; dở dang đầu và cuối, mỗi số chia ba phần (NVL, nhân công, chung); 621, 622, 627; phần vượt mức; phế liệu; số nhập; số dở dang tương đương; tổng và đơn giá thực tế; giá tạm; chênh lệch |
| `acc.costing_exclusion` | Phần vượt mức kế toán nhập: lệnh hoặc đơn vị, **số hiệu tài khoản** (621, 622, 627…), số tiền, lý do. Cần số hiệu để biết ghi Có tài khoản nào |
| `acc.costing_wip_override` | Dở dang nhập tay: lệnh, số dở dang hoặc số tiền NVL, lý do |
| `acc.costing_run_allocation` | Chia 622, 627: đơn vị, tài khoản, lệnh, tiêu thức, số tiền |
| `acc.costing_run_variance` | Chênh lệch theo mặt hàng, kho, nơi đi, số tiền |

### 9.3 Cách tính

Ký hiệu cho lệnh `o` trong tháng: `D0` dở dang đầu, `C1`, `C2`, `C3` là 621, 622, 627; `X` phần vượt mức; `Q` số nhập kho; `q` số dở dang.

1. **Lấy số trên sổ cái.** `D0` là số dư 154 của lệnh cuối tháng trước (cộng bút toán đầu kỳ nếu là tháng chuyển đổi). `C1` và phần `C2`, `C3` ghi đích danh lệnh lấy thẳng.
2. **Chia 622, 627.** Số của đơn vị `u` không gắn lệnh, trừ phần vượt mức của `u`, chia cho các lệnh có phân xưởng là `u` hoặc nằm dưới `u`, theo tiêu thức của `u`, đọc từ phiếu báo trong tháng (`MATERIAL_COST` dùng 621 trước bước 4). Có tiền mà tổng tiêu thức bằng 0: `422 MEP-ACC-COSTING-INVALID`, kế toán đổi tiêu thức hoặc đưa vào phần vượt mức.
3. **Số dở dang.** Với công đoạn `k`: `q_k` = số đạt lũy kế của `k` − số hỏng lũy kế ở các công đoạn sau − số đã nhập − số không đạt lúc nhập, không âm. `q = q_1`. Số tương đương `e = Σ w_k × q_k`, với `w_k` là phần giờ công chuẩn của công đoạn `k`. Lệnh không có routing: `q = e =` số của lệnh trừ số đã nhập.
4. **Giá thành, theo cấp BOM từ thấp lên cao:**
   - Lệnh đã đóng tới cuối tháng: dở dang cuối bằng 0.
   - `Q = 0` và lệnh chưa đóng: mọi chi phí nằm lại dở dang.
   - `MATERIAL`: dở dang cuối = (NVL của `D0` + `C1` − `X1`) × `q / (Q + q)`. Nhân công và chi phí chung vào hết hàng đã nhập.
   - `EQUIVALENT_UNITS`: phần NVL như trên; phần nhân công và chung nhân `e / (Q + e)`.
   - Tổng giá thành `Z` = `D0` + `C1` + `C2` + `C3` − `X` − dở dang cuối − phế liệu.
   - Chênh lệch `V` = `Z` − giá tạm đã nhập. Bán thành phẩm: phần của `V` đã dùng cộng vào `C1` của lệnh cấp trên trước khi tính lệnh đó.
5. **Lệnh đã đóng mà không nhập gì** nhưng còn chi phí: buộc kế toán đưa hết vào phần vượt mức, vì không có sản phẩm nào gánh.

`Z` âm, dở dang âm hoặc phần vượt mức lớn hơn chi phí thì từ chối.

### 9.4 Chia chênh lệch của một mặt hàng

Gộp `V` của mọi lệnh cùng mặt hàng. `r` là tồn cuối tháng trên mọi kho, `N` là số nhập từ sản xuất trong tháng.

- Phần vào tồn = `V × min(r, N) / N`, chia cho các kho theo tồn cuối tháng của từng kho (kho gửi bán thì tài khoản 157).
- Phần còn lại chia theo số lượng xuất trong tháng: xuất cho lệnh thì vào 621 của lệnh đó; bán, xuất dùng chung và hao hụt thì vào 632.
- Chuyển kho nội bộ không tính là xuất: hàng nhập kho xưởng rồi chuyển sang kho thành phẩm vẫn là hàng còn tồn.

Quy ước "hàng cũ xuất trước" này giống `adjustCost` của GĐ 2, dùng cho cả bình quân lẫn FIFO.

### 9.5 Hàng rời kho sau cuối tháng (Q-15)

Phần vào tồn được ghi đủ ở ngày cuối tháng. Nếu tới lúc duyệt một phần hàng đó đã xuất, giá trị của phần ấy chuyển tiếp ra nơi đi thật bằng bút toán thứ hai (`COSTING_LATE`), ghi ngày duyệt. Nhờ vậy sổ kho và sổ cái bằng nhau ở mọi ngày.

`InventoryApi` thêm:

- `productionFlows(tháng, mặt hàng)`: tồn cuối tháng theo kho, số xuất theo nơi đi; chỉ đọc.
- `applyProductionVariance(chứng từ, ngày, các phần theo mặt hàng và kho)`: khóa dòng tồn, ghi `inv.cost_adjustment`, trả lại phần đã rời kho kèm nơi đi. FIFO thì cộng vào các lớp còn lại mới nhất. `inv.cost_adjustment.stock_move_line_id` thành có thể trống cho loại này.

### 9.6 Bút toán MFG-CLOSE

| Phần | Nợ | Có |
|---|---|---|
| Phần vượt mức | 632 | 621, 622, 627 |
| Kết chuyển chi phí | 154 (lệnh) | 621, 622, 627 (từng số hiệu, từng đơn vị) |
| Chênh lệch bán thành phẩm đã dùng | 621 (lệnh trên), rồi 154 (lệnh trên) | 154 (lệnh dưới), rồi 621 (lệnh trên) |
| Chênh lệch còn lại | 155, 154, 157, 632 | 154 (lệnh) |

Chênh lệch âm thì đổi bên. Sau bút toán, 621, 622, 627 bằng 0 và số dư 154 của mỗi lệnh đúng bằng dở dang cuối trên bảng giá thành.

### 9.7 Vòng đời, chốt ngày, khóa kỳ

- Lập, tính lại, trình, duyệt, đảo theo khuôn ADR 0042. Trình và duyệt đều tính lại và so từng dòng (`409 MEP-ACC-COSTING-STALE`).
- **Điều kiện lập và duyệt:** tháng đã kết thúc; tháng trước đã chốt hoặc không có gì để chốt; mọi sự kiện kho và sản xuất tới cuối tháng đã hạch toán (không còn chờ hay lỗi). Nếu không: `422 MEP-ACC-COSTING-INVALID`, nêu số sự kiện.
- **Chốt ngày.** `platform.kernel` khai `StockDateGuard.requireOpen(ngày)`, `accounting` cài. Kho gọi ở mỗi lần ghi sổ (phiếu kho, kiểm kê), `manufacturing` gọi khi ghi sổ phiếu báo và khi đóng lệnh. Tháng đã chốt thì `409 MEP-ACC-COSTING-CLOSED`: dùng ngày của tháng sau, hoặc đảo chứng từ giá thành. Hóa đơn mua về muộn không bị chặn, vì nó không đổi số lượng.
- **Đảo** chỉ cho tháng chốt gần nhất, cần đăng nhập hai lớp. Bút toán chính là ảnh ngược; phần giá trị tồn trả lại theo cùng cách ở mục 9.5.
- **Khóa kỳ** thêm `CostingCloseCheck`: không còn chứng từ giá thành chưa ghi sổ, và 621, 622, 627 bằng 0. Test khóa kỳ đang có mà dùng 627 phải thêm bước giá thành.
- Kết chuyển ACC-CLOSE không đổi. Chạy trước giá thành thì sau đó phải lập chứng từ kết chuyển bổ sung; tài liệu hướng dẫn chạy sau.

### 9.8 Đối chiếu

`GET /api/inventory-reconciliation`: dòng 154 chỉ so phần **không** mang lệnh với bán thành phẩm trong kho, và thêm một mục "dở dang theo lệnh" liệt kê số dư 154 của từng lệnh. Vì vậy đối chiếu đúng cả giữa tháng.

### 9.9 Ví dụ tính tay

Đã kiểm lại bằng phép tính `Decimal` độc lập.

**Lệnh A, theo ví dụ mục 7:** 621 60 triệu, 622 15 triệu, 627 10 triệu, dở dang 5 triệu do kế toán nhập. `Z` = 80 triệu, 500 ghế, **160.000 đ/ghế**. Giá tạm 155.000 → 77,5 triệu, `V` = 2,5 triệu. Đã bán 200, còn 300: vào 155 là 1,5 triệu, vào 632 là 1 triệu.

**Lệnh K (khung) và B (ghế), hai cấp:**

| | Lệnh K | Lệnh B |
|---|---|---|
| Số nhập, số dở dang | 100, 0 | 60, 20 |
| 621 trên sổ | 20.000.000 | 26.000.000 (80 khung × 240.000 + NVL khác 6.800.000) |
| Chênh lệch từ cấp dưới | | 800.000 |
| 622 + 627 | 5.000.000 | 6.900.000 |
| Dở dang cuối | 0 | 26.800.000 × 20/80 = 6.700.000 |
| `Z`, đơn giá | 25.000.000, **250.000** | 27.000.000, **450.000** |
| Giá tạm, chênh lệch | 240.000, 1.000.000 | 440.000, 600.000 |
| Chia chênh lệch | 200.000 vào tồn (20 khung), 800.000 vào lệnh B | 600.000 vào tồn |

Kiểm: 154 của lệnh B = 26.800.000 + 6.900.000 − 26.400.000 − 600.000 = 6.700.000, bằng dở dang cuối.

## 10. Dữ liệu đầu kỳ

| Mẫu nhập | Module | Nội dung |
|---|---|---|
| `EMPLOYEE`, `BOM`, `ROUTING` | `hr`, `manufacturing` | Danh mục |
| `OPENING_PRODUCTION_ORDER` | `manufacturing` | Lệnh đang làm, chỉ phần còn lại chưa nhập kho; `opening_ref` duy nhất; vật tư chỉ phần còn phải xuất |
| `OPENING_WIP` | `accounting` | Phần thứ năm của chứng từ số dư đầu kỳ: số lệnh cũ, chi phí dở dang chia NVL, nhân công, chung |

Đối chiếu lúc duyệt: tổng dở dang theo lệnh cộng giá trị bán thành phẩm của phiếu nhập đầu kỳ phải bằng số dư 154. Nên thứ tự nhập là: lệnh đang làm, tồn đầu kỳ, rồi chứng từ số dư. Bút toán đầu kỳ tách dòng 154 theo lệnh, như 131 và 331 tách theo hóa đơn.

Lệnh đầu kỳ có routing thì công đoạn bắt đầu từ 0: sản phẩm đang dở phải báo lại từ công đoạn đầu với giờ bằng 0 (TK-15).

## 11. Quyền và vai trò mẫu

| Quyền | Vai trò mẫu |
|---|---|
| `hr.employee:read\|create\|update` | Nhân sự đủ ba; Quản đốc `read` |
| `manufacturing.work-center`, `.bom`, `.routing` `:read\|create\|update` | Quản đốc |
| `manufacturing.plan:read\|create\|update` (dự báo, MPS, MRP, thông số hoạch định, cài đặt) | Quản đốc |
| `manufacturing.order:read\|create\|approve\|cancel` | Quản đốc `read`, `create`, `cancel`; Giám đốc `read`, `approve` |
| `manufacturing.operation-report:read\|create\|approve` | Quản đốc `read`, `create`; Giám đốc `read`, `approve` |
| `manufacturing.planned-cost:read\|create` (nhạy cảm) | Kế toán viên |
| `accounting.costing:read\|create\|approve` (`read` nhạy cảm) | Kế toán viên `read`, `create`; Kế toán trưởng `read`, `approve`; Giám đốc `read` |
| `quality.inspection-plan`, `.inspection` `:read\|create\|update`, `quality.ncr:read\|create\|approve` | Nhân viên chất lượng (mới), không có `ncr:approve`; Quản đốc `read` và `ncr:approve` |
| `inventory.stock-move:create`, `:update`, `purchasing.requisition:create` | thêm cho Quản đốc |
| `inventory.stock-move:approve` | thêm cho Giám đốc, để đứng trong luồng vượt định mức |

- Tách nhiệm `FULL` nên doanh nghiệp có một quản đốc vẫn cần người khác duyệt phiếu báo; mẫu đặt là Giám đốc, thực tế nên lập vai trò "Trưởng xưởng" (TK-13).
- Giám đốc có thêm `stock-move:approve` không tạo cặp xung đột nào trong `DutyPairs` với các quyền đang có của vai trò (đã đối chiếu với `DefaultRoleTemplates`), Quản đốc thêm quyền lập phiếu cũng vậy.
- Luồng mẫu mới: `STOCK_ISSUE_OVER_NORM` (Giám đốc rồi Thủ kho).
- Tenant đã có: giao tay quyền, tạo tay vai trò và luồng, thêm tay sáu quy tắc.

## 12. Chia lát và test

| Lát | Nội dung | Test chính |
|---|---|---|
| **0. Nền** | `hr.employee`; trung tâm công việc, BOM, routing, thông số hoạch định, giá kế hoạch; ba mẫu nhập | Vòng BOM bị chặn, kể cả hai người đưa vào dùng cùng lúc; phiên bản theo ngày; phiên bản đã dùng không sửa được; cách ly tenant |
| **1. Lệnh và kho** | Khóa mới của `StockMoveSource`; chiều lệnh trên sổ cái; lệnh sản xuất; bốn loại phiếu; sáu sự kiện; luồng vượt định mức; giữ NVL | Hai phiếu xuất đồng thời không cùng lọt định mức; phiếu thường thành vượt thì 409; trả hết NVL thì 621 của lệnh về 0; đảo từng loại; 621 thiếu lệnh bị từ chối; toàn bộ test kho của GĐ 2 vẫn xanh |
| **2. Báo công đoạn** | Phiếu báo, phiếu đảo, tiến độ, `ManufacturingApi.activity` | Số đạt không vượt công đoạn trước khi hai phiếu cùng duyệt; tự duyệt bị chặn; đảo khi công đoạn sau đã dùng thì chặn |
| **3a. Tính giá thành** | Bảng, bộ tính (thuần Java), chứng từ tới `PENDING_APPROVAL` | Ví dụ 9.9 bằng unit test; phân bổ hết từng đồng; hai cách dở dang; lệnh không nhập gì; ba cấp BOM |
| **3b. Ghi sổ giá thành** | Bút toán, `applyProductionVariance`, `COSTING_LATE`, chốt ngày, đảo, khóa kỳ, đối chiếu | 621, 622, 627 về 0; sổ kho bằng sổ cái cả khi hàng đã xuất sang tháng sau, bình quân và FIFO; phiếu kho và chốt giá thành chạy đồng thời; đảo rồi chốt lại ra cùng số |
| **4. MPS, MRP** | Dự báo, kế hoạch, MRP qua outbox, chuyển đổi, `expected_date` | Ví dụ hai cấp tính tay; chạy lại handler không nhân đôi; đo thời gian với 1.000 mặt hàng |
| **5. Chất lượng** | Tiêu chuẩn, phiếu kiểm tra, cổng `ReceiptInspection`, NCR, vai trò mới | Chưa kiểm thì không nhập được; số không đạt không vào tồn; mặt hàng không có tiêu chuẩn như cũ |
| **6. Đầu kỳ và cổng** | Hai mẫu nhập đầu kỳ, `Gd3GateIT` theo `data/` | Cổng 1 và 2 của bản yêu cầu, bình quân và FIFO |

Mỗi lát còn các việc cố định như GĐ 2 (mục 12 của [thiết kế GĐ 2](../gd2/thiet-ke.md)). Lát 1 thêm loại sự kiện mới nên bản phát hành dừng core-worker cũ trước.

## 13. Quyết định mới (đã duyệt)

| Mã | Quyết định | Lý do ngắn | Phương án khác |
|---|---|---|---|
| TK-1 | Phế liệu khai sẵn thành dòng `SCRAP` của BOM | Phiếu nhập phế liệu có dòng nguồn để trỏ, có giá ước tính sẵn | Nhập mặt hàng tự do |
| TK-2 | Người lập sửa được dòng định mức của lệnh khi còn nháp | Thay vật tư cho một lệnh là việc thường ngày; lệnh vẫn có người duyệt | Chỉ theo BOM |
| TK-3 | Không mở lại lệnh đã đóng | Giá thành đã coi dở dang bằng 0 | Cho mở lại khi tháng chưa chốt |
| TK-4 | Số nhập kho bị chặn bởi số đạt công đoạn cuối **đã duyệt** | L-6; buộc phiếu báo phải kịp thời | Chỉ cảnh báo |
| TK-5 | 621 bắt buộc có lệnh | 621 không có lệnh thì không giá thành nào gánh | Coi như chi phí chung của đơn vị |
| TK-6 | Chi phí ghi ở đơn vị cấp trên chia xuống mọi phân xưởng bên dưới | Tiền điện của cả nhà máy thường ghi một dòng | Buộc ghi đúng phân xưởng |
| TK-7 | Chênh lệch chia theo mặt hàng trên mọi kho, chuyển kho nội bộ không tính là xuất | Hàng thường nhập kho xưởng rồi chuyển đi ngay; chia theo từng kho sẽ đẩy nhầm sang 632 | Theo từng dòng nhập như `adjustCost` |
| TK-8 | Chốt giá thành thì khóa ngày của kho và xưởng | Phiếu lùi ngày làm sai giá đã chốt | Cho phép, rồi lập chứng từ giá thành bổ sung |
| TK-9 | Thêm `expected_date` vào dòng đơn mua, có thể trống | MRP cần biết hàng về khi nào | Dùng ngày đơn cộng thời gian chờ |
| TK-10 | Tính giá thành ngay trong request | Vài trăm lệnh; giữ một khuôn với các chứng từ chạy tháng | Tính ở worker |
| TK-11 | Hàng không đạt lúc nhập kho tính là hỏng, chi phí do hàng đạt gánh, trừ khi kế toán đưa vào phần vượt mức | Hỏng trong định mức là chi phí bình thường | Luôn đưa vào 632 |
| TK-12 | Lệnh đóng mà không ra sản phẩm: chi phí vào 632 | Không có sản phẩm nào gánh **[CM]** | 811 |
| TK-13 | Vai trò mẫu duyệt lệnh và phiếu báo là Giám đốc | Mục 10.2 không có Trưởng xưởng | Thêm vai trò mẫu Trưởng xưởng |
| TK-14 | Đối chiếu 154 tách dòng có lệnh và không có lệnh | Đúng cả giữa tháng, không cần chờ chốt | So tổng 154 sau khi chốt |
| TK-15 | Lệnh đầu kỳ bắt đầu công đoạn từ 0 | Không thêm mẫu nhập tiến độ công đoạn | Nhập số đạt từng công đoạn |
| TK-16 | Tiêu thức mặc định là giờ công cho cả 622 và 627 | Luôn có số nếu xưởng báo giờ | Bắt buộc cấu hình trước |

## 14. Giới hạn đã biết

- Một phiếu nhập muộn sau khi chốt tháng phải ghi ngày tháng sau.
- Chênh lệch giá hóa đơn mua của NVL đã vào sản xuất vẫn vào 632 (Q-14).
- Dở dang tính theo số sản phẩm giả định NVL được xuất đủ ngay từ đầu; xuất dần thì kế toán nhập tay.
- Hệ thống không phát hiện chi phí vượt mức, chỉ ghi nhận số kế toán nhập.
- MRP không biết năng lực máy, không gộp nhu cầu nhiều ngày thành một lô ngoài `lot_multiple`.
- Không có gia công ngoài, đồng sản phẩm, lệnh tái chế, OEE, giá thành theo công đoạn.
- Chưa có giao diện.

## 15. Khác thiết kế khi làm

**Lát 1 (lệnh sản xuất):**

- `mfg.production_order` chưa có `sales_order_line_id` (thêm ở lát 4) và `opening_ref` (lát 6), để mỗi cột đi cùng chức năng dùng nó.
- `mfg.order_stock_line` lưu ngày đảo (`reversed_on`) thay cho cờ đã đảo: phiếu đảo ở tháng sau phải trừ vào tháng sau, không sửa số của tháng đã tính giá thành.
- Một record sự kiện `ProductionStockMoved` cho sáu loại, như `StockTransferred` của GĐ 2.
- Lệnh đã đóng thì không đảo phiếu kho của nó.
- Số phế liệu thu hồi không bị chặn bởi số dự kiến: thu được nhiều hơn dự kiến là chuyện thường và chỉ làm giảm giá thành.
- Vai trò mẫu: Quản đốc có thêm `inventory.stock-balance:read` và `purchasing.requisition:read`, Thủ kho có thêm `manufacturing.order:read`, để lập và kiểm phiếu của lệnh.

**Lát 2 (phiếu báo công đoạn):**

- Ràng buộc "mỗi phân xưởng, ngày, ca một phiếu" của ADR 0054 được kiểm lúc lập và sửa, chỉ tính phiếu chưa bị đảo. Nhãn ca là chữ tự do (tối đa 20 ký tự), nên hai tổ làm cùng ca có thể ghi hai nhãn khác nhau.
- Dòng có thêm `piece_amount` (số đạt × đơn giá, làm tròn VND từng dòng), để giá thành và lương khoán của GĐ 4 dùng cùng một con số.
- Sản lượng chỉ kiểm lúc duyệt, không kiểm lúc trình. Số hỏng không tính vào mức chặn, đúng như L-6 chỉ nói số đạt.
- Ngày phiếu không trước ngày lệnh; ngày phiếu đảo không trước ngày phiếu gốc; ngày đóng lệnh không trước phiếu báo cuối cùng.
- Lệnh đã đóng thì không đảo phiếu báo của nó, như phiếu kho ở lát 1.
- Mã lỗi thêm ngoài `MEP-MFG-REPORT-EXCEEDS`: `REPORT-INVALID`, `REPORT-DUPLICATE`, `REPORT-NOT-REVERSIBLE`, `ORDER-HAS-OPEN-REPORTS`.

**Lát 3a (tính giá thành):**

- API thêm để đọc: `MasterDataApi.orgUnitsWithin` (đơn vị cùng mọi đơn vị cấp dưới, để chia chi phí chung), `InventoryApi.productionFlows` (tồn cuối tháng và nơi đi) và hai trường tiền nhập kho, phế liệu trong tháng của `ProductionActivity`.
- Dở dang đầu tháng suy từ số dư 154 của lệnh cuối tháng cộng giá tạm đã nhập và phế liệu trong tháng, nên gồm cả bút toán đầu kỳ và phiếu kế toán ghi thẳng 154. Ba phần chia theo bảng giá thành tháng trước; phần sổ cái có thêm là nguyên vật liệu.
- Cấp tính lấy theo dòng chảy thật của bán thành phẩm trong tháng, không theo BOM: lệnh được thay định mức lúc lập.
- Lệnh không nhập sản phẩm trong tháng (hoặc nhập ròng âm) thì mọi chi phí nằm lại dở dang, trừ phế liệu và phần đã nhập.
- Phần vượt mức nhận cả tài khoản 154 của lệnh (lấy ra khỏi dở dang đầu) và phần 621 lấy được từ chênh lệch bán thành phẩm cấp dưới.
- Quy trình không khai giờ chuẩn thì các công đoạn nặng như nhau khi quy đổi sản lượng tương đương.
- Hàng nhập trong tháng mà tồn và nơi đi không giải thích hết thì phần còn lại vào 632.
- Tháng trước chưa chốt chỉ chặn khi có gì để chốt: còn số dư 621, 622, 627, có nhập sản phẩm, hoặc lệnh đã đóng còn dở dang.
- Lập và sửa chỉ nhận tháng đã kết thúc. Duyệt và đảo làm ở lát 3b.
- Mã lỗi: `MEP-ACC-COSTING-INVALID` (422), `MEP-ACC-COSTING-STALE` (409).

**Lát 3b (ghi sổ giá thành):**

- Phần chênh lệch còn lại trong kho (mục 9.5) với FIFO tính theo các lớp nhập tới cuối tháng, không theo "lớp mới nhất": lớp nhập sau cuối tháng không nhận chênh lệch của tháng trước. Với bình quân, hàng cũ và hàng mới đã trộn nên phần ở lại tính theo tỷ lệ số lượng.
- Số hiệu 15x, 157, 632, 621, 154 của bút toán lấy từ quy tắc MFG-RCV, SAL-DLV, MFG-ISS của tenant ở ngày cuối tháng, để giá thành và phiếu kho luôn dùng cùng tài khoản; tenant không có quy tắc thì theo mặc định TT99.
- Khóa kỳ thêm một điều kiện ngoài 621, 622, 627: tháng có nhập sản phẩm từ lệnh mà chưa chốt giá thành cũng bị chặn, vì hàng còn mang giá tạm.
- Phiếu đảo có hai bút toán như chứng từ gốc: ảnh ngược của `COSTING` ngày cuối tháng, và `COSTING_LATE` ngày duyệt phiếu đảo cho phần giá trị tồn đã rời kho.
- Đóng lệnh cũng bị chốt ngày (theo ngày đóng), vì lệnh đóng thì dở dang bằng 0.
- Phần chuyển tiếp của hàng đã xuất cho một lệnh mà lệnh đó đóng từ trước tháng duyệt thì vào 632, không vào 621 của lệnh: lệnh đã đóng không còn tháng nào tính giá thành để nhận số đó.
- Mã lỗi: `MEP-ACC-COSTING-CLOSED` (409).

**Lát 4 (kế hoạch và MRP):**

- Nguồn và nhu cầu tính cả chứng từ chưa duyệt: lệnh nháp, đơn mua nháp, và dòng đề nghị mua chưa thành đơn mua mà ngày cần chưa qua. Mục 7 chỉ nói đơn mua chưa nhận và lệnh đang mở; làm đúng thế thì đề xuất vừa chuyển đổi mà chưa duyệt bị đề xuất lại ở lần chạy sau. Đề nghị mua quá ngày cần thì thôi tính, vì chưa có thao tác đóng đề nghị mua.
- Lần chạy chỉ nhận ngày cuối, ngày đầu luôn là hôm nay: tồn kho là tồn hiện tại nên bắt đầu từ ngày khác là sai số.
- Dòng kế hoạch có ngày đã qua thì bỏ; nhu cầu của lệnh và hàng về đã quá ngày thì tính vào hôm nay. Kế hoạch không tự trừ phần đã làm xong: người lập kế hoạch xóa hay sửa dòng.
- Mặt hàng không có dòng thông số: có BOM hiệu lực thì tự làm, không thì mua, thời gian chờ và tồn an toàn bằng 0.
- Lần chạy quá 15 phút chưa xong thì yêu cầu sau đánh dấu nó `FAILED` và thay nó, để một sự cố ở worker không khóa MRP mãi.
- Vấn đề của lần chạy là bảng riêng `mfg.mrp_issue`, không phải một cột của `mfg.mrp_run`. Nguồn nhu cầu của đề xuất là ba con số (kế hoạch, lệnh, cấp trên) của ngày cần; phần còn lại của số lượng là bù tồn an toàn, thiếu dồn và làm tròn lô.
- Lần chạy và lần chuyển đổi xếp hàng ở một khóa theo doanh nghiệp, để không đề xuất trùng số vừa chuyển đổi.
- `expected_date` chép từ ngày cần của đề nghị mua; đơn mua lập từ yêu cầu báo giá và mẫu nhập đầu kỳ để trống. Đơn đã duyệt thì không sửa được ngày này.
- `sales_order_line_id` của lệnh chỉ nhận dòng đơn bán đã duyệt, chưa đóng, cùng mặt hàng; không chặn làm nhiều hơn số bán.
- Vấn đề đã ghi ở ADR 0053 vẫn đúng: MRP dài làm chậm hạch toán của mọi doanh nghiệp trên cùng worker.
- Mã lỗi: `MEP-MFG-PLAN-INVALID` (422), `MEP-MFG-MRP-RUNNING` (409), `MEP-MFG-SUGGESTION-NOT-OPEN` (409).

**Lát 5 (chất lượng):**

- Số đạt và không đạt trên phiếu kiểm tra theo đơn vị của dòng phiếu nhập, không theo đơn vị cơ sở: mua theo thùng 12 cái, hỏng 1 cái là 0,0833 thùng, quy đổi ra 0,9996 cái thì không bao giờ khớp dòng. Cỡ mẫu và số mẫu đã kiểm vẫn theo đơn vị cơ sở.
- Khâu suy từ loại phiếu nhập; phiếu kiểm tra lập được khi phiếu nhập còn nháp hoặc đang chờ duyệt, nên tiêu chuẩn vừa đưa vào dùng không làm kẹt phiếu đang chờ.
- Mỗi dòng nhiều nhất một phiếu kiểm tra đang làm dở, nhưng kiểm lại được nhiều lần; lần kết luận sau cùng có hiệu lực. Không so phiên bản tiêu chuẩn của lần kiểm với bản đang dùng.
- Có chỉ tiêu không đạt mà số không đạt bằng 0 thì bắt buộc ghi lý do. Cỡ mẫu lớn hơn cả lô thì kiểm cả lô.
- NCR lập rời được khi không có phiếu kiểm tra; `RETURN_TO_SUPPLIER` bị từ chối khi phiếu kiểm tra không phải đầu vào; nguyên nhân bắt buộc lúc trình. NCR đã duyệt không sửa, không đảo.
- Hỏng cả lô thì dòng phiếu nhập không lập được (số lượng dòng phải lớn hơn 0, từ GĐ 2): bỏ dòng, ghi lỗi bằng NCR từ phiếu kiểm tra. Phiếu kiểm tra không ghim số lô.
- `QualityApi` và gói `events` vẫn rỗng: chưa module nào cần đọc chất lượng.
- API thêm: `InventoryApi.moveLine`, `ManufacturingApi.operation`. Mã lỗi: `MEP-QMS-PLAN-INVALID`, `-INSPECTION-INVALID`, `-NCR-INVALID` (422), `MEP-QMS-PLAN-INVALID-STATE`, `-INSPECTION-CONCLUDED`, `-INSPECTION-REQUIRED` (409).

**Lát 6 (đầu kỳ và test cổng):**

- Tệp lệnh đang làm có mỗi dòng một vật tư còn phải xuất; lệnh đã xuất hết vật tư có đúng một dòng để trống vật tư. Ngày lệnh và ngày bắt đầu là ngày chuyển đổi, phải là ngày đầu tháng; BOM và quy trình lấy bản hiệu lực ở ngày đó. Phế liệu dự kiến chép từ BOM theo số còn lại.
- Lệnh đầu kỳ còn nháp không sửa được: xóa rồi nhập lại, như đơn bán đầu kỳ.
- Nhập kho sản phẩm của lệnh đầu kỳ bắt buộc có giá kế hoạch (`MEP-MFG-PLANNED-COST-MISSING`): vật tư của lệnh chỉ là phần còn lại nên giá tạm tự tính sẽ thấp hơn thật.
- `OPENING_WIP` chỉ nhận lệnh đầu kỳ **đã duyệt**, vì sổ cái chỉ nhận dòng của lệnh đã duyệt. Thứ tự nhập: lệnh đang làm (duyệt), tồn đầu kỳ (duyệt), chi phí dở dang, rồi trình chứng từ số dư.
- Đối chiếu 154 so trên tổng các tài khoản 154, vì tồn kho không cho biết bán thành phẩm nằm ở tài khoản chi tiết nào; thêm một phép so theo tài khoản chi tiết khi dở dang của nó vượt số dư.
- Ba phần dở dang đầu của tháng giá thành đầu tiên lấy từ chứng từ số dư đầu kỳ; từ tháng sau lấy từ bảng giá thành đã chốt.
- **Sửa lỗi của lát 3b, do test cổng tìm ra:** với FIFO, chênh lệch giá thành từng chia cho mọi lớp nhập tới cuối tháng nên làm lệch cả lớp của tháng trước đã có giá đúng. Nay chỉ vào số hàng mới nhất của mỗi kho, nhiều nhất bằng số nhập từ sản xuất trong tháng; hàng cũ rời kho trước khi chốt không mang theo chênh lệch (đúng "hàng cũ xuất trước" của mục 9.4). Tổng tồn và sổ cái cuối tháng không đổi; bình quân di động không đổi.
- API thêm: `ManufacturingApi.orderIdByOpeningRef`, `InventoryApi.openingValue`, `GET /api/opening-balances/{id}/wip-lines`. Không thêm mã lỗi, quyền hay loại sự kiện.
