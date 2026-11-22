# ADR 0008: Khách hàng và nhà cung cấp là hai bảng riêng, nối bằng bảng liên kết bù trừ

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-11-21
- **Liên quan:** [mục 3](../spec/03-du-lieu-chu.md), [mục 6 (ACC-NET)](../spec/06-hach-toan.md)

## Bối cảnh

Khách hàng có hạn mức công nợ, bảng giá, điều khoản thu tiền; nhà cung cấp có điều khoản trả tiền, đánh giá. Một số công ty vừa mua vừa bán với doanh nghiệp, cần bù trừ 131/331.

## Quyết định

- Hai bảng `md.customer` và `md.supplier`, không dùng chung một bảng "đối tác".
- Bảng `md.customer_supplier_link(tenant_id, customer_id, supplier_id, tax_code, status, approved_by, effective_from)`; mỗi bên liên kết tối đa một đối tác (hai ràng buộc `UNIQUE`).
- Hệ thống gợi ý liên kết khi trùng mã số thuế; kế toán duyệt mới có hiệu lực.
- Bù trừ = số nhỏ hơn giữa phải thu và phải trả của cặp đã liên kết; lập chứng từ bù trừ kèm biên bản đối chiếu, sinh ACC-NET, đóng dòng công nợ mở ở cả hai bên.
- Mặt hàng có **nhóm hạch toán** để tự chọn TK 152/153/155/156 (quyết định thứ hai của mục 3).

## Hệ quả

- Mỗi bảng giữ đúng thuộc tính của vai trò mình; quyền sửa tài khoản ngân hàng nhà cung cấp tách riêng được ([mục 10.3](../spec/10-phan-quyen.md)).
- Báo cáo "tổng công nợ theo công ty" phải đi qua bảng liên kết.
