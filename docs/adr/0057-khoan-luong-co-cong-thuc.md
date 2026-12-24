# ADR 0057: Khoản lương viết bằng biểu thức hẹp do hệ thống tự đọc; bảo hiểm và thuế không sửa được công thức

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-24
- **Liên quan:** [mục 8](../spec/08-nhan-su-luong.md); ADR 0006, 0027 (tham số pháp lý), ADR 0033 (quy tắc hạch toán không dùng biểu thức); bản yêu cầu GĐ 4 Q-8, Q-10, Q-15

## Bối cảnh

Mục 8 nói khoản lương "có công thức viết bằng biểu thức, tính theo thứ tự phụ thuộc" nhưng không nói ngôn ngữ nào. Mỗi doanh nghiệp trả phụ cấp, chuyên cần, thưởng một kiểu, nên danh sách kiểu tính cố định sẽ thiếu.

ADR 0033 đã từ chối biểu thức cho quy tắc hạch toán. Lý do ở đó không áp được ở đây: quy tắc hạch toán chỉ chọn trường, còn lương phải tính toán.

Công thức do người dùng của tenant nhập và chạy ở worker dùng chung cho mọi tenant. Ngôn ngữ gọi được phương thức Java là một lỗ hổng.

Người dùng chốt theo đề xuất ngày 2026-12-24.

## Quyết định

1. **Ngôn ngữ hẹp, bộ đọc tự viết** ở `hr`, thuần Java:
   - số thập phân, `+ - * /`, ngoặc;
   - `MIN(a, b, …)`, `MAX(a, b, …)`, `IF(điều kiện, a, b)`; điều kiện là một phép so sánh `= <> < <= > >=`;
   - tên khoản lương khác và một danh sách biến cố định.

   Không có chuỗi, vòng lặp, gọi hàm khác hay truy cập đối tượng. Tính bằng `BigDecimal`; chỉ kết quả cuối của khoản được làm tròn VND.
2. **Kiểm lúc lưu:** cú pháp, tên không có, vòng phụ thuộc, độ dài tối đa 500 ký tự. Lỗi lúc tính (chia cho 0) là lỗi của đúng người đó trên bảng lương, không làm hỏng cả bảng.
3. **Khoản lương có phiên bản theo ngày hiệu lực,** cùng cách với BOM: bản đang dùng thì khóa, đổi là tạo bản mới. Có API chạy thử một công thức với số nhập tay.
4. **Khoản hệ thống không sửa được công thức:** lương thời gian, lương sản phẩm, làm thêm, làm đêm, bảo hiểm, KPCĐ, thuế, trừ tạm ứng. Công thức của người dùng đọc được các khoản thu nhập hệ thống, không đọc được bảo hiểm, thuế và thực nhận.
5. **Mỗi khoản thu nhập có cách tính thuế:** chịu thuế, miễn thuế, hoặc miễn tới một mức. Mức lấy từ một khóa tham số pháp lý hoặc số do doanh nghiệp nhập. Tiền làm đêm và làm thêm giờ theo đúng mức và giới hạn của luật thì miễn thuế cả khoản (NĐ 253/2026/NĐ-CP, Điều 26).
6. **Hệ thống trả làm thêm đúng mức luật định.** Doanh nghiệp trả cao hơn thì khai một khoản riêng chịu thuế.

Phương án đã loại:

- **SpEL, MVEL, JavaScript.** Phải bịt từng đường gọi mã; bịt sót một chỗ là một tenant chạm được dữ liệu của tenant khác.
- **Danh sách kiểu tính cố định.** An toàn nhất nhưng mỗi doanh nghiệp mới lại đòi thêm một kiểu.

## Hệ quả

- **Lệch đặc tả mục 8 về thuế của tiền làm thêm giờ;** sửa mục 8 theo luật mới.
- Thêm một bộ đọc biểu thức phải tự bảo trì; giữ nhỏ và có bộ test riêng cho cú pháp, số lớn, lồng sâu.
- Người dùng viết sai công thức vẫn ra số sai hợp lệ. Giảm rủi ro bằng chạy thử và hai cấp duyệt bảng lương.
- **[CM]** Cần đối chiếu: khoản nào được tính vào đơn giá giờ làm thêm, mức khoán chi điện thoại, trang phục, công tác phí.
- Xem lại khi: doanh nghiệp cần bảng tra theo bậc trong công thức.
