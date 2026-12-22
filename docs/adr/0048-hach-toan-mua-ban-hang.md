# ADR 0048: Hạch toán mua bán: hàng về chưa có hóa đơn qua 3388, giá vốn ghi lúc giao

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-22
- **Liên quan:** mục 4.1, 4.2, mục 6 (PUR-GR, PUR-INV, SAL-DLV, SAL-INV, SAL-RET), mục 14; ADR 0033 (bộ hạch toán), ADR 0034 (công nợ mở), ADR 0046 (giá xuất kho); bản yêu cầu GĐ 2 Q-3, Q-4, Q-18

## Bối cảnh

Mục 6 ghi PUR-GR là Nợ 152/153/156 / Có 331 theo giá đơn mua (tạm tính), và PUR-INV là Nợ 133 / Có 331 kèm điều chỉnh chênh lệch giá. Theo ADR 0034, mỗi dòng 331 có đối tượng sinh một khoản mở. Làm đúng mục 6 thì một lần mua sinh ít nhất hai khoản mở 331: lúc nhận hàng và lúc có hóa đơn.

Phiếu chi đóng công nợ theo hóa đơn (ADR 0036), và hạn trả tính từ ngày hóa đơn (`md.supplier.payment_term_days`). Khoản mở của phiếu nhập không có số hóa đơn, hạn trả cũng sai.

Phía bán, SAL-DLV ghi giá vốn lúc xuất kho, SAL-INV ghi doanh thu lúc lập hóa đơn. Hai việc có thể rơi vào hai kỳ khác nhau.

Người dùng chọn phương án đề xuất của Q-3, Q-4, Q-18 ngày 2026-12-22.

## Quyết định

1. **PUR-GR: Nợ 152/153/156 / Có 3388**, theo giá đơn mua, chi tiết theo nhà cung cấp.
   - Dòng 3388 mang đối tượng nhà cung cấp, để đối chiếu "hàng về chưa có hóa đơn" theo từng nhà cung cấp.
   - Dòng này không sinh khoản mở (khoản mở chỉ có ở 131/331, ADR 0034).
2. **PUR-INV** (hóa đơn mua vào, sau đối chiếu 3 chiều), với một khoản mở 331 duy nhất cho hóa đơn:
   - Nợ 3388: giá tạm của phần hàng đã nhận mà hóa đơn này đóng.
   - Nợ 1331: thuế GTGT đầu vào.
   - Có 331: tổng thanh toán của hóa đơn, kèm số hóa đơn, ngày hóa đơn và hạn trả.
   - Chênh lệch giá hóa đơn so với giá tạm: phần hàng còn trong kho vào 152/153/156, phần đã xuất vào 632 (mục 6). Kho tính phần còn tồn lúc duyệt hóa đơn và ghi bản ghi điều chỉnh giá trị `inv.cost_adjustment` (ADR 0046).
   - Hóa đơn không có phiếu nhập (mua thẳng, dịch vụ PUR-SVC) không qua 3388.
3. **SAL-DLV ghi lúc xuất kho** (theo mục 6):
   - Nợ 632 / Có 155, 156, theo giá xuất kho (ADR 0046).
   - Giao vào kho loại `CONSIGNMENT` (hàng gửi bán): Nợ 157 / Có 155, 156. Lúc bán được: Nợ 632 / Có 157.
4. **SAL-INV:** Nợ 131 / Có 511, Có 33311.
   - Một khoản mở 131 cho hóa đơn, kèm số hóa đơn điện tử, ngày và hạn thu.
   - Quy tắc trỏ 33311 (cấp con đầu ra của 3331), như ACC-VAT.
5. **SAL-RET:** Nợ 521, Nợ 33311 / Có 131, kèm phiếu nhập hàng trả lại Nợ 155, 156 / Có 632 theo giá vốn của lần giao gốc.
6. **Chiết khấu** (Q-18):
   - Chiết khấu thương mại trên hóa đơn: trừ thẳng trên dòng, doanh thu ghi số sau chiết khấu.
   - Chiết khấu, giảm giá sau khi đã lập hóa đơn: qua hóa đơn điều chỉnh, ghi 521.
7. Quy tắc mặc định theo TT99 của mọi sự kiện trên nạp qua `DefaultPostingRules` khi khởi tạo tenant. Tenant đã có thêm tay (ADR 0035).

Phương án đã loại:

- **Theo đúng mục 6, hai khoản mở 331** (phiếu nhập và hóa đơn) rồi khớp và đảo phần tạm: công nợ theo đối tượng đúng, nhưng danh sách khoản mở lẫn phiếu nhập với hóa đơn, phiếu chi phải chỉ đích danh cả hai, hạn trả của phần tạm vô nghĩa.
- **Ghi giá vốn lúc lập hóa đơn:** khác mục 6, và phải giữ hàng đã giao chưa hóa đơn ở 157 cho mọi lần giao.

## Hệ quả

- Lệch đặc tả mục 6 ở PUR-GR (Có 3388 thay Có 331). Phải sửa mục 6 (md và docx) cùng lúc với migration quy tắc mặc định.
- Mỗi hóa đơn mua đúng một khoản mở 331, nên phiếu chi đóng theo hóa đơn như phiếu thu.
- Số dư 3388 theo nhà cung cấp là hàng về chưa có hóa đơn. Cuối kỳ nó nằm ở "phải trả khác" trên B01.
- Giao và lập hóa đơn lệch tháng thì 632 và 511 ở hai kỳ khác nhau. Doanh nghiệp lập hóa đơn ngay khi giao thì không lệch. Ghi vào giới hạn của bản thiết kế.
- **[CM]** Kế toán cần đối chiếu TT99:
  - dùng 3388 cho hàng về chưa có hóa đơn, và chỉ tiêu B01 của nó;
  - ghi nhận giá vốn lúc giao khi hóa đơn lập sau;
  - hạch toán chiết khấu thương mại trên hóa đơn.
- Xem lại khi: kế toán đối chiếu khác điều giả định ở đây, hoặc có nghiệp vụ hàng mua đang đi đường (151).
