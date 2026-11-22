# ADR 0004: Multi-tenant bằng `tenant_id` + PostgreSQL Row-Level Security

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-11-21
- **Liên quan:** [mục 1 (nguyên tắc 6)](../spec/01-tom-tat-gia-dinh.md), [mục 9.4, 9.5](../spec/09-kien-truc.md), [mục 10.1](../spec/10-phan-quyen.md)

## Bối cảnh

MEP bán dạng SaaS cho nhiều doanh nghiệp. Lộ dữ liệu giữa tenant là rủi ro nghiêm trọng nhất; chỉ dựa vào việc lập trình viên nhớ thêm `WHERE tenant_id = ?` là không đủ.

## Quyết định

- Mọi bảng nghiệp vụ có cột `tenant_id` (và đơn vị: pháp nhân, chi nhánh khi cần phạm vi dữ liệu).
- Bật Row-Level Security trên các bảng đó; policy lọc theo biến phiên (ví dụ `app.tenant_id`) được đặt từ claim trong JWT ở đầu mỗi transaction.
- Ứng dụng kết nối bằng role không có quyền `BYPASSRLS` và không phải chủ bảng (chủ bảng mặc định bỏ qua RLS; nếu buộc dùng chung role thì phải `ALTER TABLE … FORCE ROW LEVEL SECURITY`); migration chạy bằng role riêng.
- CI có test cách ly tenant: dữ liệu tenant A không đọc/ghi được khi phiên là tenant B.
- Khách lớn có thể chuyển sang database riêng bằng routing DataSource, không đổi code nghiệp vụ.

## Hệ quả

- Lớp chặn ở database bảo vệ cả truy vấn viết tay và báo cáo.
- Pool kết nối phải đặt/xóa biến phiên đúng cách (đặt trong transaction bằng `set_config(..., true)` để không rò sang request sau).
- Phạm vi dữ liệu theo đơn vị (kho, phân xưởng) vẫn lọc trong truy vấn ở tầng service, cùng lúc với `tenant_id`.
- Làm ở GĐ 0, trước mọi bảng nghiệp vụ.
