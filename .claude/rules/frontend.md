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
- Giao diện tiếng Việt; build riêng bằng npm, phát hành file tĩnh qua CDN.
