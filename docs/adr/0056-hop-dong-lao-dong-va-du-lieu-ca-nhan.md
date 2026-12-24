# ADR 0056: Hợp đồng lao động là chứng từ có duyệt; dữ liệu cá nhân và lương tách bảng, tách quyền, không vào sổ cái

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-24
- **Liên quan:** [mục 4.4](../spec/04-quy-trinh.md), [5](../spec/05-phan-he.md), [10.1](../spec/10-phan-quyen.md); ADR 0017 (nhật ký thay đổi), ADR 0023 (đăng nhập hai lớp), ADR 0034 (công nợ mở), ADR 0054 (nhân viên tối thiểu); bản yêu cầu GĐ 4 Q-4, Q-5, Q-20

## Bối cảnh

Mục 5 xếp hợp đồng là chứng từ nhưng không nói ai duyệt. Lương nằm trên hợp đồng, nên người sửa được hợp đồng là người quyết được lương.

Lương và giấy tờ cá nhân có thể lộ qua ba đường không phải màn hình nhân sự:

- `@AuditTrail` chép nguyên giá trị cũ và mới vào `plt.audit_log`;
- nội dung sự kiện outbox được bộ hạch toán chép vào `acc.posting_event`, kế toán viên đọc được;
- sổ cái, nếu 334 theo dõi theo từng người.

Người dùng chốt theo đề xuất ngày 2026-12-24.

## Quyết định

1. **Hợp đồng `hr.contract` là chứng từ** (`EMPLOYMENT_CONTRACT`, số `HDLD-…`, `R10`, `FULL`), dừng ở `APPROVED`, không sinh bút toán. Đổi lương, phụ cấp, thời hạn là một **phụ lục**: cùng bảng, mang đủ mọi điều khoản (không phải phần chênh) và ngày hiệu lực. Điều khoản ở một ngày là bản đã duyệt có ngày hiệu lực lớn nhất không sau ngày đó.
2. **Dữ liệu cá nhân nằm ngoài `hr.employee`:** `hr.employee_private` (giấy tờ, mã số thuế, số BHXH, ngày sinh, liên hệ) và `hr.employee_bank_account`. `hr.employee` giữ những gì phân hệ khác cần: mã, tên, đơn vị, trạng thái.
3. **Ba quyền đọc riêng, đều nhạy cảm:** `hr.employee-private:read`, `hr.employee-bank-account:read`, `hr.salary:read`. Quyền ghi tương ứng và quyền lập, duyệt hợp đồng đòi đăng nhập hai lớp. Thiếu quyền thì phản hồi bỏ trống trường đó.
4. **Nhật ký ghi "đã đổi", không ghi giá trị.** Khung `@AuditTrail` có thêm dấu `@AuditRedacted` đặt trên thuộc tính: dòng nhật ký có tên thuộc tính, giá trị là `"***"`.
5. **Sổ cái không theo dõi 334 theo nhân viên.** Sự kiện hạch toán chỉ mang số tổng theo tài khoản, đơn vị và lệnh. Chi tiết từng người chỉ có ở `hr`.
6. **`mep_readonly` không đọc được** các bảng dữ liệu cá nhân, tài khoản, hợp đồng, phiếu lương.

Phương án đã loại:

- **Sửa hợp đồng thẳng, chỉ ghi nhật ký.** Một người tự tăng lương được.
- **Thêm đối tượng "nhân viên" vào sổ cái.** Mọi người đọc được sổ cái đọc được lương, và phải thêm công nợ mở cho hàng trăm người mỗi tháng.
- **Mã hóa cột trong database.** RLS, quyền và bảng riêng đã đủ cho mối đe dọa hiện tại; mã hóa thêm việc quản lý khóa.

## Hệ quả

- Nhập hợp đồng đầu kỳ cho hàng trăm người cần duyệt nhiều bản một lần (Q-25).
- Muốn biết lương cũ thì xem hợp đồng cũ, không xem nhật ký.
- Phải đối chiếu 334 giữa sổ cái và các bảng lương bằng một báo cáo riêng, vì sổ cái không có chi tiết.
- Phụ lục mang đủ điều khoản nên sửa một phụ cấp phải chép lại cả hợp đồng; giao diện điền sẵn.
- **[CM]** Cần đối chiếu Luật Bảo vệ dữ liệu cá nhân 2025: thời hạn giữ, quyền xem và xóa của người lao động; nhãn `R10` của hợp đồng.
- Xem lại khi: người lao động tự đăng nhập xem dữ liệu của mình.
