# 1. Tóm tắt và giả định

> Chép từ *Mô hình hệ thống doanh nghiệp sản xuất (MEP).docx* (21/11/2026). File docx là bản gốc; khi sửa đặc tả, sửa cả hai nơi.

MEP gồm 9 phân hệ nghiệp vụ dùng chung một lớp dữ liệu chủ và một sổ cái: mọi phiếu kho, lệnh sản xuất, hóa đơn, bảng lương đều tự sinh bút toán, nên kế toán không phải nhập lại.

## Doanh nghiệp mẫu dùng để mô hình hóa

- Sản xuất rời rạc (lắp ráp từ vật tư, linh kiện), 1 pháp nhân, 1–3 nhà máy, nhiều kho, 100–1.000 lao động.
- Vừa sản xuất để tồn kho (MTS) vừa sản xuất theo đơn hàng (MTO).
- Ví dụ xuyên suốt: ghế gỗ **G01** = khung gỗ + ốc vít + sơn + thùng carton, đi qua 5 công đoạn: cắt → bào → lắp ráp → sơn → đóng gói.
- Kế toán theo Thông tư 99/2025/TT-BTC (hiệu lực 01/01/2026, thay Thông tư 200/2014), phương pháp kê khai thường xuyên.
- Bán dưới dạng SaaS cho nhiều doanh nghiệp thuê (multi-tenant), kiến trúc lõi modular monolith kèm một service tích hợp ([mục 9](09-kien-truc.md)).

**9 phân hệ nghiệp vụ:** Bán hàng · Mua hàng · Kho · Kế hoạch & Sản xuất · Chất lượng · Nhân sự – Tiền lương · Kế toán · Tài chính · Báo cáo & phân tích. Bên dưới là Dữ liệu chủ và Nền tảng (tenant, phân quyền, phê duyệt, đánh số chứng từ, tham số pháp lý).

## Sáu nguyên tắc thiết kế

1. Mỗi loại dữ liệu có đúng một phân hệ làm chủ; phân hệ khác chỉ đọc qua API của nó, không truy cập thẳng vào bảng.
2. Phân hệ nghiệp vụ không tự ghi sổ cái: chúng phát sự kiện, phân hệ Kế toán hạch toán theo quy tắc cấu hình được.
3. Tồn kho chỉ thay đổi qua phiếu kho; mua, bán, sản xuất, kiểm kê đều dùng chung một loại chứng từ kho.
4. Thuế suất, tỷ lệ bảo hiểm, giảm trừ gia cảnh, lương tối thiểu là tham số có ngày hiệu lực, không viết cứng trong code.
5. Chứng từ có vòng đời **Nháp → Chờ duyệt → Đã duyệt → Đã ghi sổ**; đã ghi sổ thì chỉ sửa bằng chứng từ đảo, không xóa.
6. Mọi bản ghi gắn `tenant_id` và đơn vị (pháp nhân, chi nhánh); tiền dùng `BigDecimal`, VND làm tròn 0 chữ số thập phân.
