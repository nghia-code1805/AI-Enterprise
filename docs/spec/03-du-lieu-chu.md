# 3. Dữ liệu chủ dùng chung

Mười nhóm dữ liệu chủ dưới đây là xương sống của cả hệ thống; làm sai ở đây thì mọi báo cáo đều sai, nên chúng được xây đầu tiên. Khách hàng, nhà cung cấp và liên kết bù trừ có quy trình duyệt khi tạo mới; các nhóm còn lại tạo và sửa trực tiếp, mọi thay đổi đều ghi nhật ký.

| Dữ liệu chủ | Nội dung chính | Phân hệ làm chủ | Phân hệ sử dụng |
|---|---|---|---|
| Cơ cấu tổ chức | Pháp nhân, chi nhánh, nhà máy, phân xưởng, phòng ban, trung tâm chi phí | Nền tảng | Tất cả |
| Khách hàng, nhà cung cấp | Hai bảng riêng: khách hàng (hạn mức công nợ, bảng giá, điều khoản thu tiền) và nhà cung cấp (điều khoản trả tiền, đánh giá nhà cung cấp); cả hai có mã số thuế, địa chỉ, tài khoản ngân hàng. Bảng liên kết nối một khách hàng với một nhà cung cấp là cùng một công ty để bù trừ công nợ | Bán hàng (khách hàng) / Mua hàng (nhà cung cấp) | Kế toán, Tài chính |
| Mặt hàng (item) | Mã, loại (NVL, bán thành phẩm, sản phẩm, hàng hóa, CCDC, dịch vụ), đơn vị tính và quy đổi, nhóm hạch toán, theo dõi lô/serial, hạn dùng | Kho | Tất cả |
| Định mức (BOM) | Vật tư cho 1 đơn vị sản phẩm, tỷ lệ hao hụt, phiên bản và ngày hiệu lực, BOM nhiều cấp | Sản xuất | Mua hàng (MRP), Kế toán (giá thành) |
| Quy trình công nghệ (routing) | Thứ tự công đoạn, trung tâm công việc/máy, thời gian chuẩn, đơn giá khoán công đoạn | Sản xuất | Nhân sự (lương khoán), Kế toán |
| Kho và vị trí | Kho, khu, kệ, ô; kho hàng gửi bán, kho dở dang tại xưởng, kho hàng lỗi | Kho | Mua, Bán, Sản xuất |
| Hệ thống tài khoản | 71 tài khoản cấp 1 theo Thông tư 99, tài khoản chi tiết của doanh nghiệp, nhóm hạch toán, đối tượng tập hợp chi phí | Kế toán | Tất cả (qua quy tắc hạch toán) |
| Nhân viên | Hồ sơ, hợp đồng, chức danh, bậc lương, người phụ thuộc, tài khoản nhận lương | Nhân sự | Sản xuất, Kế toán |
| Tham số pháp lý | Thuế suất GTGT (0/5/8/10%, không chịu thuế), tỷ lệ bảo hiểm, biểu thuế TNCN, lương tối thiểu vùng — mỗi giá trị có ngày hiệu lực | Nền tảng | Bán, Mua, Nhân sự, Kế toán |
| Tài chính dùng chung | Tiền tệ và tỷ giá, điều khoản thanh toán, ngân hàng và tài khoản tiền gửi, bảng giá | Tài chính / Bán hàng | Tất cả |

> **Ghi chú triển khai:** cột "Phân hệ làm chủ" nói về *trách nhiệm nghiệp vụ* (ai tạo, ai duyệt). Về lưu trữ, bảng `org_unit, customer, supplier, customer_supplier_link, item, uom_conversion, warehouse, location` nằm ở schema `md` (module `masterdata`); BOM/routing ở `mfg`, tài khoản ở `acc`, nhân viên ở `hr`, tham số pháp lý ở `plt` — xem [mục 5](05-phan-he.md).

## Hai quyết định quan trọng

1. Khách hàng và nhà cung cấp được quản lý ở **hai bảng riêng biệt**, không dùng chung một bảng đối tác. Khi một công ty vừa mua vừa bán, hệ thống có cơ chế liên kết để bù trừ công nợ.
2. Mỗi mặt hàng được gán một **"nhóm hạch toán"**, giúp hệ thống tự xác định tài khoản kế toán phù hợp (TK 152, 153, 155 hoặc 156) mà người dùng không cần chọn thủ công.

## Bảng liên kết bù trừ `md.customer_supplier_link`

- Cột: `tenant_id, customer_id, supplier_id, tax_code, status` (chờ duyệt / hiệu lực / ngừng), `approved_by, effective_from`.
- Mỗi khách hàng liên kết với tối đa một nhà cung cấp và ngược lại (hai ràng buộc `UNIQUE`); hệ thống gợi ý liên kết khi hai bên trùng mã số thuế, kế toán duyệt mới có hiệu lực.
- Khi bù trừ: lấy số nhỏ hơn giữa phải thu (131) và phải trả (331) của cặp đã liên kết, lập chứng từ bù trừ kèm biên bản đối chiếu hai bên ký, sinh sự kiện **ACC-NET** ([mục 6](06-hach-toan.md)) và đóng các dòng công nợ mở tương ứng ở cả hai bên.
