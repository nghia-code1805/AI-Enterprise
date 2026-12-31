# Giao diện · Bản thiết kế C3: kế toán và tiền

- **Trạng thái:** Đã duyệt (2026-12-31): người dùng duyệt cả 24 quyết định `TK-280`…`TK-303` ở mục 10.
- **Đầu vào:** [bản yêu cầu](yeu-cau.md) (mục 5, 6, 8, 9), [thiết kế C2](thiet-ke-c2.md); [GĐ 1](../gd1/README.md), [GĐ 5 lát 2](../gd5/thiet-ke-lat-2.md) (ngân hàng), [đợt bổ sung](../bo-sung/README.md); ADR [0032](../../adr/0032-so-cai-phieu-ke-toan-va-ky-ke-toan.md), [0034](../../adr/0034-cong-no-mo-va-bu-tru.md)–[0037](../../adr/0037-sao-ke-ngan-hang-va-doi-chieu.md), [0061](../../adr/0061-lenh-chuyen-tien.md), [0067](../../adr/0067-dao-chung-tu-hach-toan-theo-su-kien.md)–[0071](../../adr/0071-thue-tndn-va-chuyen-loi-nhuan-dau-nam.md), [0074](../../adr/0074-pham-vi-don-vi-khi-xem-va-ghi-chung-tu.md), [0075](../../adr/0075-in-chung-tu-dung-luc-in-khong-luu.md).
- **Cách đọc:** `LO-…` là chỗ lõi chưa đủ, `TK-…` là quyết định cần duyệt, **[CM]** là điểm cần người trong nghề đối chiếu.

## 1. Phạm vi

| Có | Không (làm ở đợt khác) |
|---|---|
| Quỹ, phiếu thu, phiếu chi mọi loại, sao kê, lệnh chuyển tiền | Hồ sơ lương, bảng lương, đợt chi lương (C5) |
| Công nợ, tuổi nợ, khớp tay, bù trừ | Báo cáo quản trị, dự báo dòng tiền (C6) |
| Phiếu kế toán, sổ cái, hạch toán lỗi, quy tắc hạch toán, hệ thống tài khoản | Lệnh sản xuất, phiếu báo công đoạn (C4) |
| Tài sản cố định, chi phí chờ phân bổ, số dư đầu kỳ | Ký và lưu bản báo cáo, thuyết minh B09, tờ khai thuế |
| Tám chứng từ cuối tháng, khóa kỳ, báo cáo tài chính, sổ kế toán, đối chiếu | Biên bản kiểm quỹ, nối ngân hàng thật |

Bản yêu cầu xếp giá thành vào C4. Thiếu nó thì doanh nghiệp sản xuất không khóa được tháng, nên chứng từ giá thành làm luôn ở đây (TK-281).

## 2. Các lát

| Lát | Phần | Nội dung | Xong khi |
|---|---|---|---|
| **1. Tiền** | 1a | Lõi: phạm vi đơn vị, đóng đúng khoản nợ, chặn trả trùng, phiếu thu ngân hàng, sổ quỹ, quyền, tìm và lọc, bản in | Test lõi qua |
| | 1b | Quỹ và sổ quỹ, phiếu thu, phiếu chi, nút in | `npm run verify` qua |
| | 1c | Sao kê, đối chiếu, lệnh chuyển tiền; luồng tự động | Luồng tiền ở mục 9 qua |
| **2. Sổ sách** | 2a | Lõi: phạm vi cả doanh nghiệp, tổng hợp công nợ, bút toán của chứng từ, tìm và lọc | Test lõi qua |
| | 2b | Tài khoản, phiếu kế toán, sổ cái, công nợ, bù trừ, hạch toán lỗi, quy tắc | `npm run verify` qua |
| | 2c | Tài sản, chi phí 242, ghi giảm, số dư đầu kỳ; luồng tự động | Luồng sổ sách ở mục 9 qua |
| **3. Cuối tháng và báo cáo** | 3a | Lõi: danh sách việc của tháng | Test lõi qua |
| | 3b | Trang việc cuối tháng, tám chứng từ chạy tháng, khóa và mở lại kỳ | `npm run verify` qua |
| | 3c | Báo cáo tài chính, sổ kế toán, đối chiếu; luồng tự động | Mục 9 qua hết |

Mỗi phần một commit.

## 3. Chỗ lõi chưa đủ

### 3.1 Làm người dùng kẹt hoặc sai số liệu

| Mã | Hiện trạng | Hậu quả |
|---|---|---|
| **LO-44** | Phiếu thu chỉ đóng được hóa đơn bán và phiếu kế toán; phiếu chi chỉ đóng được hóa đơn mua và phiếu kế toán. **Nợ đầu kỳ**, chứng từ ghi tăng tài sản và ghi nhận 242 thì không. Mọi hóa đơn đầu kỳ lại dùng chung một id chứng từ | Tháng đầu dùng phần mềm gần như chỉ thu, trả nợ cũ: tiền vào thành khoản ứng trước, kế toán phải khớp tay từng khoản |
| **LO-45** | Phiếu thu, phiếu chi **không so với số còn nợ** | Hai phiếu chi cùng trả một hóa đơn đều duyệt được. Phiếu thứ hai lặng lẽ thành tiền trả trước: trả tiền hai lần |
| **LO-46** | Thu, chi, quỹ, sao kê và mọi chứng từ kế toán chưa kiểm đơn vị, cả khi xem lẫn khi ghi | Thủ quỹ chi nhánh A lập phiếu thu vào quỹ chi nhánh B; người có quyền kế toán ở một chi nhánh khóa được kỳ của cả doanh nghiệp |
| **LO-47** | Tài khoản nhận vừa đổi trong 7 ngày thì phiếu chi cần thêm một người duyệt. Vai trò mẫu chỉ có Kế toán trưởng duyệt được phiếu chi | Doanh nghiệp có một kế toán trưởng: phiếu chi đó đứng mãi |
| **LO-48** | Chỉ Thủ quỹ lập được phiếu thu, kể cả tiền về tài khoản ngân hàng | Kế toán đối chiếu sao kê thấy khách chuyển khoản mà không lập được phiếu; thủ quỹ thì không xem được sao kê |
| **LO-49** | Muốn biết kỳ còn vướng gì phải bấm khóa rồi đọc lỗi. Quên khấu hao, phân bổ, khấu trừ thuế hay đánh giá lại ngoại tệ thì **không báo gì**, kể cả khi tháng chưa hết | Khóa xong mới biết thiếu, phải mở lại kỳ |

### 3.2 Vai trò mẫu thiếu quyền (LO-50)

| Vai trò mẫu | Thêm | Nếu thiếu |
|---|---|---|
| Thủ quỹ | Xem khách hàng, nhà cung cấp, cơ cấu tổ chức | Mở được form phiếu thu nhưng không chọn được khách hàng |
| Kế toán viên | Lập phiếu thu ngân hàng (mã mới); xem tham số pháp lý | LO-48; không thấy căn cứ của thuế suất gợi ý |
| Kế toán trưởng | Xem tham số pháp lý | Như trên |
| Giám đốc | Xem và **duyệt** phiếu chi; xem quỹ, phiếu thu, công nợ; xem và xuất báo cáo tài chính | LO-47; mô tả vai trò là "xem toàn bộ báo cáo" mà không mở được bảng cân đối kế toán |

### 3.3 Thiếu cho màn hình

| Mã | Đang thiếu | Bổ sung |
|---|---|---|
| LO-51 | Phiếu thu, phiếu chi, phiếu kế toán, bù trừ, tài sản, thẻ 242 không tìm theo chữ, không lọc theo đối tác, quỹ, loại, đơn vị. Danh sách phiếu kế toán không có số tiền | Thêm `q`, các bộ lọc và số tiền |
| LO-52 | Quỹ không cho biết còn bao nhiêu tiền | Số dư và sổ quỹ lấy từ sổ cái |
| LO-53 | Lập phiếu thu, phiếu chi phải tự biết hóa đơn nào còn nợ. Thủ quỹ không xem được công nợ | Danh sách khoản còn nợ của một đối tác, ngay trong phân hệ tiền |
| LO-54 | Công nợ chỉ có từng khoản, không có tổng theo đối tác, không có tuổi nợ | Bảng tổng hợp theo đối tác |
| LO-55 | Từ một chứng từ không xem được bút toán của nó | Lọc sổ cái theo chứng từ nguồn và tài khoản |
| LO-56 | Danh sách hạch toán lỗi chỉ có mã lỗi, không có lý do | Trả kèm lý do |
| LO-57 | Chưa in được phiếu thu, phiếu chi | Mục 7 |
| LO-58 | Dòng phiếu đóng nợ đầu kỳ chỉ có id: người duyệt không biết đang đóng hóa đơn nào (tìm ra ở 1b) | Dòng kèm loại, số, ngày của chứng từ gốc (`openItem`) |
| LO-59 | Hỏi số bảo hiểm, thuế còn phải nộp bằng đơn vị của một quỹ chi nhánh thì ra 0 (tìm ra ở 1b) | Tra pháp nhân chứa đơn vị đó |
| LO-60 | Lệnh chuyển tiền không cho biết người đang xem có xuất, hủy, ghi "chưa trả" được không và vì sao: bấm rồi mới bị từ chối (tìm ra ở 1c) | Trả kèm lý do của từng việc: `exportBlockedReason`, `cancelBlockedReason`, `failBlockedReason` |
| LO-61 | Dòng sao kê đã khớp chỉ có id của chứng từ (tìm ra ở 1c) | Kèm số chứng từ (`matchedDocNo`) |
| LO-62 | Vai trò kế toán giao ở một chi nhánh thì phần quyền trên số liệu cả doanh nghiệp không có hiệu lực mà người quản trị không biết (tìm ra ở 2a) | Lần giao hiện số quyền không dùng được; danh mục quyền có nhãn "Chỉ giao toàn doanh nghiệp" |
| LO-63 | Phiếu kế toán chọn được lệnh sản xuất cho dòng 154, 621, 622, 627 nhưng danh sách lệnh không tìm theo chữ, và vai trò mẫu Kế toán viên không xem được lệnh (tìm ra ở 2b) | Thêm `q` cho `GET /api/production-orders`; vai trò mẫu có `manufacturing.order:read` |
| LO-64 | Dòng của chứng từ bù trừ và của lần khớp công nợ chỉ có id của khoản: người duyệt không biết đang bù trừ hóa đơn nào (tìm ra ở 2b) | Dòng kèm loại, số, ngày, hạn của chứng từ gốc (`openItem`) |
| LO-65 | Lý do hạch toán lỗi có chỗ nêu id của chứng từ, không nêu lỗi nằm ở dòng nào (tìm ra ở 2b) | Câu lỗi nêu số dòng, không nêu id |
| LO-66 | Dòng của chứng từ ghi giảm chỉ có id của thẻ: người duyệt không biết đang ghi giảm tài sản nào (tìm ra ở 2c) | Tra tên dùng chung có thêm hai loại `FIXED_ASSET`, `DEFERRED_EXPENSE` |
| LO-67 | Thẻ 242 sinh từ phiếu xuất dùng chung không cho biết phiếu nào (tìm ra ở 2c) | `GET /api/deferred-expenses` trả thêm `sourceDocType`, `sourceDocId` |
| LO-68 | Mẫu tệp nhập tài sản đầu kỳ ghi ví dụ tài khoản `2112`, số hiệu không có trong danh mục TT99, làm theo mẫu là bị từ chối (tìm ra ở 2c) | Ví dụ đổi thành `211` |

## 4. Luật mới ở lõi

### 4.1 Đóng đúng khoản nợ, không trả trùng (1a)

- Phiếu thu, phiếu chi chọn được **từng khoản đang mở** của đối tác: hóa đơn, nợ đầu kỳ, ghi tăng tài sản, ghi nhận 242, phiếu kế toán. Trả tiền khách hàng từ số dư đầu kỳ cũng chọn đúng khoản.
- `GET /api/receipts/open-debts?customerId=` và `GET /api/payments/open-debts?supplierId=`: số chứng từ, ngày, hạn, còn nợ, **phần phiếu khác đang giữ**, còn lại.
- Mỗi dòng không được vượt phần còn lại, xét dưới khóa lúc trình và mỗi lần duyệt. Tiền thừa để ở phần trả trước, do người lập thấy và chấp nhận.
- Chứng từ được chọn chưa vào sổ thì chỉ cảnh báo, vì hai chứng từ có thể vào sổ theo thứ tự bất kỳ.

### 4.2 Phiếu thu ngân hàng (1a)

Quyền mới `finance.bank-receipt:create`: lập, sửa, trình, đảo phiếu thu vào quỹ **ngân hàng**. `finance.receipt:create` giữ nguyên cho mọi quỹ. Cặp tách nhiệm "giữ quỹ tiền mặt và lập đề nghị chi" không đổi, vì quyền mới không đụng tới tiền mặt.

### 4.3 Phạm vi đơn vị (1a, 2a)

| Nhóm | Luật |
|---|---|
| Quỹ, phiếu thu, phiếu chi, sao kê, lệnh chuyển tiền | Theo đơn vị của quỹ, như ADR 0074 |
| Phiếu kế toán, bù trừ, tài sản, chi phí 242, ghi giảm | Theo đơn vị của chứng từ, như ADR 0074 |
| Tám chứng từ chạy tháng, số dư đầu kỳ, kỳ kế toán, sổ cái, công nợ, quy tắc, hạch toán lỗi, sổ và báo cáo tài chính, đối chiếu | Quyền phải giao ở **toàn doanh nghiệp**, vì số liệu tính trên cả doanh nghiệp |

Danh sách loại chứng từ chưa áp phạm vi còn 8, đều của C4 và C5.

### 4.4 Danh sách việc của tháng (3a)

`GET /api/fiscal-periods/{id}/checklist` trả các việc theo thứ tự ở mục 6.1. Mỗi việc có tình trạng, một câu giải thích, các chứng từ liên quan, và cho biết có **chặn** khóa kỳ hay chỉ **nhắc**. Phần chặn dùng đúng các phép kiểm lúc khóa, nên trang này và nút Khóa không thể nói khác nhau.

Phần nhắc là mới, không chặn: tài sản, thẻ 242 đến hạn mà chưa chạy; còn thuế đầu vào và đầu ra chưa khấu trừ; còn số dư ngoại tệ chưa đánh giá lại; cuối quý chưa có chứng từ thuế thu nhập doanh nghiệp; đơn vị chưa có bảng lương; tháng chưa kết thúc.

## 5. Màn hình tiền và sổ sách

### 5.1 Tiền (lát 1)

| Đường dẫn | Màn hình | Vai trò mẫu |
|---|---|---|
| `/finance/cash-accounts` | Quỹ: số dư, sổ quỹ, mẫu cột sao kê, mẫu tệp chuyển tiền | Kế toán viên; thủ quỹ xem |
| `/finance/receipts` | Phiếu thu | Thủ quỹ, kế toán viên lập; kế toán trưởng duyệt |
| `/finance/payments` | Phiếu chi | Kế toán viên lập; kế toán trưởng, Giám đốc duyệt |
| `/finance/bank-statements` | Sao kê và đối chiếu | Kế toán viên |
| `/finance/transfer-orders` | Lệnh chuyển tiền | Kế toán viên |

- **Phiếu thu, phiếu chi:** chọn đối tác là hiện các khoản còn nợ, xếp theo hạn. Tích khoản nào thì số tiền điền sẵn. Phần thừa hiện rõ: "10.000.000 đồng là tiền trả trước".
- **Phiếu chi có bảy loại** trên một trang; chọn loại trước, form đổi theo loại. Loại lương và tạm ứng chọn từ khoản nhân sự đã duyệt, chỉ thấy số tổng.
- **Tài khoản nhận vừa đổi trong 7 ngày** thì báo ngay trên phiếu: "Cần thêm một người duyệt".
- **Chi quá số dư quỹ** thì cảnh báo, không chặn, vì sổ có thể ghi chậm hơn tiền thật.
- **Quỹ:** hai quỹ dùng chung một tài khoản sổ cái thì ghi rõ "số dư chung với quỹ …".

**Sao kê** chia hai cột:

```text
Sao kê VCB-12/2026     Khớp 41/45     [Tự khớp]
Giao dịch chưa khớp                     │ Phiếu có thể khớp
05/12  +110.000.000  CK CTY CO KHI A    │ PT-2026-000088  110.000.000  [Khớp]
05/12       −22.000  PHI CK             │ Không có phiếu nào
                                        │ [Lập phiếu kế toán]  [Bỏ qua]
06/12   +55.000.000  TT HD 125          │ [Lập phiếu thu]
```

- Tiền vào chưa có phiếu: "Lập phiếu thu" điền sẵn quỹ, ngày, số tiền, số tham chiếu. Phiếu được duyệt rồi quay lại khớp.
- Phí, lãi ngân hàng: lập phiếu kế toán điền sẵn, rồi bỏ qua dòng sao kê kèm lý do. Nút lập phiếu kế toán nối ở lát 2, khi có màn hình phiếu kế toán; ở 1c trang chỉ nhắc và cho bỏ qua.
- Sao kê chỉ nạp từ tệp hoặc lấy từ ngân hàng, không có form gõ tay từng dòng.
- **Lệnh chuyển tiền:** gom phiếu chi đã duyệt, xuất tệp (hai lớp), đánh dấu phiếu ngân hàng không trả được. Người đã duyệt phiếu trong lệnh thì nút Xuất bị khóa kèm lý do.

### 5.2 Sổ sách (lát 2)

| Đường dẫn | Màn hình | Vai trò mẫu |
|---|---|---|
| `/accounting/journal-vouchers` | Phiếu kế toán | Kế toán viên lập; kế toán trưởng duyệt |
| `/accounting/open-items` | Công nợ: theo đối tác, từng khoản, khớp tay | Kế toán |
| `/accounting/nettings` | Bù trừ công nợ | Như phiếu kế toán |
| `/accounting/posting-events` | Hạch toán lỗi | Kế toán viên chạy lại; kế toán trưởng bỏ qua |
| `/accounting/fixed-assets` | Thẻ tài sản, ghi tăng, ghi giảm | Như phiếu kế toán |
| `/accounting/deferred-expenses` | Chi phí chờ phân bổ | Như phiếu kế toán |
| `/accounting/entries` | Sổ cái | Kế toán, Giám đốc xem |
| `/accounting/accounts`, `/accounting/posting-rules` | Hệ thống tài khoản, quy tắc hạch toán | Kế toán trưởng |
| `/accounting/opening-balance` | Số dư đầu kỳ | Kế toán viên lập; kế toán trưởng duyệt |

- **Phiếu kế toán** hiện tổng Nợ, tổng Có và số lệch khi đang gõ. Tài khoản 131, 331 thì hiện ô đối tượng; 621 thì hiện ô lệnh.
- **Công nợ theo đối tác:** tổng, chưa đến hạn, quá hạn 1–30, 31–60, 61–90, trên 90 ngày, không có hạn, và tiền trả trước ở cột riêng. Tính tới hôm nay; muốn xem ngày cũ thì mở sổ S31.
- **Khớp tay:** hai cột Nợ và Có, chỉ khớp được khi hai bên bằng nhau.
- **Hạch toán lỗi:** mỗi dòng nêu chứng từ, lý do và chỗ sửa ("Kỳ 11/2026 đã khóa", "Thiếu quy tắc SAL-INV" kèm liên kết). Sửa xong bấm "Chạy lại". Bỏ qua cần lý do và hai lớp.
- **Số dư đầu kỳ:** năm phần, mỗi phần có số dòng, nút nhập tệp và kết quả đối chiếu.
- **Bút toán của chứng từ:** mọi trang chứng từ tiền, kế toán, và cả hóa đơn, phiếu kho của C2, có khối "Bút toán" cho người xem được sổ cái.

## 6. Cuối tháng và báo cáo (lát 3)

### 6.1 Việc cuối tháng: `/accounting/month-end`

```text
Tháng 12/2026     đang mở            [Khóa kỳ]  còn 2 việc chặn
 1 ✔ Chứng từ trong tháng     đã ghi sổ hết
 2 ✖ Hạch toán lỗi            1 sự kiện lỗi: SAL-DLV của PXK-2026-000412       [Xem]
 3 ✔ Khấu hao                 KH-2026-000012 · 14.200.000
 4 ! Phân bổ chi phí          3 thẻ đến hạn, chưa chạy                         [Lập]
 5 – Lương                    chưa có bảng lương
 6 – Giá thành                tháng này không có sản xuất
 7 ✔ Đánh giá lại ngoại tệ    không có số dư ngoại tệ
 8 … Khấu trừ thuế GTGT       chờ kế toán trưởng duyệt                         [Mở]
 9 ! Thuế TNDN quý 4          chưa lập                                         [Lập]
10 ✖ Kết chuyển               chờ các việc trên                                [Lập]
```

- Tháng 1 có thêm việc "Chuyển lợi nhuận năm trước".
- Tình trạng luôn có chữ, không chỉ có dấu và màu. "Chặn" và "nhắc" viết khác nhau.
- **"Lập" mở bản nháp đã tính sẵn**, xem số rồi mới gửi duyệt. Không có nút chạy tất cả, vì việc sau cần việc trước ghi sổ xong.
- Số liệu đổi sau khi lập thì có nút "Tính lại", và tô những dòng vừa đổi.
- **Khóa kỳ** hỏi lại, liệt kê các việc còn nhắc; cần hai lớp. **Mở lại** cần lý do và hai lớp.
- Hai chứng từ có phần nhập tay: **giá thành** (phần vượt mức, dở dang kiểm kê, tiêu thức chia) và **thuế thu nhập doanh nghiệp** (điều chỉnh, lỗ các năm, thuế suất). Bảng theo dõi thuế cả năm nằm cùng trang thuế.

### 6.2 Báo cáo, sổ, đối chiếu

| Đường dẫn | Màn hình |
|---|---|
| `/accounting/statements` | B01, B02, B03: chọn tháng, quý hoặc năm; xuất PDF, Excel |
| `/accounting/books` | Bảy sổ theo mẫu Thông tư 99; xuất PDF, Excel |
| `/accounting/reconciliation` | Tồn kho với sổ cái, lương với sổ cái, chứng từ bị đổi ngoài hệ thống |

- Báo cáo có dòng "Số liệu chưa chốt" khi còn kỳ chưa khóa.
- Mỗi cảnh báo của báo cáo là một câu, bấm vào thì mở đúng các bút toán liên quan.
- Dòng sổ bấm vào số chứng từ là mở chứng từ.

## 7. Bản in

| Chứng từ | Ghi chú |
|---|---|
| Phiếu thu, phiếu chi **[CM]** | Theo bố cục 01-TT và 02-TT, có số tiền bằng chữ. Chỉ quỹ tiền mặt |

Theo ADR 0075: dựng lúc in, không lưu, bản chưa duyệt có dòng báo nháp. Phiếu chi lương chỉ in số tổng. Tôi chưa đọc được bản gốc hai mẫu này nên kế toán cần đối chiếu trước khi dùng thật.

## 8. Dùng lại

Khung chứng từ, bảng dòng, bộ lọc trên địa chỉ trang, chứng từ liên quan, hỏi hai lớp, thay đổi chưa lưu, nút in, trang nhập tệp đều có từ C1, C2. Thêm mới: bảng chọn khoản nợ, bảng hai cột đối chiếu, khung chứng từ chạy tháng (tám loại dùng chung), khối bút toán, bảng báo cáo theo chỉ tiêu.

Khối chứng từ liên quan ở hóa đơn mua, hóa đơn bán nối thêm phiếu thu, phiếu chi. Hai mục **Tài chính** và **Kế toán** ở menu đủ trang.

## 9. Kiểm tra

**Lõi:**

- Nợ đầu kỳ: khách có ba hóa đơn cũ, phiếu thu đóng đúng hóa đơn thứ hai; đảo phiếu thu thì đúng hóa đơn đó mở lại.
- Hai phiếu chi cùng một hóa đơn, duyệt cùng lúc: chỉ một phiếu qua.
- Phiếu thu ngân hàng: kế toán viên lập được, lập vào quỹ tiền mặt thì bị từ chối.
- Phạm vi: hai chi nhánh cho quỹ, thu, chi, sao kê, lệnh chuyển tiền; quyền giao ở một chi nhánh thì không chạy được chứng từ cuối tháng, không khóa được kỳ.
- Danh sách việc: với mỗi phép kiểm của nút Khóa, tạo một trường hợp vướng; danh sách và nút Khóa phải trả lời giống nhau.
- `Gd1` (`FinancialStatementIT`), `Gd2GateIT`, `Gd3GateIT`, `Gd4GateIT`, `BoSungGateIT` giữ nguyên số.

**Luồng tự động trên trình duyệt**, vai trò mẫu thật:

| Luồng | Các bước |
|---|---|
| **Tiền** (lát 1) | Thủ quỹ thu tiền mặt đóng một phần hóa đơn đầu kỳ → kế toán trưởng duyệt → kế toán chi nhà cung cấp có tài khoản vừa đổi → kế toán trưởng rồi Giám đốc duyệt → lệnh chuyển tiền, xuất tệp → nạp sao kê, tự khớp, lập phiếu thu từ một dòng, bỏ qua dòng phí → sao kê khớp hết |
| **Sổ sách** (lát 2) | Nhập số dư đầu kỳ → ghi tăng tài sản → phiếu kế toán → một sự kiện lỗi vì thiếu quy tắc, sửa rồi chạy lại → khớp tay → bù trừ → ghi giảm tài sản |
| **Cuối tháng** (lát 3) | Một tháng có đủ khấu hao, phân bổ, ngoại tệ, thuế GTGT, thuế thu nhập doanh nghiệp, kết chuyển → khóa kỳ → mở lại kèm lý do → khóa lại |
| **Báo cáo** (lát 3) | Ba mươi bút toán quý 1/2027 của [GĐ 1](../gd1/data/README.md) → kết chuyển, khóa ba tháng trên màn hình → B01, B02, B03 khớp từng chỉ tiêu |

Luồng cuối tháng dùng số tính tay, viết vào `docs/phases/giao-dien/data/` trước khi code 3b. Giá thành và lương **chưa có** trong luồng trình duyệt của đợt này, vì màn hình lệnh sản xuất và bảng lương tới C4, C5 mới có. Hai việc đó vẫn được test ở lõi và test giao diện.

## 10. Quyết định đã duyệt

### 10.1 Cách chia việc

| Mã | Quyết định | Vì sao |
|---|---|---|
| TK-280 | Chia C3 ba lát: tiền, sổ sách, cuối tháng và báo cáo | Lát nào xong là dùng được một phần việc trọn vẹn |
| TK-281 | Đưa chứng từ giá thành từ C4 vào C3 | Doanh nghiệp sản xuất không khóa được tháng nếu thiếu nó |
| TK-282 | Phiếu chi lương, bảo hiểm, thuế thu nhập cá nhân làm ở C3; bảng lương và đợt chi ở C5 | Kế toán là người lập các phiếu này |

### 10.2 Đổi luật ở lõi

| Mã | Quyết định | Vì sao |
|---|---|---|
| **TK-283** | Phiếu thu, phiếu chi đóng được từng khoản đang mở, gồm nợ đầu kỳ, ghi tăng tài sản, ghi nhận 242 | Tháng đầu sử dụng toàn là nợ cũ |
| **TK-284** | **Chặn** dòng vượt số còn nợ, tính cả phần phiếu khác đang giữ. Tiền thừa phải nằm ở phần trả trước | Chống trả hai lần một hóa đơn |
| **TK-285** | Thêm quyền lập phiếu thu ngân hàng cho kế toán viên; tiền mặt vẫn chỉ thủ quỹ | Người đối chiếu sao kê cần lập được phiếu. Không ai vừa giữ tiền mặt vừa lập đề nghị chi |
| **TK-286** | Giám đốc xem và **duyệt được phiếu chi**. Không tạo luồng duyệt mẫu cho phiếu chi | Có người thứ hai duyệt khi tài khoản nhận vừa đổi. Mọi phiếu chi chờ duyệt cũng hiện ở hàng chờ của Giám đốc; muốn chia theo số tiền thì đặt luồng ở trang Luồng duyệt |
| **TK-287** | Số liệu tính trên cả doanh nghiệp (mục 4.3) đòi quyền ở toàn doanh nghiệp | Kế toán một chi nhánh không được khóa kỳ của cả công ty |
| TK-288 | Quỹ, thu, chi, sao kê, lệnh chuyển tiền lọc theo đơn vị của quỹ | Theo ADR 0074 |
| TK-289 | Thêm quyền cho bốn vai trò mẫu (mục 3.2) | Không thêm thì có nút mà không dùng được |

### 10.3 Tiền

| Mã | Quyết định | Vì sao |
|---|---|---|
| TK-290 | Chọn đối tác là hiện các khoản còn nợ; không gõ số hóa đơn | Không gõ nhầm |
| TK-291 | Chi quá số dư quỹ chỉ cảnh báo | Sổ có thể ghi chậm hơn tiền thật |
| TK-292 | Số dư và sổ quỹ lấy từ sổ cái; thủ quỹ chỉ thấy tài khoản của quỹ mình xem được | Một nguồn số liệu, không mở cả sổ cái cho thủ quỹ |
| TK-293 **[CM]** | Phí, lãi ngân hàng: phiếu kế toán, rồi bỏ qua dòng sao kê kèm lý do | Lõi đang làm vậy. Kế toán cho biết có cần khớp dòng sao kê với phiếu kế toán không |
| TK-294 **[CM]** | Không theo dõi "đã đưa tiền mặt hay chưa": phiếu chi duyệt xong là ghi sổ | Thêm bước này là đổi thời điểm ghi sổ. Kế toán, thủ quỹ cho ý kiến |
| TK-295 **[CM]** | Phiếu thu, phiếu chi in theo 01-TT, 02-TT, chỉ cho quỹ tiền mặt | Chuyển khoản đã có chứng từ của ngân hàng |

### 10.4 Sổ sách

| Mã | Quyết định | Vì sao |
|---|---|---|
| TK-296 **[CM]** | Tuổi nợ chia 1–30, 31–60, 61–90, trên 90 ngày; tiền trả trước ở cột riêng, không trừ vào nợ | Trừ đi thì che mất khoản quá hạn |
| TK-297 | Hạch toán lỗi phải nói bằng câu và chỉ chỗ sửa | Mã lỗi không giúp kế toán biết làm gì |
| TK-298 | Mọi chứng từ có khối "Bút toán" cho người xem được sổ cái | Kiểm tra định khoản mà không phải đi tìm |

### 10.5 Cuối tháng và báo cáo

| Mã | Quyết định | Vì sao |
|---|---|---|
| TK-299 **[CM]** | Thứ tự việc cuối tháng như mục 6.1 | Việc sau dùng số của việc trước. Kế toán đối chiếu với cách làm thực tế |
| **TK-300** **[CM]** | Quên khấu hao, phân bổ, thuế, đánh giá lại thì **nhắc, không chặn** khóa kỳ | Có tháng cố ý không làm; lần chạy sau tự bù khấu hao và phân bổ. Muốn chặt hơn thì đổi thành chặn |
| TK-301 | Từng chứng từ lập nháp, xem số rồi gửi duyệt; không có nút chạy tất cả | Mỗi chứng từ là một bút toán có người chịu trách nhiệm |
| TK-302 | Khóa kỳ khi tháng chưa hết thì nhắc, không chặn | Bút toán ngày còn lại của tháng sẽ bị từ chối, nên phải nói trước |
| TK-303 | Báo cáo tính lúc xem, chưa ký và chưa lưu bản; ghi rõ khi số liệu chưa chốt | Ký, lưu bản báo cáo là việc riêng ở [danh sách việc tồn](../viec-ton.md) |

## 11. Ảnh hưởng khi nâng cấp

- **Doanh nghiệp đã có phải sửa tay hai quy tắc hạch toán FIN-RCV và FIN-PAY** (thêm dòng cho khoản đang mở, có hiệu lực từ ngày nâng cấp). Chưa sửa mà phiếu có chọn loại khoản mới thì sự kiện vào hàng đợi lỗi; sửa xong chạy lại được.
- Phải giao tay các quyền ở mục 3.2, và giao lại ở toàn doanh nghiệp cho kế toán đang được giao theo chi nhánh, nếu không họ mất trang sổ và báo cáo.
- Phiếu chi đang chờ duyệt mà vượt số còn nợ sẽ bị từ chối lúc duyệt. Báo trước cho doanh nghiệp đang dùng.
- Không có loại sự kiện mới. Nội dung hai sự kiện thu, chi thêm một trường, nên bản phát hành phần 1a vẫn dừng core-worker cũ trước.
- Sửa cùng code: ADR 0032, 0034, 0035, 0036, 0074, 0075 (mục "Cập nhật"), `docs/ops/trien-khai.md`, `docs/thuat-ngu.md`, đặc tả nếu bảng hoặc vai trò mẫu có nêu.

## 12. Cần từ bạn trước khi làm

- **Kế toán** xem các điểm [CM]: TK-293, 294, 295, 296, 299, 300. Bản yêu cầu cũng khuyên trả lời các điểm [CM] cũ của kế toán trước đợt này (nhóm A của [danh sách việc tồn](../viec-ton.md)). Chưa có câu trả lời thì tôi làm theo đề xuất; sửa sau chủ yếu là sửa màn hình, trừ TK-294 đụng tới thời điểm ghi sổ.
- **Giấy phép PrimeUI:** vẫn cần xác nhận, như đã nêu ở C2.
