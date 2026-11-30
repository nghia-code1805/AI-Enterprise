---
paths:
  - "mep-integration/**"
  - "mep-contracts/**"
---

# integration-gateway và mep-contracts

Nguồn: mục 9.2, 9.4, 9.5; ADR 0001, ADR 0002.

## mep-integration

- Gateway **không ghi sổ sách** và không đọc/ghi database của lõi. Kết quả (số hóa đơn điện tử, trạng thái chuyển khoản…) gửi về bằng REST API của core-api.
- Không phụ thuộc mã của `mep-core`; chỉ dùng `mep-contracts`.
- Mọi lệnh nhận từ core-worker có header `Idempotency-Key` (`vn.mep.contracts.IntegrationHeaders`). Nhận lại cùng khóa thì trả kết quả cũ, không thực hiện lần hai.
- Gọi hệ thống ngoài: retry có giãn cách, giới hạn tốc độ, timeout rõ ràng. Nhà cung cấp lỗi thì chứng từ ở trạng thái "chờ phát hành", không báo lỗi cho người dùng nghiệp vụ.
- Giữ chứng thư số và bí mật kết nối ở cấu hình/kho bí mật, không trong code hay repo.
- Nhật ký gửi/nhận lưu ở database nhỏ riêng của gateway (sẽ thêm khi làm tích hợp).
- Vận hành (M6, [ADR 0019](../../docs/adr/0019-van-hanh-quan-sat-va-cong-quan-ly.md)): health, probe và `/actuator/prometheus` chỉ ở cổng quản lý `MEP_GATEWAY_MANAGEMENT_PORT` (8191, không token, không route ra ngoài); cổng ứng dụng 8190 không có actuator (403). `ManagementPortRules` của gateway là bản riêng (không phụ thuộc lõi) và phải giữ cùng hành vi với bản ở lõi: khớp theo cổng cục bộ, thất bại theo hướng đóng. Readiness chỉ là trạng thái tiến trình (gateway chưa có database). `GatewayStartupGuard` từ chối khởi động khi `MEP_GATEWAY_CLIENT_SECRET` rỗng hoặc là secret dev mà không có profile `dev`. Số liệu mang nhãn `application=mep-integration`, `role=gateway`. Gateway chưa có `TraceIdFilter` và chưa có valve `X-Forwarded-*`.
- Gói theo hệ thống ngoài: `einvoice` (NĐ 123/2020, sửa đổi bởi NĐ 70/2025), `bank`, `insurance`, `timeclock`.

## mep-contracts

- Java thuần: không Spring, không JPA. Chỉ record/hằng số dùng chung giữa lõi và gateway.
- Lõi và gateway triển khai riêng, nên thay đổi phải tương thích ngược: thêm trường mới được, không xóa/đổi nghĩa trường cũ trong cùng một lần phát hành.
- Tiền trong DTO là `BigDecimal`.
