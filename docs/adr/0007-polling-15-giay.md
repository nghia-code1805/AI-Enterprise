# ADR 0007: Cập nhật giao diện bằng polling 15 giây, không dùng WebSocket/SSE

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-11-21
- **Liên quan:** [mục 9.7](../spec/09-kien-truc.md#97-thời-gian-thực-độ-trễ-tối-đa-1020-giây)

## Bối cảnh

Người dùng chấp nhận dữ liệu hiển thị chậm tối đa 10–20 giây (thông báo chờ duyệt, trạng thái hóa đơn điện tử, tiến độ lệnh sản xuất). Kiểm tra lúc ghi (giữ hàng, hạn mức công nợ, cấp số chứng từ) phải đúng tức thời.

## Quyết định

- Frontend gọi `GET /api/updates?since=<version>` mỗi 15 giây; endpoint chỉ so số phiên bản, trả rỗng khi không có gì mới; ngừng hỏi khi tab bị ẩn.
- Kiểm tra lúc ghi dùng khóa dòng (`SELECT … FOR UPDATE`) trong transaction.
- Dashboard đọc bản sao chỉ đọc, cache 15 giây.
- Không dùng WebSocket, SSE, LISTEN/NOTIFY. Màn hình nào cần dưới 5 giây thì chỉ chuyển riêng màn hình đó sang SSE.

## Hệ quả

- 500 người dùng đồng thời ≈ 33 request/giây — nhẹ với 2 bản core-api; load balancer và rolling deploy không phải giữ kết nối dài.
