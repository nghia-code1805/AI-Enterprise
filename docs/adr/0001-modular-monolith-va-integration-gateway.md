# ADR 0001: Lõi modular monolith + một integration-gateway

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-11-21
- **Liên quan:** [mục 9, 9.1, 9.2, 9.6](../spec/09-kien-truc.md)

## Bối cảnh

ERP sản xuất có sổ kho và sổ cái phải luôn khớp nhau. Tách microservice sớm làm số liệu kế toán phụ thuộc vào việc truyền tin giữa các service, thêm nhiều hạ tầng phải vận hành. Ngược lại, một ứng dụng duy nhất thì job nặng (MRP, giá thành, lương) làm chậm màn hình nhập liệu và hệ thống ngoài lỗi có thể treo nghiệp vụ.

## Quyết định

- Một JAR lõi `mep-core` chạy hai vai trò bằng profile: `api` (2 bản sau load balancer) và `worker` (1–2 bản).
- Một service nhỏ `mep-integration` cho hóa đơn điện tử, ngân hàng, BHXH, máy chấm công; không tự ghi sổ sách, kết quả gửi về qua API của lõi.
- Một PostgreSQL chính + một bản sao chỉ đọc. Chưa dùng Kafka, chưa dùng Kubernetes.
- Ranh giới module trong lõi do Spring Modulith kiểm tra (`ModularityTests`).

## Hệ quả

- Mọi chứng từ ảnh hưởng sổ sách nằm trong một database, một transaction: sổ kho và sổ cái không lệch vì lỗi mạng.
- Sửa một module phải triển khai lại cả lõi → bù bằng rolling deploy, feature flag, migration hai bước.
- Chỉ tách thêm khi có tín hiệu đo được (bảng ở mục 9.6): reporting khi bản sao quá tải, hr khi bán riêng gói lương, Kafka khi từ 3 service cần chung luồng sự kiện lớn.
