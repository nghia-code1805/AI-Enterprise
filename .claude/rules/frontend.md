---
paths:
  - "mep-web/**"
---

# Frontend mep-web (Angular)

`mep-web` chưa khởi tạo. Trước khi tạo project Angular: hỏi người dùng các lựa chọn chưa chốt (phiên bản Angular, thư viện UI, quản lý state, công cụ test) và ghi lại bằng ADR. Các quy ước đã chốt ở `mep-web/README.md`; tóm tắt:

- Gọi REST của core-api, xác thực JWT (OAuth2). Backend là nơi kiểm tra quyền cuối cùng; frontend chỉ ẩn/khóa thao tác theo quyền `chức-năng:hành-động` và phạm vi dữ liệu do backend cấp.
- Cập nhật bằng polling `GET /api/updates?since=<version>` mỗi 15 giây, ngừng hỏi khi tab bị ẩn. Không WebSocket/SSE (ADR 0007).
- Tiền VND hiển thị không có số lẻ; đơn giá, số lượng tối đa 4 số lẻ. Không tính tiền bằng số thực ở frontend — số liệu chốt luôn do backend trả về (giữ dạng chuỗi/decimal khi truyền).
- Chứng từ hiển thị theo vòng đời Nháp → Chờ duyệt → Đã duyệt → Đã ghi sổ; chứng từ đã ghi sổ không có nút sửa/xóa, chỉ có "Lập chứng từ đảo".
- **Hợp đồng API** ([ADR 0014](../../docs/adr/0014-quy-uoc-rest-api.md)): client TypeScript sinh từ `docs/api/openapi.json`, không viết tay kiểu dữ liệu của API. Lỗi đọc theo `code` của `ProblemDetail` ở [docs/api/ma-loi.md](../../docs/api/ma-loi.md) (cột "Giao diện nên"), không theo `detail`; hiển thị `traceId` cho người dùng đọc cho bộ phận hỗ trợ. Tiền và số lượng là **chuỗi** trong JSON (`"1250000"`, `"12.5000"`): giữ nguyên dạng chuỗi hoặc decimal, không `Number(...)`. Mỗi lần bấm gửi một `POST` sinh một `Idempotency-Key` (UUID) và gửi lại đúng khóa đó khi thử lại; sửa dữ liệu gửi `If-Match` bằng `ETag` của lần đọc trước, gặp 409 `MEP-API-CONFLICT` thì tải lại bản ghi, không tự ghi đè.
- Giao diện tiếng Việt; build riêng bằng npm, phát hành file tĩnh qua CDN.
