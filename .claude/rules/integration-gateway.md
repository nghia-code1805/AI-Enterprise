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
- **Database riêng `mep_gateway`** (`infra/db/init/04-gateway.sql`, Flyway của gateway ở `db/gateway`, schema `gw`): việc đã nhận và nhật ký gửi/nhận `gw.exchange_log`. Nhận việc là ghi rồi trả 202; hệ thống ngoài được gọi sau, ngoài transaction, việc giữ bằng cách đẩy `next_attempt_at` tới hết hạn giữ.
- **Lỗi mập mờ không bao giờ thành kết quả `FAILED`** (ADR 0049): `FAILED` nghĩa là hệ thống ngoài chắc chắn chưa làm gì, lõi sẽ cho tạo việc mới. Timeout, mất kết nối, 5xx thì thử lại với **cùng khóa** cho tới khi biết chắc. Bản cài `EInvoiceProvider` mới phải chống trùng theo `requestId`, có test gọi lại cùng khóa.
- **Token vào** (`GatewaySecurityConfiguration`): chuỗi riêng cho `/api/integration/**`, chỉ nhận JWT có audience `mep-integration` và `azp` `mep-core-worker`; mọi đường khác vẫn đóng 403. Loại việc mới thêm ở `IntegrationJobTypes` (`mep-contracts`), gateway trả 422 cho loại chưa biết.
- `EInvoiceProviderGuard` từ chối khởi động khi không có đúng một nhà cung cấp, hoặc bản giả lập mà thiếu profile `dev`.
- Test: `*IT` (failsafe) dùng PostgreSQL Testcontainers (`EInvoiceGatewayIT`); test không Docker chạy với Flyway tắt và `mep.einvoice.provider=stub` (`src/test/resources/application.properties`).
- Vận hành (M6, [ADR 0019](../../docs/adr/0019-van-hanh-quan-sat-va-cong-quan-ly.md)): health, probe và `/actuator/prometheus` chỉ ở cổng quản lý `MEP_GATEWAY_MANAGEMENT_PORT` (8191, không token, không route ra ngoài); cổng ứng dụng 8190 không có actuator (403). `ManagementPortRules` của gateway là bản riêng (không phụ thuộc lõi) và phải giữ cùng hành vi với bản ở lõi: khớp theo cổng cục bộ, thất bại theo hướng đóng. Readiness chỉ là trạng thái tiến trình (database hỏng thì core-worker nhận 5xx và gửi lại sau). `GatewayStartupGuard` từ chối khởi động khi `MEP_GATEWAY_CLIENT_SECRET` rỗng hoặc là secret dev mà không có profile `dev`. Số liệu mang nhãn `application=mep-integration`, `role=gateway`. Gateway chưa có `TraceIdFilter` và chưa có valve `X-Forwarded-*`.
- Gói theo hệ thống ngoài: `einvoice` (NĐ 123/2020, sửa đổi bởi NĐ 70/2025), `bank`, `insurance`, `timeclock`.

## mep-contracts

- Java thuần: không Spring, không JPA. Chỉ record/hằng số dùng chung giữa lõi và gateway.
- Lõi và gateway triển khai riêng, nên thay đổi phải tương thích ngược: thêm trường mới được, không xóa/đổi nghĩa trường cũ trong cùng một lần phát hành.
- Tiền trong DTO là `BigDecimal`.
