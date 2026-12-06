# mep-web (chưa khởi tạo)

Frontend Angular của MEP; build riêng bằng npm, phát hành dạng file tĩnh qua CDN ([mục 9.2](../docs/spec/09-kien-truc.md)). Sẽ khởi tạo khi backend GĐ 0 ổn định.

## Quy ước đã chốt trong đặc tả

- Gọi REST của core-api; xác thực bằng JWT (OAuth2, sau có thể thay bằng Keycloak khi khách cần SSO).
- Cập nhật dữ liệu bằng polling: `GET /api/updates?since=<version>` mỗi 15 giây; **ngừng hỏi khi tab bị ẩn**. Không dùng WebSocket/SSE ([ADR 0007](../docs/adr/0007-polling-15-giay.md)).
- Hiển thị tiền VND không có số lẻ; đơn giá, số lượng tối đa 4 số lẻ. Không tính tiền bằng số thực ở frontend — số liệu chốt luôn do backend trả về.
- Ẩn/khóa thao tác theo quyền `chức năng:hành động` (ví dụ `sales.order:approve`) và phạm vi dữ liệu do backend cấp; backend vẫn là nơi kiểm tra cuối cùng.
- Chứng từ hiển thị theo vòng đời Nháp → Chờ duyệt → Đã duyệt → Đã ghi sổ; chứng từ đã ghi sổ không có nút sửa/xóa, chỉ có "lập chứng từ đảo".
- Giao diện tiếng Việt.

## CSP và CSS quan trọng

Bản production được phục vụ với `script-src 'self'` (e2e dùng đúng chính sách này, xem `e2e/serve-dist.mjs`). Vì vậy `angular.json` đặt `optimization.styles.inlineCritical: false` ở cấu hình `production`: mặc định, bộ tối ưu (beasties) chèn CSS quan trọng vào `index.html` kèm một script nội tuyến đổi `media="print"` của stylesheet chính thành `all`; CSP chặn script đó nên CSS chính không bao giờ được áp và console báo vi phạm. Đừng bật lại `inlineCritical` nếu chưa đổi CSP (ví dụ thêm băm sha256 của script). Task 15 chép mục này vào ADR 0018.

## Khóa PrimeNG cục bộ

PrimeNG 22 theo giấy phép PrimeUI và cần khóa (Community hoặc Commercial). Không có khóa thì ứng dụng vẫn chạy nhưng PrimeNG ghi cảnh báo `[PrimeUI]` ở console và hiện biểu ngữ "Invalid PrimeUI License" ở góc màn hình.

- **Máy dev:** tạo `public/config.local.json` (file này bị `.gitignore` và `.prettierignore`, không bao giờ commit):

  ```json
  { "primeLicenseKey": "<khóa của bạn>" }
  ```

  Lúc khởi động giao diện đọc thêm `/config.local.json` (tùy chọn: không có file, 404 hay trả về trang HTML đều bỏ qua). File này **chỉ** được đặt `primeLicenseKey`; `apiBaseUrl`, `oidc` và mọi trường khác trong đó bị bỏ qua. Khóa trong file cục bộ thắng khóa trong `config.json`.
- **Production và các môi trường triển khai:** không dùng `config.local.json`; đặt `primeLicenseKey` vào `config.json` của môi trường (cấu hình chạy theo môi trường, không build lại).
- Đừng sửa `public/config.json` đã commit để đặt khóa: file được theo dõi nên dễ bị commit nhầm.
