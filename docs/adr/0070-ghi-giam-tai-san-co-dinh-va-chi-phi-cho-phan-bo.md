# ADR 0070: Ghi giảm tài sản cố định và chi phí chờ phân bổ

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-26
- **Liên quan:** [mục 5](../spec/05-phan-he.md), [6](../spec/06-hach-toan.md), [12](../spec/12-luu-tru.md); ADR 0038 (tài sản cố định), 0039 (chi phí 242), 0043 (báo cáo tài chính), 0068 (thẻ "đã hủy"), 0069 (hóa đơn thu nhập khác); [bản yêu cầu bổ sung](../phases/bo-sung/yeu-cau.md) Q-19 đến Q-22

## Bối cảnh

Thẻ tài sản và thẻ 242 hiện chỉ có đường vào. Ba việc chưa có đường:

- Bán, thanh lý, mất tài sản. Ghi bằng phiếu kế toán thì thẻ vẫn khấu hao tiếp, chi phí bị tính hai lần.
- Công cụ đang phân bổ mà hỏng, mất: cùng lỗi trên.
- Chứng từ ghi tăng tài sản và ghi nhận chi phí 242 lập sai thì không đảo được.

Ba ràng buộc quyết định cách làm:

- Khấu hao tính theo lịch lũy kế: tháng bị bỏ sót được bù ở lần chạy sau.
- Chứng từ đã ghi sổ thì không cho sửa cột nào, mà hóa đơn bán máy thường có sau ngày thanh lý.
- `sales` và `purchasing` không được gọi `accounting`.

## Quyết định

1. **Một chứng từ ghi giảm** `acc.asset_disposal` cho cả hai loại thẻ. Người lập chọn thẻ, hệ thống tính số. Duyệt đủ cấp thì ghi sổ và đóng thẻ trong cùng transaction, không qua `acc.posting_rule`, như ADR 0038.
2. **Chứng từ tự ghi nốt khấu hao** tới hết tháng ghi giảm, bằng chính công thức của bảng khấu hao. Chạy khấu hao tháng trước hay sau khi ghi giảm đều ra cùng số.
3. **Thẻ 242 không tính phân bổ tháng cuối riêng:** toàn bộ phần chưa phân bổ vào chi phí một lần.
4. **Hóa đơn là liên kết, không phải nội dung chứng từ.** Hóa đơn bán (711) và hóa đơn chi phí thanh lý (811) được gắn vào chứng từ ghi giảm sau khi đã vào sổ cái. `accounting` tự đọc sổ của mình để tìm hóa đơn, không gọi `sales` hay `purchasing`.
5. **Sổ cái ghi đủ hai chiều, báo cáo bù trừ.** 711 và 811 ghi riêng. B02 trừ phần trùng của từng lần thanh lý, B03 đưa tiền thu, chi của hóa đơn đã gắn vào chỉ tiêu 22. Lợi nhuận không đổi.
6. **Đảo chứng từ ghi tăng và ghi nhận 242** khi thẻ chưa khấu hao, chưa phân bổ, chưa ghi giảm và công nợ 331 còn nguyên. Thẻ thành "đã hủy" và nhả mã.

Phương án đã loại:

- **Bắt chạy khấu hao tháng trước khi ghi giảm.** Tháng chưa kết thúc thì chưa chạy được, nên phải chờ tới cuối tháng.
- **Chứng từ riêng cho thẻ 242.** Cùng một việc, cùng người làm, cùng cách kiểm.
- **Bù trừ 711 với 811 ngay lúc ghi sổ.** Hóa đơn và thanh lý thường khác ngày, và mất dấu từng phần.
- **Bắt nhập số hóa đơn trước khi duyệt.** Ghi giảm phải chờ hóa đơn, thẻ khấu hao thêm trong lúc chờ.
- **Suy ra hóa đơn từ khách hàng và số tiền.** Đoán sai thì báo cáo sai mà không ai biết.

## Hệ quả

- Được: thẻ và sổ cái luôn khớp; tra được lãi, lỗ của từng lần thanh lý.
- Được: không thêm phụ thuộc module.
- Mất: B02 và B03 phụ thuộc việc kế toán gắn hóa đơn. Quên gắn thì lợi nhuận vẫn đúng, chỉ cách trình bày sai.
- Phải làm: không cho gắn hay gỡ hóa đơn thuộc kỳ đã khóa, để báo cáo của kỳ đó không đổi.
- Phải làm: mọi chỗ đọc thẻ phải xét trạng thái (bảng khấu hao, bảng phân bổ, đảo hóa đơn mua, thiết bị bảo trì).
- **[CM]** Khoản 9 Điều 9 Thông tư 45/2013/TT-BTC cho thôi trích khấu hao từ **ngày** tài sản giảm, còn Q-19 đã chốt khấu hao đủ tháng.
- **[CM]** Chưa đọc được phần hướng dẫn tài khoản 211, 214, 242, 811 và cách lập B02, B03 của Thông tư 99. Định khoản và cách bù trừ ở đây cần kế toán đối chiếu.
- Xem lại khi: cần ghi giảm một phần tài sản, góp vốn bằng tài sản, hoặc khấu hao theo ngày.
