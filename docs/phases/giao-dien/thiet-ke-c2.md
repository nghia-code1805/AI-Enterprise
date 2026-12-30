# Giao diện · Bản thiết kế C2: mua, bán, kho

- **Trạng thái:** Đã duyệt (2026-12-30): người dùng duyệt cả 22 quyết định `TK-258`…`TK-279` ở mục 10.
- **Đầu vào:** [bản yêu cầu](yeu-cau.md) (mục 5, 8, 9), thiết kế [C1 lát 1](thiet-ke-c1-lat-1.md), [lát 2](thiet-ke-c1-lat-2.md), [lát 3](thiet-ke-c1-lat-3.md); [thiết kế GĐ 2](../gd2/thiet-ke.md), [GĐ 5 lát 5](../gd5/thiet-ke-lat-5.md) (kho nâng cao); ADR [0022](../../adr/0022-tach-nhiem-nguoi-duyet-da-sua-hoac-trinh.md), [0046](../../adr/0046-phieu-kho-va-gia-xuat-kho.md), [0049](../../adr/0049-hoa-don-dien-tu-va-cong-tich-hop.md), [0068](../../adr/0068-hang-tra-nha-cung-cap-va-chi-phi-mua-hang.md), [0069](../../adr/0069-huy-thay-the-hoa-don-ban-va-tra-tien-khach.md), [0074](../../adr/0074-pham-vi-don-vi-khi-xem-va-ghi-chung-tu.md).
- **Cách đọc:** `LO-…` là chỗ lõi chưa đủ, `TK-…` là quyết định cần duyệt, **[CM]** là điểm cần người trong nghề đối chiếu.

## 1. Phạm vi

| Có | Không (làm ở đợt khác) |
|---|---|
| Đề nghị mua, yêu cầu báo giá, đơn mua, nhập kho, hóa đơn mua, trả hàng, giảm công nợ | Phiếu chi cho nhà cung cấp, phiếu thu của khách (C3) |
| Bảng giá, báo giá, giao hàng, hóa đơn bán và phát hành, thay thế, hủy, hàng trả lại | Công nợ, đối chiếu tồn kho với sổ cái (C3) |
| Phiếu kho, tồn kho, chuyển kho, xuất dùng chung, kiểm kê, chuyển ô, tem, quét mã | Phiếu kho của lệnh sản xuất và phiếu bảo trì, phiếu kiểm tra chất lượng (C4) |
| In năm loại chứng từ; dán dòng hàng từ Excel | In phiếu thu, phiếu chi (C3), lệnh sản xuất (C4) |
| Phương pháp tính giá kho; danh sách việc gửi hệ thống ngoài | Đính kèm tệp (Q-20) |

Đơn bán đã có từ C1; đợt này chỉ thêm tiến độ giao hàng, chứng từ liên quan và nút lập phiếu xuất.

## 2. Các lát

| Lát | Phần | Nội dung | Xong khi |
|---|---|---|---|
| **1. Mua và nhập kho** | 1a | Lõi: phạm vi đơn vị, luật trả về, việc của kho, quyền, tìm và lọc cho mua và kho | Test lõi qua |
| | 1b | Phiếu kho (nhập, xuất, chuyển), việc của kho, tồn kho | `npm run verify` qua |
| | 1c | Đề nghị mua, yêu cầu báo giá, đơn mua | `npm run verify` qua |
| | 1d | Hóa đơn mua ba loại, trả hàng, giảm công nợ; luồng tự động | Luồng mua ở mục 9 qua |
| **2. Bán và xuất kho** | 2a | Lõi: phạm vi, tìm, lọc, chờ lập hóa đơn cho hóa đơn bán và hàng trả lại | Test lõi qua |
| | 2b | Bảng giá, báo giá, giao hàng từ đơn bán | `npm run verify` qua |
| | 2c | Hóa đơn bán, phát hành, thay thế, hủy, thu nhập khác; hàng trả lại; luồng tự động | Luồng bán ở mục 9 qua |
| **3. Kho nội bộ, in, dán, quét** | 3a | Lõi: in PDF, tra mặt hàng theo mã | Test lõi qua |
| | 3b | Chuyển kho, xuất dùng chung, kiểm kê, chuyển ô, cấu hình kho, cảnh báo, tem | `npm run verify` qua |
| | 3c | Quét mã, dán từ Excel, nút in; luồng tự động | Mục 9 qua hết |

Mỗi phần một commit.

## 3. Chỗ lõi chưa đủ

### 3.1 Làm người dùng kẹt hoặc sai số liệu

| Mã | Hiện trạng | Hậu quả |
|---|---|---|
| **LO-22** | Mua hàng, hóa đơn bán, hàng trả lại **chưa kiểm đơn vị** cả khi xem lẫn khi ghi. Phiếu kho, kiểm kê mới kiểm khi ghi | Nhân viên chi nhánh A lập được đơn mua cho chi nhánh B; thủ kho A xem được phiếu của kho B |
| **LO-23** | Ai đã **trả về** một chứng từ thì không duyệt được chứng từ đó nữa, kể cả sau khi người lập đã sửa | Kho chỉ có một thủ kho: trả phiếu về để sửa số lượng xong là không ai xác nhận được, trừ Giám đốc |
| **LO-24** | Lập phiếu kho phải có quyền ở **đơn vị của kho** | Chi nhánh bán hàng lấy hàng từ kho tổng thì không tự lập được phiếu xuất |
| **LO-25** | Không có danh sách "đơn nào đang chờ nhận, chờ giao". Thủ kho cũng không có quyền xem đơn bán | Thủ kho chờ người khác báo miệng |
| **LO-26** | Người kiểm kê không thấy giá vốn, nên cũng không thấy đơn giá **chính mình vừa nhập** cho hàng thừa. Lần lưu sau gửi lên ô trống và **xóa mất đơn giá đó** | Trình thì bị từ chối mà không rõ vì sao |

### 3.2 Vai trò mẫu thiếu quyền (LO-27)

| Vai trò mẫu | Thêm quyền xem | Nếu thiếu |
|---|---|---|
| Trưởng phòng kinh doanh | Đơn vị tính, quy đổi, cơ cấu tổ chức, phiếu kho | Lập được bảng giá nhưng không chọn được đơn vị tính |
| Kế toán viên, Kế toán trưởng | Đơn bán | Duyệt hóa đơn mà không mở được đơn bán gốc |
| Giám đốc | Hóa đơn bán, hàng trả lại | Không xem được hóa đơn của doanh nghiệp mình |
| Thủ kho | Hệ thống tài khoản | Không chọn được tài khoản khi xuất dùng chung |

### 3.3 Thiếu cho màn hình

| Mã | Đang thiếu | Bổ sung |
|---|---|---|
| LO-28 | Các danh sách của mua, kho, hóa đơn không tìm theo chữ, không lọc theo đối tác | Thêm `q`, lọc theo đối tác, đơn vị, loại phiếu |
| LO-29 | Không biết đơn mua đã nhận đủ chưa, đề nghị mua đã thành đơn chưa; không tìm được phiếu kho, hóa đơn **của một đơn** | Trạng thái nhận, giao trên danh sách; lọc theo chứng từ nguồn |
| LO-30 | Muốn xem hàng chờ lập hóa đơn phải biết trước khách hàng hay nhà cung cấp nào. Dòng không kèm đơn giá | Danh sách chờ lập hóa đơn gom theo đối tác; dòng kèm đơn giá và loại thuế của đơn |
| LO-31 | Không có danh sách tài khoản **hạch toán được**; tài khoản của Thông tư 99 và tài khoản chi tiết nằm ở hai API | Một API tìm theo số hiệu, tên, đầu số hiệu. C3 dùng lại |
| LO-32 | Tồn kho xếp theo mã nội bộ, nên thứ tự nhìn như ngẫu nhiên | Xếp theo mã hàng, cùng cách với cảnh báo tồn thấp |
| LO-33 | Phiếu kho ở hàng chờ duyệt không có đối tác, và trống diễn giải khi người lập không ghi chú | Hiện "Nhập mua theo DMH-2026-000012 · Thép Hòa Phát" |
| LO-34 | Chưa in được chứng từ nào | Mục 7.1 |
| LO-35 | Không tra được nhiều mặt hàng theo mã một lần | Tra tối đa 50 mã mỗi lần, để dán từ Excel |
| LO-36 | Hóa đơn phát hành lỗi chỉ có một trạng thái chung; **bị từ chối** và **không gửi được** chỉ khác nhau ở câu chữ | Trả rõ là loại nào, để màn hình biết có được hiện nút Hủy |
| LO-37 | Phát hiện khi làm 1b. Màn hình lập phiếu chưa hỏi được một chứng từ nguồn còn lại những gì. Dòng phiếu không trả hạn dùng, ngày sản xuất; gõ nhầm hạn dùng ở bản nháp thì không sửa lại được. Tồn kho không nêu đơn vị tính và số lô | `GET /api/stock-moves/source-draft` trả phần còn lại, ô nên cất và các phiếu đang dở; dòng phiếu trả hai ngày của lô; ngày của lô sửa được khi chỉ bản nháp đang lưu dùng lô đó; tồn kho nêu đơn vị cơ sở, số lô, hạn dùng |
| LO-38 | Phát hiện khi làm 1c. Danh sách lần nhận hàng theo một đơn mua gồm cả lần nhận đã bị đảo, không có dấu gì để phân biệt, nên trang đơn mua hiện "Đủ chứng từ" cho hàng không còn trong kho | `GET /api/receipt-lines?purchaseOrderId=` bỏ lần nhận đã đảo |
| LO-39 | Phát hiện khi làm 1d. Dòng hóa đơn mua chỉ có id lần nhận, không dẫn được về đơn mua và phiếu nhập. Kế toán viên không đọc được dung sai giá nên màn hình không báo trước được (TK-272). Không tìm được chứng từ giảm công nợ theo đơn mua | Dòng hóa đơn mua và dòng chia chi phí mua hàng trả thêm đơn mua, phiếu nhập, ngày nhận; `GET /api/purchasing-settings` mở cho người đọc được hóa đơn mua; `GET /api/supplier-credit-notes?purchaseOrderId=` |
| LO-40 | Phát hiện khi làm 2a. Dòng hóa đơn bán chỉ có id lần giao. Hàng trả lại không nói đã về kho bao nhiêu. Báo giá không nói đã thành đơn bán chưa. Danh sách bảng giá bỏ qua trạng thái khi đã chọn khách hàng | Dòng hóa đơn bán trả thêm đơn bán, phiếu xuất, ngày giao; dòng trả lại có số đã về kho; báo giá có đơn bán lập từ nó; bảng giá lọc theo mọi điều kiện cùng lúc |
| LO-41 | Phát hiện khi làm 2c. Lõi ghi sổ xong không báo cho giao diện, nên trang đang mở có thể đứng mãi ở "Đã duyệt". Có ở sáu loại: hóa đơn bán, hàng trả lại, hóa đơn mua, giảm công nợ, phiếu thu, phiếu chi | Báo thay đổi trong cùng lần ghi sổ; luật kiểm tự động lúc dựng chặn loại chứng từ sau quên báo |
| LO-42 | Phát hiện khi làm 3a. Dòng kiểm kê, chuyển ô và lô lấy khác gợi ý không nói đơn vị tính; chuyển ô chỉ có id lô; danh sách kiểm kê thiếu ghi chú. Dòng kiểm kê không theo thứ tự đi trong kho. Cấu hình mặt hàng theo kho không tìm được theo chữ | Trả thêm đơn vị cơ sở, số lô, ghi chú; phiếu kiểm kê mới xếp dòng theo đường đi rồi theo mã hàng, hàng chưa xếp ô ở cuối; tìm bằng `q` |
| LO-43 | Phát hiện khi làm 3c. Tồn theo ô không lọc được theo một ô, nên quét tem ô không xem được ô đó có gì. Phiếu xuất và biên bản giao hàng của cùng một phiếu tải về trùng tên tệp | `GET /api/stock-location-balances?locationId=`; tệp biên bản có tên `giao-hang_PXK-….pdf` |

## 4. Luật mới ở lõi (1a, 2a)

### 4.1 Ai lập, ai xác nhận phiếu kho

Cách làm mặc định của màn hình:

1. **Phòng mua, phòng bán lập phiếu** từ đơn đã duyệt. Lô và ô được điền sẵn theo gợi ý.
2. **Thủ kho kiểm hàng thật.** Đúng thì xác nhận, phiếu ghi sổ ngay.
3. **Sai thì trả về**, ghi số thực nhận vào ý kiến. Người lập sửa rồi gửi lại, thủ kho xác nhận.

Bước 3 cần sửa LO-23: người trả về mà **không tự sửa nội dung** thì được duyệt ở lượt sau. Người đã sửa, đã trình, đã duyệt cấp khác vẫn bị chặn như cũ. Luật này áp cho **mọi** loại chứng từ, nên gỡ luôn chỗ kẹt của trưởng phòng kinh doanh đã thấy ở C1.

Thủ kho vẫn tự lập phiếu được khi kho có từ hai người.

### 4.2 Phạm vi đơn vị

- Áp ADR 0074 cho mười loại chứng từ (bốn của mua, hóa đơn bán, hàng trả lại, ba phiếu kho, kiểm kê) và yêu cầu báo giá. Danh sách loại chưa áp còn 24.
- **Phiếu lập từ đơn:** lập và xem được khi có quyền ở đơn vị của kho **hoặc** ở đơn vị của đơn. **Xác nhận** thì phải có quyền ở đơn vị của kho.
- **Số lượng tồn** xem được ở mọi kho, vì người bán cần biết kho tổng còn hàng không. Giá trị tồn vẫn cần quyền xem giá vốn.

### 4.3 Việc của kho

`GET /api/stock-work?direction=&warehouseId=`: chứng từ đang chờ nhập hoặc chờ xuất ở các kho mình phụ trách.

- Mỗi dòng: loại, số chứng từ, đối tác, kho, ngày hẹn, số mặt hàng còn lại, và phiếu kho nào đang làm dở cho chứng từ đó. **Không có giá.**
- Mỗi phân hệ tự khai chứng từ chờ của mình qua cổng `StockMoveSource` sẵn có, nên C4 thêm lệnh sản xuất và phiếu bảo trì mà không sửa kho.
- Xếp theo ngày hẹn. Tối đa 200 chứng từ mỗi loại; nhiều hơn thì có dấu "còn nữa".

## 5. Màn hình kho

| Đường dẫn | Màn hình | Vai trò mẫu | Lát |
|---|---|---|---|
| `/inventory/work` | Việc của kho: chờ nhận, chờ giao, chờ xác nhận | Thủ kho | 1 |
| `/inventory/moves`, `…/new`, `…/:id` | Phiếu kho | Mua, bán lập; thủ kho xác nhận | 1 |
| `/inventory/balances` | Tồn kho: theo kho, theo ô và lô | Mọi vai trò mua, bán, kho, kế toán | 1 |
| `/inventory/counts`, `…/:id` | Kiểm kê | Thủ kho lập; kế toán trưởng rồi Giám đốc duyệt | 3 |
| `/inventory/bin-transfers` | Chuyển ô | Thủ kho | 3 |
| `/inventory/alerts` | Tồn thấp, sắp hết hạn, xuất khác lô gợi ý | Thủ kho | 3 |
| `/inventory/settings` | Ô cố định, tồn tối thiểu; phương pháp tính giá | Thủ kho; kế toán trưởng | 3 |
| `/inventory/labels` | In tem | Thủ kho | 3 |

### 5.1 Việc của kho

```text
Việc của kho            [Kho thành phẩm ▾]
Chờ xác nhận (2)
  Xuất bán theo DBH-2026-000123   Cơ khí A      Lan gửi 09:14        [Mở]
Chờ nhận (3)
  DMH-2026-000012   Thép Hòa Phát    hẹn 30/12   4 mặt hàng          [Lập phiếu nhập]
  DMH-2026-000009   Bao bì Tân Á     trễ 2 ngày  1 mặt hàng          Đang có phiếu nháp của Minh
Chờ giao (1)
  DBH-2026-000130   Cửa hàng B       hẹn 31/12   2 mặt hàng          [Lập phiếu xuất]
```

### 5.2 Phiếu kho

- **Một trang cho cả ba loại**; cột thay đổi theo loại phiếu.
- **Phiếu từ đơn:** mở ra đã có đủ dòng còn lại. Phiếu nhập có thêm cột **Không đạt** và ghi chú; phiếu xuất điền sẵn lô, ô theo thứ tự nên lấy.
- **Một mặt hàng nhiều lô:** nút "Tách dòng". Mặt hàng theo số serial: dán hoặc quét nhiều số, mỗi số thành một dòng.
- Chọn lô khác gợi ý thì cảnh báo ngay cạnh ô, không chặn.
- Chứng từ đã có phiếu nháp thì hỏi trước khi lập thêm.
- **Xác nhận** hiện câu rõ việc sắp xảy ra: "Nhập 1.000 Cái vào Kho thành phẩm".
- Đã ghi sổ thì có nút **Lập phiếu đảo**; duyệt phiếu đảo cần hai lớp. Lõi từ chối thì hiện nguyên lý do.
- Mặt hàng có tiêu chuẩn kiểm tra mà chưa có kết luận: lõi chặn, màn hình ghi "Chờ bộ phận chất lượng kiểm". Màn hình kiểm tra tới C4 mới có.

### 5.3 Kiểm kê

- Lập theo cả kho hoặc theo danh sách mặt hàng. Dòng xếp theo ô, chia trang 100 dòng, lưu một lần.
- **Số hệ thống ẩn cho tới khi nhập số đếm** của dòng đó, để người đếm không chép lại số có sẵn. Có nút hiện tất cả.
- Nhập xong hiện chênh lệch; dòng thừa mà kho đã hết tồn thì có thêm ô đơn giá.
- Tồn đổi trong lúc đếm: lõi báo cũ, màn hình có nút "Lấy lại số hệ thống" và tô những dòng vừa đổi.

## 6. Màn hình mua và bán

### 6.1 Mua hàng (lát 1)

| Đường dẫn | Màn hình | Vai trò mẫu |
|---|---|---|
| `/purchasing/requisitions` | Đề nghị mua | Mua hàng, quản đốc lập; Giám đốc duyệt |
| `/purchasing/rfqs` | Yêu cầu báo giá | Mua hàng |
| `/purchasing/orders` | Đơn mua | Mua hàng lập; Giám đốc duyệt |
| `/purchasing/invoices` | Hóa đơn mua; thẻ **Chờ hóa đơn** | Kế toán viên lập; kế toán trưởng duyệt |
| `/purchasing/credit-notes` | Giảm công nợ | Như trên |

- **Đề nghị mua đã duyệt** có hai nút: "Lập đơn mua" và "Hỏi giá". Đã dùng rồi thì thay bằng liên kết tới đơn.
- **Yêu cầu báo giá** hiện thành bảng so sánh: mỗi nhà cung cấp một cột, giá thấp nhất từng dòng có nhãn chữ, dòng cuối là tổng. Chọn nơi đã báo đủ thì ra đơn mua nháp.
- **Đơn mua** có thanh tiến độ nhận của từng dòng, và nút "Lập phiếu nhập", "Trả hàng", "Đóng đơn".
- **Hóa đơn mua hàng hóa:** chọn nhà cung cấp, tích các lần nhận, đơn giá điền sẵn theo đơn mua. Sửa theo hóa đơn giấy thì hiện ngay phần lệch, và nói trước khi lệch quá dung sai: "cần thêm một cấp duyệt".
- **Hóa đơn dịch vụ:** mỗi dòng chọn "Chi phí" (tài khoản, đơn vị chịu) hoặc "Chi phí mua hàng" (chọn các lần nhận để chia).
- **Hóa đơn tài sản:** mỗi dòng thành một thẻ tài sản cố định.
- **Trả hàng** và **giảm công nợ** là hai chứng từ không chờ nhau. Trang đơn mua nói rõ còn thiếu bước nào: "Đã trả 10, chờ hóa đơn điều chỉnh".

### 6.2 Bán hàng (lát 2)

| Đường dẫn | Màn hình | Vai trò mẫu |
|---|---|---|
| `/sales/price-lists` | Bảng giá | Trưởng phòng kinh doanh |
| `/sales/quotations` | Báo giá | Bán hàng lập; trưởng phòng duyệt |
| `/sales/orders/:id` | Thêm tiến độ giao, chứng từ liên quan, nút "Lập phiếu xuất" | Bán hàng |
| `/sales/invoices` | Hóa đơn bán; thẻ **Chờ lập hóa đơn** | Kế toán viên lập; kế toán trưởng duyệt |
| `/sales/returns` | Hàng trả lại, giảm giá | Bán hàng lập; trưởng phòng duyệt |
| `/platform/integration-jobs` | Việc gửi hệ thống ngoài | Kế toán |

- **Báo giá đã duyệt** có nút "Lập đơn bán".
- **Chờ lập hóa đơn** gom theo khách hàng: "Cơ khí A · 3 lần giao · từ 24/12". Bấm vào là mở form đã chọn sẵn các dòng.
- **Duyệt hóa đơn hỏi lại một lần:** duyệt xong là gửi phát hành, hóa đơn đã phát hành chỉ sửa được bằng hóa đơn thay thế hoặc điều chỉnh.
- **Trạng thái phát hành** viết thành câu, tự cập nhật:

| Lõi trả về | Màn hình ghi | Nút |
|---|---|---|
| Đang chờ | "Đang gửi phát hành" | |
| Đã phát hành | "Đã phát hành số 125, ký hiệu 1C26TMP" | Tải XML, Lập thay thế, Lập trả lại |
| Bị từ chối | "Bị từ chối: …" kèm lý do | Gửi lại, Hủy |
| Không gửi được | "Chưa gửi được. Không lập hóa đơn mới" | Gửi lại |

- **Hóa đơn thay thế:** hiện hai cột "Đang sai" và "Sửa thành". Duyệt cần hai lớp.
- **Hàng trả lại:** chọn hóa đơn, lõi cho biết phần còn trả được. Hàng về kho bằng phiếu nhập lập từ chứng từ này.

### 6.3 Chứng từ liên quan

Mọi trang chứng từ của C2 có khối "Chứng từ liên quan" theo chiều đi của hàng, ví dụ: báo giá → đơn bán → phiếu xuất → hóa đơn → trả lại. Loại mà người xem không có quyền thì chỉ hiện số, không có liên kết. Phiếu thu, phiếu chi nối vào ở C3.

## 7. In, dán, quét (lát 3)

### 7.1 In

| Chứng từ | Ghi chú |
|---|---|
| Báo giá, đơn mua | Gửi đối tác |
| Biên bản giao hàng | Lập từ phiếu xuất bán, không có giá; hai bên ký |
| Phiếu nhập kho, phiếu xuất kho **[CM]** | Theo bố cục mẫu 01-VT và 02-VT |

- Lõi dựng PDF lúc bấm in, không lưu bản. Tên, địa chỉ, điện thoại, mã số thuế lấy từ pháp nhân.
- Chứng từ chưa duyệt vẫn in được, có dòng "BẢN NHÁP, CHƯA CÓ HIỆU LỰC" ở đầu mỗi trang.
- Người không có quyền xem giá thì bản in **không có** cột giá.
- Phiếu đã xác nhận in kèm tên người lập, người xác nhận và thời điểm; ô ký tay vẫn để trống.

### 7.2 Dán từ Excel

Bấm "Dán từ Excel" ở bảng dòng hàng, dán vùng đã chép. Cột: mã hàng, đơn vị tính, số lượng, đơn giá, chiết khấu (hai cột đầu và số lượng là đủ).

- **Xem trước rồi mới thêm.** Bản xem trước hiện tên mặt hàng, số đã đọc, và dòng lỗi.
- Hỏi dấu thập phân là phẩy hay chấm khi số có thể đọc hai cách (`1.250`). Không tự đoán.
- Dòng lỗi (mã không có, mặt hàng ngừng dùng, sai đơn vị tính) không được thêm; các dòng đúng thêm được ngay.
- Tối đa 200 dòng, bằng giới hạn của một chứng từ.

Làm rõ khi code (3c):

- Hỏi một lần cho cả vùng dán, và chỉ khi mọi số đều đọc được hai cách. Có một ô chỉ đọc được một cách (`2,5`, `1.250.000`) thì cả vùng theo ô đó.
- Dòng lỗi nằm lại trong ô dán để sửa rồi thêm tiếp.
- Đơn giá để trống ở báo giá, đơn bán thì lấy theo bảng giá khi lưu.
- Dán được cả ở bảng giá, đề nghị mua, yêu cầu báo giá và phiếu kho lập tay. Phiếu lập từ đơn thì không dán, vì mặt hàng do đơn quyết định.

### 7.3 Quét mã

Một ô "Quét mã" ở đầu phiếu kho, kiểm kê, chuyển ô và tồn kho. Máy quét gõ như bàn phím.

- Quét mặt hàng đã có trên phiếu thì cộng thêm một đơn vị tính của mã đó; chưa có thì thêm dòng. Phiếu lập từ đơn thì không thêm mặt hàng lạ.
- Quét tem ô thì các lần quét sau vào ô đó.
- Một mã khớp nhiều nơi thì hỏi. Không khớp thì báo bằng chữ và âm thanh.
- Làm rõ khi code (3c): phiếu mới lập từ đơn được điền sẵn cả phần còn lại. **Lần quét hàng đầu tiên bỏ các số điền sẵn chưa ai sửa**, để phiếu chỉ ghi số đã đếm; phần chưa quét hiện ở "Chưa có trên phiếu này".
- Quét quá phần còn lại của đơn, hoặc quá số đang có ở chỗ lấy, thì từ chối ngay. Mã theo đơn vị không quy ra chẵn đơn vị của đơn cũng vậy.
- Hàng theo serial khi nhập kho thì quét vào khung "Số serial", không quét ở ô chung.
- Ô quét chỉ hiện khi người dùng có quyền xem tồn kho.
- **Bộ gõ tiếng Việt có thể làm sai mã khi quét** (Telex đổi `AA` thành `Â`). Ô quét nhận ra chữ có dấu và nhắc tắt bộ gõ. Cần thử với máy quét thật.

## 8. Dùng lại

`DocumentDesk`, `mep-line-grid`, bộ lọc trên địa chỉ trang, hỏi hai lớp, thay đổi chưa lưu, `Lookups` lấy từ C1. Thêm mới: khối chứng từ liên quan, thanh tiến độ, bảng chọn dòng chờ, ô quét, hộp dán, nút in. Ba mục **Bán hàng**, **Mua hàng**, **Kho** ở menu đủ trang.

Tồn đầu kỳ và đơn đang dở đầu kỳ vẫn chỉ nhập bằng tệp ở trang đã có.

## 9. Kiểm tra

**Lõi:**

- Mỗi loại ở mục 4.2 có test hai chi nhánh. Phiếu xuất ở kho tổng theo đơn của chi nhánh: chi nhánh lập được, không xác nhận được; chi nhánh khác không thấy.
- Người trả về duyệt được ở lượt sau; trả về rồi tự sửa thì không; người đã trình, đã duyệt cấp khác vẫn không.
- Việc của kho khớp phần còn lại của đơn ở mọi tình trạng: nhận một phần, đã đóng, đã đảo, đã trả hàng.
- Kiểm kê: lưu hai lần liên tiếp không mất đơn giá.
- Bản in không có giá khi thiếu quyền; đủ dấu tiếng Việt; nhiều trang.
- `Gd2GateIT` và `BoSungGateIT` giữ nguyên số.

**Luồng tự động trên trình duyệt**, vai trò mẫu thật:

| Luồng | Các bước |
|---|---|
| **Mua** (lát 1) | Quản đốc đề nghị mua → Giám đốc duyệt → mua hàng hỏi giá hai nơi, chọn một → Giám đốc duyệt đơn → mua hàng lập phiếu nhập → thủ kho trả về, mua hàng sửa số không đạt, thủ kho xác nhận → kế toán lập hóa đơn từ danh sách chờ, đơn giá lệch → kế toán trưởng duyệt → trả một phần hàng, giảm công nợ |
| **Bán** (lát 2) | Trưởng phòng lập bảng giá → bán hàng báo giá → đơn bán → phiếu xuất ở kho tổng → thủ kho xác nhận → kế toán lập hóa đơn từ danh sách chờ → kế toán trưởng duyệt → hóa đơn phát hành → khách trả một phần |
| **Kho** (lát 3) | Chuyển kho; xuất dùng chung; kiểm kê có một dòng thừa, một dòng thiếu, duyệt hai cấp; quét mã vào phiếu; dán 20 dòng có hai dòng lỗi; tải năm bản in |

Hai luồng đầu là cổng C2 ở mục 9 của [bản yêu cầu](yeu-cau.md). Cổng phát hành hóa đơn dùng nhà cung cấp giả lập; stack thử phải chạy thêm integration-gateway.

## 10. Quyết định đã duyệt

### 10.1 Đổi luật ở lõi

| Mã | Quyết định | Vì sao |
|---|---|---|
| **TK-258** | Người đã trả về một chứng từ thì **duyệt lại được** ở lượt sau, nếu không tự sửa nội dung. Áp cho mọi loại chứng từ | Trả về là việc bình thường của người duyệt. Luật hiện nay làm kẹt mọi bộ phận chỉ có một người duyệt. Sửa ADR 0022 |
| **TK-259** | Phiếu kho lập từ đơn: quyền ở đơn vị của kho **hoặc** của đơn đều lập được; xác nhận thì chỉ đơn vị của kho | Chi nhánh lấy hàng từ kho tổng là chuyện thường. Hàng vẫn chỉ ra khỏi kho khi thủ kho của kho đó xác nhận |
| TK-260 | Số lượng tồn xem ở mọi kho; phiếu kho thì lọc theo đơn vị | Người bán phải trả lời được "kho tổng còn không" |
| TK-261 | "Việc của kho" không hiện giá và không đòi quyền xem đơn bán | Thủ kho chỉ cần biết giao gì, cho ai, khi nào |
| TK-262 | Thêm quyền xem cho năm vai trò mẫu (mục 3.2) | Không thêm thì có nút mà không dùng được |
| TK-263 | Người lập kiểm kê thấy đơn giá do chính phiếu kiểm kê nhập, không thấy giá vốn | Sửa lỗi mất đơn giá; giá vốn vẫn kín |

### 10.2 Cách làm việc

| Mã | Quyết định | Vì sao |
|---|---|---|
| TK-264 | Chia C2 ba lát: mua và nhập, bán và xuất, kho nội bộ cùng in, dán, quét | Lát nào xong là dùng được một luồng trọn vẹn |
| TK-265 **[CM]** | Mặc định phòng mua, phòng bán lập phiếu kho; thủ kho xác nhận | Kho một người vẫn chạy được, vì người lập không được tự xác nhận. Thủ kho đối chiếu với thực tế |
| TK-266 | Thủ kho thấy sai thì trả về kèm số thực nhận, không tự sửa | Tự sửa thì mất quyền xác nhận phiếu đó |
| TK-267 | Lô và ô điền sẵn theo gợi ý; chọn khác thì cảnh báo, không chặn | Đúng luật đã chốt ở GĐ 5 lát 5 |
| TK-268 | Chứng từ đã có phiếu kho làm dở thì hỏi trước khi lập thêm | Hai người cùng lập thì phiếu sau bị từ chối lúc xác nhận |
| TK-269 **[CM]** | Kiểm kê ẩn số hệ thống cho tới khi nhập số đếm | Thấy trước số thì dễ ghi lại đúng số đó. Có nút hiện tất cả |
| TK-270 | Hàng có tiêu chuẩn kiểm tra vẫn bị chặn nhập như hiện nay, dù tới C4 mới có màn hình kiểm tra | Bỏ chặn tạm thời là bỏ một bước kiểm soát. Doanh nghiệp chưa lập tiêu chuẩn thì không bị ảnh hưởng |

### 10.3 Hóa đơn

| Mã | Quyết định | Vì sao |
|---|---|---|
| TK-271 | Kế toán lập hóa đơn từ danh sách **chờ lập hóa đơn**, không gõ tay từng dòng | Không sót lần giao, lần nhận nào |
| TK-272 | Hóa đơn mua điền sẵn đơn giá đơn mua, hiện phần lệch và báo trước khi cần thêm cấp duyệt | Người lập biết ngay, không phải chờ bị trả về |
| TK-273 | Duyệt hóa đơn bán phải bấm xác nhận thêm một lần | Phát hành rồi thì không rút lại được |
| TK-274 | Gửi không được thì chỉ có nút "Gửi lại", kèm câu "Không lập hóa đơn mới" | Lập mới có thể thành hai hóa đơn cho một lần giao (ADR 0049) |

### 10.4 In, dán, quét

| Mã | Quyết định | Vì sao |
|---|---|---|
| TK-275 | PDF dựng lúc in, không lưu; bản chưa duyệt có dòng báo nháp; không có quyền xem giá thì không có cột giá | Theo Q-17. Viết thành ADR 0075 ở phần 3a |
| TK-276 **[CM]** | Phiếu nhập, xuất kho theo bố cục 01-VT, 02-VT | Kế toán đối chiếu với Phụ lục I Thông tư 99; tôi chưa đọc được bản gốc |
| TK-277 | Dán từ Excel luôn có bước xem trước; không tự đoán dấu thập phân | Đọc nhầm `1.250` thành 1,25 là sai một nghìn lần |
| TK-278 **[CM]** | Máy quét gõ như bàn phím, một ô quét chung; nhắc tắt bộ gõ tiếng Việt | Theo Q-3. Cần thử với máy quét thật của bạn |
| TK-279 | Trên điện thoại chỉ làm trang xem và duyệt chứng từ; nhập liệu ở máy tính | Theo Q-2 |

## 11. Ảnh hưởng khi nâng cấp

- **Người được giao vai trò theo đơn vị sẽ thấy ít chứng từ đi** (mua hàng, hóa đơn, phiếu kho). Báo trước cho doanh nghiệp đang dùng.
- Doanh nghiệp đã có phải giao tay các quyền xem ở mục 3.2.
- Một migration ở phiếu kho: thêm đơn vị của chứng từ nguồn, điền cho phiếu cũ.
- Không có loại sự kiện mới, không đổi bút toán.
- Sửa cùng code: ADR 0022, 0046, 0074 (mục "Cập nhật"), ADR 0075 mới, `docs/ops/trien-khai.md`, `docs/thuat-ngu.md`. Đặc tả không phải sửa: mục 10.3 không nói tới người trả về.

## 12. Cần từ bạn trước khi làm

- **Giấy phép PrimeUI:** C2 thêm khoảng 20 màn hình chính trên bộ thành phần này. Nên xác nhận đủ điều kiện dùng miễn phí hoặc mua, trước lát 1. Điều kiện ở [ADR 0018](../../adr/0018-frontend-angular-mep-ui.md).
- **Một máy quét** để thử ở lát 3, không gấp.
