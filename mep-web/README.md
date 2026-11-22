# mep-web (chưa khởi tạo)

Frontend Angular của MEP; build riêng bằng npm, phát hành dạng file tĩnh qua CDN ([mục 9.2](../docs/spec/09-kien-truc.md)). Sẽ khởi tạo khi backend GĐ 0 ổn định.

## Quy ước đã chốt trong đặc tả

- Gọi REST của core-api; xác thực bằng JWT (OAuth2, sau có thể thay bằng Keycloak khi khách cần SSO).
- Cập nhật dữ liệu bằng polling: `GET /api/updates?since=<version>` mỗi 15 giây; **ngừng hỏi khi tab bị ẩn**. Không dùng WebSocket/SSE ([ADR 0007](../docs/adr/0007-polling-15-giay.md)).
- Hiển thị tiền VND không có số lẻ; đơn giá, số lượng tối đa 4 số lẻ. Không tính tiền bằng số thực ở frontend — số liệu chốt luôn do backend trả về.
- Ẩn/khóa thao tác theo quyền `chức năng:hành động` (ví dụ `sales.order:approve`) và phạm vi dữ liệu do backend cấp; backend vẫn là nơi kiểm tra cuối cùng.
- Chứng từ hiển thị theo vòng đời Nháp → Chờ duyệt → Đã duyệt → Đã ghi sổ; chứng từ đã ghi sổ không có nút sửa/xóa, chỉ có "lập chứng từ đảo".
- Giao diện tiếng Việt.
