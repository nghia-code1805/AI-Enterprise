# GĐ 2 · Bản yêu cầu: Mua – Bán – Kho

- **Trạng thái:** Đã duyệt (2026-12-22): người dùng chốt cả 20 phương án đề xuất ở mục 9; điểm có tác động kiến trúc ghi ở ADR 0046–0050. Tài liệu 1/4 của GĐ 2. Thứ tự: yêu cầu (tài liệu này) → ADR cho các điểm cần chốt → thiết kế (`thiet-ke.md`) → bộ số liệu cổng (`data/`). Chưa có code.
- **Nguồn:** đặc tả [mục 1](../../spec/01-tom-tat-gia-dinh.md), [3](../../spec/03-du-lieu-chu.md), [4.1, 4.2](../../spec/04-quy-trinh.md), [5](../../spec/05-phan-he.md), [6](../../spec/06-hach-toan.md), [7](../../spec/07-gia-thanh.md), [9.7](../../spec/09-kien-truc.md), [10](../../spec/10-phan-quyen.md), [11.1](../../spec/11-so-du-dau-ky.md), [12](../../spec/12-luu-tru.md), [13](../../spec/13-lo-trinh.md); checklist [`README.md`](README.md); [`docs/thuat-ngu.md`](../../thuat-ngu.md); các ADR dẫn ở từng mục.
- **Cách đọc:** mỗi yêu cầu có mã (`K-…` kho, `M-…` mua, `B-…` bán, `C-…` chung) để thiết kế và test dẫn lại. Điểm đặc tả chưa nói hoặc nói chưa đủ để code nằm ở mục 9, mã `Q-…`. Điểm có dấu **[CM]** là điểm chuyên môn kế toán cần đối chiếu văn bản (TT99, VAS 02, NĐ 123/2020, NĐ 70/2025) trước khi chạy với số liệu thật.

## 1. Mục tiêu và cổng

GĐ 2 là **cổng MVP**: sau cổng này MEP bán được cho doanh nghiệp thương mại và sản xuất chưa cần tính giá thành (mục 13).

Cổng kiểm tra (checklist):

1. Chạy hết vòng bán (báo giá → đơn bán → giao hàng → hóa đơn điện tử → thu tiền → hàng trả lại) và vòng mua (đề nghị mua → đơn mua → nhận hàng → hóa đơn mua vào → trả tiền).
2. Tồn trên sổ kho bằng số dư TK 152, 155, 156 trên sổ cái (đề xuất thêm 153 và 157, xem Q-14).

## 2. Phạm vi

**Trong phạm vi:**

- Kho (`inv`): phiếu kho là đường duy nhất làm đổi tồn; tồn theo mặt hàng × kho × vị trí × lô/serial; giữ hàng; giá xuất kho; chuyển kho; kiểm kê; xuất dùng chung phân xưởng (INV-OH); nhập tồn đầu kỳ.
- Mua (`pur`): đề nghị mua, yêu cầu báo giá, đơn mua có duyệt theo hạn mức, nhận hàng, kiểm tra đầu vào (mức tối thiểu, Q-6), hóa đơn mua vào, đối chiếu 3 chiều; hóa đơn dịch vụ (PUR-SVC); mua TSCĐ (FA-ACQ); đơn mua đang dở đầu kỳ.
- Bán (`sal`): bảng giá, chiết khấu, báo giá, đơn bán (hạn mức công nợ, ATP, giữ hàng), giao hàng, hóa đơn điện tử qua integration-gateway, hàng trả lại; đơn bán đang dở đầu kỳ.
- Kế toán (`acc`): quy tắc hạch toán mặc định cho các sự kiện mới; thu chi đóng hóa đơn bán, mua (FIN-RCV, FIN-PAY chỉ đích danh hóa đơn); đối chiếu tồn kho – sổ cái.
- Giao diện nhận thông báo qua `GET /api/updates` (chờ duyệt, trạng thái hóa đơn điện tử).

**Ngoài phạm vi (để giai đoạn sau):**

- Sản xuất: MFG-ISS, MFG-RCV, MFG-CLOSE, giá thành, bán thành phẩm (GĐ 3). Kho vẫn phải có loại phiếu cho chúng để GĐ 3 không đổi cấu trúc.
- Kiểm tra chất lượng đầy đủ, NCR (`qms`, GĐ 3).
- CRM (cơ hội, lịch chăm sóc), đánh giá nhà cung cấp: mục 5 có nêu nhưng không nằm trong cổng MVP. Đề xuất để sau (Q-20).
- Kho nâng cao (WMS), lập lịch (APS): GĐ 5.

## 3. Dữ liệu chủ dùng tới

Đã có từ GĐ 0 và GĐ 1 ([ADR 0028](../../adr/0028-du-lieu-chu-md.md), [ADR 0041](../../adr/0041-ngoai-te-ty-gia-va-danh-gia-lai-acc-fx.md)):

| Dữ liệu | Bảng | Dùng ở GĐ 2 |
|---|---|---|
| Mặt hàng | `md.item`: loại, nhóm hạch toán, đơn vị cơ sở, theo dõi `NONE`/`LOT`/`SERIAL`, hạn dùng | Mọi chứng từ kho, mua, bán. Nhóm hạch toán chọn TK 152/153/155/156 (mục 3) |
| Quy đổi đơn vị tính | `md.uom_conversion` | Chứng từ nhập theo đơn vị khác đơn vị cơ sở |
| Kho, vị trí | `md.warehouse` (loại `STANDARD`, `CONSIGNMENT`, `WORK_IN_PROGRESS`, `DEFECTIVE`; đơn vị sở hữu), `md.location` | Tồn theo vị trí; phạm vi "thủ kho A chỉ thấy kho A" |
| Khách hàng | `md.customer`: hạn mức công nợ, số ngày thu tiền | Đơn bán, hóa đơn; chỉ `ACTIVE` dùng được |
| Nhà cung cấp | `md.supplier`: số ngày trả tiền | Đơn mua, hóa đơn mua vào |
| Ngoại tệ, tỷ giá | `md.currency`, `md.exchange_rate` | Chỉ khi GĐ 2 làm mua bán ngoại tệ (Q-12) |
| Tham số pháp lý | `plt.legal_param` | Thuế suất GTGT theo ngày hiệu lực (C-6) |

Còn thiếu, GĐ 2 phải thêm:

- **Thuế suất GTGT mặc định của mặt hàng** (0/5/8/10%, không chịu thuế; mục 3). `md.item` chưa có cột này (Q-8).
- **Bảng giá** (`sal.price_list`, mục 5); ADR 0028 đã ghi "bảng giá của khách hàng làm cùng bảng giá, GĐ 2" (Q-9).
- **Kiểm ngừng dùng:** ngừng dùng khách hàng, nhà cung cấp, mặt hàng, kho còn đơn dở hoặc còn tồn phải bị chặn (ADR 0028, "Chưa làm (có chủ ý)").

## 4. Kho (`inv`, module `inventory`)

Mục 5: bảng `stock_move` (một bảng cho mọi biến động), `stock_balance`, `lot`, `reservation`, `cost_layer`; tên lớp theo `docs/thuat-ngu.md`.

| Mã | Yêu cầu | Nguồn |
|---|---|---|
| K-1 | Tồn chỉ đổi qua phiếu kho. Mua, bán, sản xuất, kiểm kê đều dùng chung một loại chứng từ kho; module khác ghi phiếu qua `InventoryApi`, không ghi thẳng bảng `inv` | Nguyên tắc 3, mục 1; `CLAUDE.md` |
| K-2 | Loại phiếu: nhập mua, nhập hàng bán trả lại, nhập thành phẩm (GĐ 3), nhập điều chỉnh; xuất bán, xuất NVL cho lệnh (GĐ 3), xuất dùng chung phân xưởng, xuất điều chỉnh; chuyển kho; kiểm kê | Mục 4, 5, 6 |
| K-3 | Tồn theo mặt hàng × kho × vị trí × lô (hoặc serial). Mặt hàng `LOT` bắt buộc lô trên mọi dòng; `SERIAL` mỗi đơn vị một số serial; lô có hạn dùng khi mặt hàng có hạn dùng | Mục 3, 5 |
| K-4 | Giữ hàng: đơn bán đã duyệt giữ số lượng; giữ và xuất kiểm bằng khóa dòng `SELECT … FOR UPDATE` trong transaction, độ trễ 0 giây | Mục 4.1 bước 2, 9.7 |
| K-5 | ATP (có thể hứa) = tồn − đã giữ (đề xuất chưa tính hàng đang về, Q-11) | Mục 4.1 |
| K-6 | Giá xuất kho theo cấu hình: bình quân cuối kỳ, bình quân di động hoặc FIFO. Lớp giá ở `cost_layer` | Mục 7 bước 1, checklist. **[CM]**, Q-1 |
| K-7 | Phiếu kho là chứng từ có vòng đời Nháp → Chờ duyệt → Đã duyệt → Đã ghi sổ, số cấp khi duyệt, nhãn `R10` | Nguyên tắc 5, mục 12.1 |
| K-8 | Phạm vi dữ liệu: thủ kho chỉ thấy và lập phiếu cho kho thuộc đơn vị được giao (gồm đơn vị con) | Mục 10.1, ADR 0028 |
| K-9 | Thủ kho không sửa đơn giá, không sửa tồn ngoài phiếu | Mục 10.2 |
| K-10 | Kiểm kê: lập biên bản số thực tế, hệ thống tính chênh lệch, duyệt bởi **Kế toán trưởng và Giám đốc** (hai cấp), rồi sinh phiếu điều chỉnh và INV-ADJ | Mục 6, 10.4 |
| K-11 | Xuất vật tư, CCDC dùng chung phân xưởng (INV-OH): Nợ 627 / Có 152, 153; CCDC giá trị lớn đi qua 242 rồi phân bổ | Mục 6, ADR 0039 "Chưa làm" |
| K-12 | Đối chiếu: giá trị tồn trên sổ kho bằng số dư 152, 153, 155, 156 (và 157 nếu có hàng gửi bán) | Cổng GĐ 2, mục 7 bước 7 |
| K-13 | Nhập tồn kho đầu kỳ: mặt hàng × kho × lô, số lượng và giá trị; tổng giá trị bằng số dư 152, 153, 155, 156 | Mục 11.1 |

Sự kiện của kho (mục 6, `docs/thuat-ngu.md`):

| Mã | Nghiệp vụ | Nợ | Có | Ghi chú |
|---|---|---|---|---|
| INV-OH | Xuất dùng chung phân xưởng | 627 | 152, 153 | |
| INV-ADJ | Kiểm kê thiếu | 1381 | 152, 153, 155, 156 | Chờ xử lý theo biên bản **[CM]** |
| INV-ADJ | Kiểm kê thừa | 152, 153, 155, 156 | 3381 | Chờ xử lý theo biên bản **[CM]** |

Phiếu kho của SAL-DLV, PUR-GR (và MFG-ISS, MFG-RCV ở GĐ 3) do `inventory` ghi; module nghiệp vụ gọi `InventoryApi` rồi phát sự kiện của mình (`docs/thuat-ngu.md`, ghi chú sau bảng mã sự kiện).

## 5. Mua hàng (`pur`, module `purchasing`)

Mục 5: bảng `requisition, rfq, purchase_order, purchase_order_line, supplier_invoice`.

| Mã | Yêu cầu | Nguồn |
|---|---|---|
| M-1 | Đề nghị mua từ phòng ban (MRP ở GĐ 3); nhãn `R5` | Mục 4.2 bước 1, 12.1 |
| M-2 | Yêu cầu báo giá (RFQ) tới một hoặc nhiều nhà cung cấp, ghi giá nhận được, chọn nhà cung cấp; nhãn `R5` | Mục 4.2 bước 2 |
| M-3 | Đơn mua duyệt theo giá trị: dưới ngưỡng 1 là Trưởng phòng mua, từ ngưỡng 1 là Giám đốc; ngưỡng là cấu hình của tenant (`plt.approval_flow`) | Mục 10.4 |
| M-4 | Nhận hàng theo đơn mua (một đơn nhiều lần nhận): phiếu nhập kho do thủ kho xác nhận; sự kiện PUR-GR theo giá đơn mua (tạm tính khi chưa có hóa đơn) | Mục 4.2 bước 4, 6 |
| M-5 | Người lập đơn mua không xác nhận nhập kho của chính đơn đó (cặp tách nhiệm) | Mục 10.3 |
| M-6 | Kiểm tra đầu vào (IQC) khi nhận hàng | Mục 4.2 bước 4. Phạm vi ở Q-6 |
| M-7 | Hóa đơn mua vào: đối chiếu 3 chiều đơn mua – phiếu nhập – hóa đơn (số lượng, đơn giá trong dung sai); sự kiện PUR-INV | Mục 4.2 bước 5 |
| M-8 | Chênh lệch giá hóa đơn so với tạm tính: điều chỉnh 152 (hoặc 632 nếu hàng đã xuất) | Mục 6. **[CM]**, Q-3 |
| M-9 | Hóa đơn dịch vụ mua ngoài (PUR-SVC): không qua kho, chi phí theo bộ phận sử dụng | Mục 6 |
| M-10 | Mua TSCĐ (FA-ACQ): Nợ 211, 133 / Có 331, tạo thẻ TSCĐ | Mục 6, ADR 0038. Q-10 |
| M-11 | Nhân viên mua hàng không xác nhận nhập kho, không duyệt thanh toán | Mục 10.2 |
| M-12 | Giá mua là quyền nhạy cảm (xem giá vốn và giá mua) | Mục 10.1 |
| M-13 | Đơn mua đang dở đầu kỳ: chỉ phần còn lại chưa nhận, không sinh bút toán | Mục 11.1 |

| Mã | Nghiệp vụ | Nợ | Có | Ghi chú |
|---|---|---|---|---|
| PUR-GR | Nhập kho hàng mua | 152, 153, 156 | 331 | Theo giá đơn mua, tạm tính nếu chưa có hóa đơn |
| PUR-INV | Hóa đơn mua vào | 133 (1331) | 331 | Kèm điều chỉnh chênh lệch giá (M-8) |
| PUR-SVC | Hóa đơn dịch vụ | 627, 641, 642, 133 | 331 | Theo bộ phận |
| FA-ACQ | Mua TSCĐ | 211, 133 (1332) | 331 | Đồng thời tạo thẻ |

Hệ quả cho công nợ: 331 của PUR-GR và PUR-INV đều sinh khoản mở (ADR 0034). Q-3 phải chốt khoản mở nào là "hóa đơn" để phiếu chi đóng và để hạn trả tính đúng.

## 6. Bán hàng (`sal`, module `sales`)

Mục 5: bảng `price_list, quotation, sales_order, sales_order_line, invoice, invoice_line, sales_return`.

| Mã | Yêu cầu | Nguồn |
|---|---|---|
| B-1 | Bảng giá (theo khách hàng hoặc nhóm), chiết khấu; báo giá theo bảng giá; báo giá nhãn `R5` | Mục 3, 4.1 bước 1 |
| B-2 | Đơn bán: kiểm **hạn mức công nợ** và **ATP** lúc lưu hoặc trình, bằng khóa dòng | Mục 4.1 bước 2, 9.7 |
| B-3 | Đơn vượt hạn mức công nợ hoặc chiết khấu vượt mức: duyệt Trưởng phòng kinh doanh rồi Giám đốc | Mục 10.4 |
| B-4 | Đơn bán đã duyệt giữ hàng (K-4); hàng MTO sinh yêu cầu sản xuất (GĐ 3, chỉ để chỗ) | Mục 4.1 bước 2 |
| B-5 | Giao hàng: phiếu xuất kho bán hàng, một đơn nhiều lần giao; sự kiện SAL-DLV theo giá xuất kho; giao cho kho hàng gửi bán thì Nợ 157 | Mục 4.1 bước 3, 6 |
| B-6 | Hóa đơn GTGT điện tử: lập từ phần đã giao, gửi qua integration-gateway; gateway lỗi thì hóa đơn ở trạng thái "chờ phát hành", không chặn nghiệp vụ; sự kiện SAL-INV sinh một khoản mở 131 | Mục 4.1 bước 4, 6, 9.4, checklist |
| B-7 | XML hóa đơn có chữ ký số lưu ở kho lưu trữ chống ghi đè đến `retention_until` | Mục 12.2. Q-5 |
| B-8 | Hàng bán bị trả lại, giảm giá: phiếu nhập hàng trả lại và hóa đơn điều chỉnh; SAL-RET | Mục 4.1 bước 6 |
| B-9 | Nhân viên bán hàng không xem giá vốn, không duyệt đơn vượt hạn mức; Trưởng phòng kinh doanh không sửa hóa đơn đã phát hành | Mục 10.2 |
| B-10 | Thu tiền đối trừ vào từng hóa đơn (FIN-RCV chỉ đích danh hóa đơn bán) | Mục 4.1 bước 5, ADR 0035 |
| B-11 | Đơn bán đang dở đầu kỳ: chỉ phần còn lại chưa giao, không sinh bút toán | Mục 11.1 |

| Mã | Nghiệp vụ | Nợ | Có | Ghi chú |
|---|---|---|---|---|
| SAL-DLV | Xuất kho giao hàng | 632 (157 nếu gửi bán) | 155, 156 | Giá xuất kho (Q-1) |
| SAL-INV | Hóa đơn bán | 131 | 511, 33311 | Một khoản mở cho hóa đơn |
| SAL-RET | Hàng bán bị trả lại | 521, 33311 | 131 | Kèm nhập lại kho: Nợ 155, 156 / Có 632 |

Mục 6 ghi 3331; danh mục TT99 có cấp con 33311 (đầu ra) và 33312 (nhập khẩu), và ACC-VAT của GĐ 1 đã dùng 33311. Quy tắc mặc định nên trỏ 33311.

## 7. Yêu cầu chung

| Mã | Yêu cầu | Nguồn |
|---|---|---|
| C-1 | Module nghiệp vụ không ghi sổ cái: ghi chứng từ và một dòng outbox cùng transaction; kế toán hạch toán theo `acc.posting_rule`. Mỗi sự kiện mới có handler, quy tắc mặc định theo TT99 nạp khi khởi tạo tenant; tenant đã có thêm tay | Nguyên tắc 2, ADR 0002, 0003, 0033 |
| C-2 | Sự kiện mang đủ dữ liệu, số tiền đã tính sẵn (quy tắc không có phép tính) | `rules/accounting.md` |
| C-3 | Sự kiện hạch toán lỗi không chặn kho hay bán hàng | Mục 6, 9.4 |
| C-4 | Chứng từ tiền, hàng, sổ sách: người khác người lập duyệt, tách nhiệm `FULL` | Mục 10, ADR 0022 |
| C-5 | Cặp tách nhiệm của GĐ 2: lập đơn mua ↔ xác nhận nhập kho của đơn đó; giữ kho (số lượng) ↔ ghi sổ kế toán (giá trị). `DutyPairs` đang dùng mã dự kiến `purchasing.order:create`, `inventory.stock-move:*`: GĐ 2 phải dùng đúng mã này hoặc sửa `DutyPairs` cùng migration | Mục 10.3, `.claude/CLAUDE.md` |
| C-6 | Thuế suất GTGT đọc từ `plt.legal_param` theo ngày chứng từ, không viết cứng | Nguyên tắc 4, ADR 0006, 0027 |
| C-7 | Tiền VND scale 0; đơn giá, số lượng scale 4; làm tròn qua `Amounts` | `CLAUDE.md` |
| C-8 | Đổi số liệu hiển thị qua `notifyChange`; thông báo chờ duyệt và trạng thái hóa đơn điện tử ≤ 15 giây | Mục 9.7, ADR 0007 |
| C-9 | Nhãn lưu trữ: báo giá, đề nghị mua, RFQ `R5`; đơn mua, đơn bán, phiếu kho, hóa đơn `R10` **[CM]** (đơn mua, đơn bán có phải chứng từ ghi sổ không) | Mục 12.1 |
| C-10 | Đã ghi sổ thì không sửa, không xóa, chỉ đảo; không xóa cứng | Nguyên tắc 5, ADR 0044 |
| C-11 | `sales`, `purchasing`, `inventory` không gọi `AccountingApi` (vòng phụ thuộc) | ADR 0003, "Bẫy" của `CLAUDE.md` |

## 8. Việc chuyển từ GĐ 0 và GĐ 1

- **FIN-RCV đóng hóa đơn bán:** phiếu thu hiện chỉ đích danh `JOURNAL_VOUCHER`; thêm danh sách hóa đơn bán và một dòng quy tắc (ADR 0035). Tương tự phiếu chi đóng hóa đơn mua vào (ADR 0036).
- **Thuế đầu ra cho ACC-VAT:** SAL-INV là nguồn đầu tiên ghi 33311 (ADR 0040).
- **Ngoại tệ trên 131/331:** đang bị từ chối (`MEP-ACC-FX-NOT-SUPPORTED`, ADR 0041); làm hay không ở GĐ 2 là Q-12.
- **FA-ACQ từ đơn mua:** GĐ 1 ghi tăng TSCĐ bằng chứng từ `ASSET_ACQUISITION` của `accounting` (ADR 0038); Q-10.
- **CCDC xuất kho phân bổ nhiều kỳ** (INV-OH qua 242, ADR 0039).
- **Ngừng dùng dữ liệu chủ còn đơn dở hoặc còn tồn** (ADR 0028).
- **Gateway gọi lõi thay mặt một tenant:** điểm chưa chốt của `.claude/CLAUDE.md`, chốt ở tích hợp đầu tiên, tức hóa đơn điện tử (Q-5).
- **Job `@Scheduled` của module nghiệp vụ:** điểm chưa chốt; chạm tới nếu giá xuất kho bình quân cuối kỳ chạy bằng job (Q-1).
- **Hai quyết định đã ghi ở checklist:** hạn mức công nợ (Q-2) và sửa dữ liệu khách hàng đang dùng (Q-7).

## 9. Điểm cần chốt

Mỗi điểm nêu chỗ đặc tả chưa đủ và các hướng. **Ngày 2026-12-22 người dùng chốt cả 20 điểm theo cột "Đề xuất".** Điểm có tác động kiến trúc ghi ở ADR; điểm còn lại thực hiện theo cột "Đề xuất" trong bản thiết kế:

| ADR | Điểm |
|---|---|
| [0046](../../adr/0046-phieu-kho-va-gia-xuat-kho.md) Phiếu kho và giá xuất kho | Q-1, Q-11, Q-13, Q-15, Q-16 |
| [0047](../../adr/0047-han-muc-cong-no-dao-phu-thuoc.md) Hạn mức công nợ đảo phụ thuộc | Q-2, Q-19 |
| [0048](../../adr/0048-hach-toan-mua-ban-hang.md) Hạch toán mua bán | Q-3, Q-4, Q-18 |
| [0049](../../adr/0049-hoa-don-dien-tu-va-cong-tich-hop.md) Hóa đơn điện tử và cổng tích hợp | Q-5 |
| [0050](../../adr/0050-tang-han-muc-cong-no-can-duyet.md) Tăng hạn mức công nợ cần duyệt | Q-7 |
| Không cần ADR (chốt trong thiết kế) | Q-6, Q-8, Q-9, Q-10, Q-12, Q-14, Q-17, Q-20 |

| Mã | Điểm | Đặc tả nói | Các hướng | Đề xuất |
|---|---|---|---|---|
| Q-1 | **Phương pháp giá xuất kho và lúc ghi giá vốn** **[CM]** | Ba phương pháp theo cấu hình (checklist, mục 7 bước 1); SAL-DLV ghi 632 theo giá xuất kho lúc giao (mục 6); thứ tự cuối kỳ tính giá xuất trước rồi mới giá vốn (mục 7) | (a) Chỉ bình quân di động ở MVP: giá biết ngay lúc xuất, SAL-DLV mang giá thật. (b) Bình quân cuối kỳ: SAL-DLV mang giá tạm, cuối kỳ có chứng từ chạy tính giá và bút toán điều chỉnh 632. (c) FIFO: lớp giá `cost_layer`, giá biết ngay lúc xuất. Cấu hình theo tenant hay theo mặt hàng; đổi phương pháp giữa năm | ADR. MVP làm (a) và (c) (giá biết lúc xuất), (b) làm cùng chứng từ chạy kỳ như GĐ 1 khi cần; một phương pháp mỗi tenant, chỉ đổi đầu năm tài chính |
| Q-2 | **Hạn mức công nợ: sales đọc dư nợ** | Kiểm lúc lưu đơn, khóa dòng (mục 4.1, 9.7); sales không gọi `AccountingApi` (ADR 0003) | (a) Đảo phụ thuộc: `SalesApi` khai cổng "dư nợ của khách hàng", `accounting` cài (đọc `acc.open_item`). (b) Sales tự giữ dư nợ (tổng hóa đơn trừ phần đã thu, nhận qua sự kiện). (c) Đưa dư nợ xuống `masterdata`. Dư nợ có cộng đơn đã duyệt chưa giao, đã giao chưa hóa đơn không | ADR. (a), dư nợ = khoản mở 131 + giá trị đơn đã duyệt chưa hóa đơn |
| Q-3 | **Khoản mở của PUR-GR và PUR-INV** **[CM]** | PUR-GR Có 331 theo giá tạm; PUR-INV Nợ 133 / Có 331; chênh lệch điều chỉnh 152 hoặc 632 (mục 6) | (a) Theo mục 6: hai khoản mở 331 (nhận hàng, hóa đơn), hóa đơn khớp và đảo phần tạm. (b) PUR-GR ghi Có 3388 (hàng về chưa có hóa đơn), PUR-INV chuyển sang 331: một khoản mở đúng hóa đơn, hạn trả tính từ ngày hóa đơn | ADR. (b), vì khoản mở và hạn trả phải theo hóa đơn; cần kế toán đối chiếu TT99 |
| Q-4 | **Ghi nhận giá vốn lúc giao hay lúc hóa đơn** **[CM]** | SAL-DLV lúc xuất kho (mục 6) | (a) Lúc giao (theo mục 6): giao trước, hóa đơn sau lệch kỳ thì 632 và 511 khác kỳ. (b) Giao vào 157 nếu chưa hóa đơn | Theo mục 6 (a); giao và hóa đơn lệch tháng ghi vào giới hạn |
| Q-5 | **Hóa đơn điện tử** | Gửi qua gateway, trạng thái "chờ phát hành" khi lỗi (mục 9.4, checklist); gateway giữ chứng thư số | Nhà cung cấp dịch vụ (VNPT, Viettel, MISA, BKAV…); có mã của cơ quan thuế hay không; gateway gọi lõi thay mặt tenant (điểm chưa chốt); lưu XML (mục 12.2) | ADR. MVP: cổng `EInvoiceProvider` ở gateway, một bản giả lập để chạy cổng, một nhà cung cấp thật do người dùng chọn; gateway gọi lõi bằng hàm `SECURITY DEFINER` nhận mã việc |
| Q-6 | **IQC ở GĐ 2 hay GĐ 3** | Checklist GĐ 2 ghi "nhận hàng + IQC"; phân hệ Chất lượng (`qms`) là GĐ 3 (bảng `CLAUDE.md`) | (a) GĐ 2 chỉ có trạng thái "chờ kiểm" của dòng nhận hàng và nút đạt/không đạt; hàng không đạt vào kho `DEFECTIVE`. (b) Làm `qms.inspection` ngay | (a); phiếu kiểm tra đầy đủ để GĐ 3 |
| Q-7 | **Sửa dữ liệu khách hàng đang dùng** | ADR 0028: tên, mã số thuế chỉ sửa khi nháp; hạn mức công nợ có quyền riêng, không duyệt lại | (a) Giữ như hiện tại. (b) Tăng hạn mức phải duyệt (người khác người đề nghị) | ADR nhỏ hoặc cập nhật ADR 0028. (b) cho tăng hạn mức |
| Q-8 | **Thuế suất của mặt hàng** | Thuế suất là tham số pháp lý (mục 3); hóa đơn có thuế từng dòng | Thêm cột "loại thuế GTGT" vào `md.item` (khóa tra `plt.legal_param`); người lập sửa được trên dòng | Thêm cột; thuế suất tra theo ngày chứng từ |
| Q-9 | **Bảng giá ở đâu** | Mục 3: "Tài chính / Bán hàng"; mục 5: `sal.price_list` | (a) `sal.price_list` theo khách hàng hoặc nhóm, ngày hiệu lực. (b) Ở `md` | (a) |
| Q-10 | **FA-ACQ từ đơn mua** | Mục 6 FA-ACQ là sự kiện của mua hàng; GĐ 1 đã có chứng từ ghi tăng ở `accounting` | (a) Giữ chứng từ ghi tăng của GĐ 1, hóa đơn mua TSCĐ tạo sẵn bản nháp chứng từ ghi tăng. (b) Thêm sự kiện FA-ACQ và handler | (b) nếu dùng lại thẻ và công thức GĐ 1 (ADR 0038 đã dự trù); chốt trong thiết kế |
| Q-11 | **ATP có tính hàng đang về không** | "Tồn kho có thể hứa" (mục 4.1) | (a) Tồn − giữ. (b) Cộng đơn mua đã duyệt chưa nhận theo ngày về | (a) ở MVP |
| Q-12 | **Mua bán ngoại tệ** | ADR 0041 để GĐ 2 | (a) MVP chỉ VND. (b) Hóa đơn, công nợ 131/331, thu chi ngoại tệ | (a); ngoại tệ là lát riêng sau cổng MVP |
| Q-13 | **Tồn âm** | Không nói | Cho xuất quá tồn hay không | Không cho (khóa dòng tồn khi xuất) |
| Q-14 | **Phạm vi đối chiếu tồn – sổ cái** | Cổng: 152, 155, 156 | Thêm 153 (CCDC trong kho), 157 (hàng gửi bán) | Thêm 153, 157 |
| Q-15 | **Serial** | Theo dõi serial (mục 3, 5) | Mỗi đơn vị một dòng tồn; nhập, xuất phải liệt kê serial | Làm ở MVP nhưng tối thiểu: một serial một đơn vị, không lịch sử bảo hành |
| Q-16 | **Ai lập phiếu kho** | Kho ghi phiếu; module nghiệp vụ gọi `InventoryApi` | (a) Nhận hàng và giao hàng là chứng từ của `purchasing`/`sales`, duyệt thì gọi `InventoryApi` ghi phiếu kho đã ghi sổ. (b) Thủ kho lập phiếu kho tham chiếu đơn | ADR cùng Q-1. (b): thủ kho xác nhận (tách nhiệm M-5), phiếu kho mang tham chiếu đơn mua/đơn bán |
| Q-17 | **Kiểm kê hai cấp và xử lý chênh lệch** **[CM]** | Duyệt Kế toán trưởng và Giám đốc; 1381/3381 chờ xử lý (mục 6, 10.4) | Kết chuyển sau quyết định xử lý bằng phiếu kế toán hay chứng từ riêng | Phiếu kế toán ở MVP |
| Q-18 | **Chiết khấu** | Chiết khấu trên báo giá, đơn; duyệt khi vượt mức (mục 10.4) | Chiết khấu thương mại trên hóa đơn (giảm giá bán) hay ghi 521 | Trừ thẳng trên dòng hóa đơn ở MVP; chiết khấu sau bán (521) qua hóa đơn điều chỉnh **[CM]** |
| Q-19 | **Mức duyệt đơn bán trong hạn mức** | Chỉ nói đơn vượt hạn mức phải duyệt | Đơn trong hạn mức có cần duyệt không | Mọi đơn qua luồng duyệt; tenant cấu hình luồng một cấp cho đơn trong hạn mức |
| Q-20 | **CRM và đánh giá nhà cung cấp** | Có ở mục 5 | Làm ở GĐ 2 hay sau | Sau cổng MVP |

## 10. Quyền dự kiến

Mã theo `<module>.<chức năng>:<hành động>` (ADR 0020). Danh sách chốt trong thiết kế; ở đây chỉ nêu các quyền mà đặc tả đòi tách riêng:

- `purchasing.order:create|approve`, `inventory.stock-move:*` (đúng mã dự kiến của `DutyPairs`).
- Quyền nhạy cảm mới (mục 10.1): xem giá vốn (trên phiếu kho, báo cáo tồn), xem giá mua (đơn mua, hóa đơn mua vào). Cần cờ `sensitive` và cân nhắc `requires_mfa` (ADR 0023).
- Duyệt kiểm kê là việc của Kế toán trưởng và Giám đốc; Thủ kho chỉ lập.

## 11. Thứ tự gợi ý (để thiết kế chia lát)

1. Kho lõi: phiếu kho, tồn, lô, giá xuất (sau khi chốt Q-1, Q-16). Mua và bán đều đứng trên nó.
2. Mua: đơn mua, nhận hàng, hóa đơn mua vào, PUR-GR, PUR-INV, phiếu chi đóng hóa đơn.
3. Bán: bảng giá, đơn bán (hạn mức, ATP, giữ hàng), giao hàng, SAL-DLV.
4. Hóa đơn điện tử: hóa đơn bán, SAL-INV, gateway, phiếu thu đóng hóa đơn.
5. Hàng trả lại SAL-RET, kiểm kê INV-ADJ, INV-OH, PUR-SVC, FA-ACQ.
6. Số dư đầu kỳ: tồn kho, đơn dở; bộ số liệu cổng và đối chiếu tồn – sổ cái.
