# 11. Số dư đầu kỳ và chuyển dữ liệu khi có khách mới

Mỗi khách mới đi qua một quy trình nhập 5 bước với một ngày chuyển đổi duy nhất; dữ liệu chỉ được ghi chính thức khi mọi số chi tiết khớp với số dư tài khoản của hệ thống cũ.

**Ngày chuyển đổi:** nên là ngày đầu năm tài chính; nếu bắt đầu giữa năm thì là ngày đầu tháng. Số dư nhập vào là số cuối ngày hôm trước, sau khi hệ thống cũ đã khóa sổ kỳ đó.

## 11.1 Dữ liệu cần nhập và cách kiểm tra khớp

| Dữ liệu | Mức chi tiết | Kiểm tra khớp trước khi ghi | Giai đoạn ([mục 13](13-lo-trinh.md)) |
|---|---|---|---|
| Danh mục: khách hàng, nhà cung cấp, mặt hàng, kho, nhân viên | Từng bản ghi | Đủ trường bắt buộc, không trùng mã, không trùng mã số thuế | GĐ 0 |
| Số dư tài khoản sổ cái | Từng tài khoản chi tiết | Tổng Nợ = tổng Có; khớp bảng cân đối tài khoản của hệ thống cũ | GĐ 1 |
| Tiền mặt, tiền gửi | Từng quỹ, từng tài khoản ngân hàng | Khớp số dư 111, 112 và sao kê ngày chuyển đổi | GĐ 1 |
| Công nợ phải thu, phải trả | Từng hóa đơn còn mở: số, ngày, hạn, số còn lại | Tổng theo đối tượng = số dư 131, 331 | GĐ 1 |
| Tài sản cố định | Nguyên giá, hao mòn lũy kế, số tháng khấu hao còn lại, bộ phận sử dụng | Tổng = số dư 211, 214 | GĐ 1 |
| Chi phí chờ phân bổ | Số còn lại, số kỳ còn lại | Tổng = số dư 242 | GĐ 1 |
| Tồn kho | Mặt hàng × kho × lô: số lượng và giá trị | Tổng giá trị = số dư 152, 153, 155, 156 | GĐ 2 |
| Đơn hàng đang dở | Đơn bán, đơn mua: chỉ phần còn lại chưa giao | Không sinh bút toán | GĐ 2 |
| BOM, routing, lệnh sản xuất đang làm | Lệnh đang làm kèm chi phí đã tập hợp | Tổng chi phí dở dang = số dư 154 | GĐ 3 |
| Nhân sự | Hồ sơ, hợp đồng, người phụ thuộc, số dư phép năm; nếu chuyển giữa năm: thu nhập và thuế TNCN lũy kế từ đầu năm | Đủ để quyết toán thuế TNCN cuối năm | GĐ 4 |

## 11.2 Quy trình 5 bước

1. **Tải mẫu:** mỗi loại dữ liệu có một mẫu Excel cố định; khách điền tay hoặc xuất từ phần mềm đang dùng rồi dán vào.
2. **Nạp vào vùng tạm:** file vào `plt.import_batch` và các bảng tạm, chưa đụng dữ liệu thật; hệ thống kiểm tra định dạng, mã trùng, tham chiếu thiếu và trả về file lỗi theo từng dòng.
3. **Đối chiếu:** chạy toàn bộ kiểm tra khớp ở bảng 11.1; còn một dòng lệch là chưa cho ghi.
4. **Ghi chính thức:** sinh một chứng từ loại "Số dư đầu kỳ" ngày chuyển đổi cho sổ cái, cùng các bản ghi chi tiết (công nợ mở, tồn theo lô, thẻ TSCĐ) có tổng bằng đúng số dư đó. Chứng từ này ghi thẳng, không đi qua outbox.
5. **Khóa:** kế toán trưởng của khách xác nhận thì khóa chứng từ số dư đầu kỳ; sau đó chỉ sửa bằng bút toán điều chỉnh có duyệt.

## 11.3 Quy tắc kỹ thuật

- Nạp lại cùng một file không tạo bản ghi trùng: mỗi lô có mã băm nội dung, lô đã ghi thì từ chối.
- Trước bước 5, cả lô có thể hủy để làm lại; sau bước 5 thì không.
- Chạy thử toàn bộ trên một tenant thử nghiệm trước, rồi mới nạp vào tenant thật.
- Khuyến nghị khách chạy song song hệ thống cũ và MEP trong tháng đầu, so báo cáo tài chính tháng của hai bên trước khi tắt hệ thống cũ.
- Về sau có thể thêm bộ chuyển đổi riêng cho từng phần mềm kế toán phổ biến, đọc thẳng file xuất của chúng thay cho mẫu Excel.
