# ADR 0073: Mục lục chứng từ và hàng chờ duyệt

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-28
- **Liên quan:** [mục 10.3, 10.4](../spec/10-phan-quyen.md); ADR 0017 (khung chứng từ), 0022 (luồng duyệt, tách nhiệm), 0023 (đăng nhập hai lớp), 0026 (ý kiến); [bản yêu cầu giao diện](../phases/giao-dien/yeu-cau.md) LO-4, LO-5, Q-10 đến Q-12

## Bối cảnh

- Có 36 loại chứng từ ở tám phân hệ, nằm ở 34 bảng (ba loại phiếu kho chung một bảng). Muốn biết "việc nào đang chờ tôi" phải hỏi từng bảng, mỗi 15 giây một lần cho mỗi người đang mở trang.
- API chứng từ không trả người lập, cấp duyệt hiện tại, hay người đang xem có được duyệt không. Các luật đó nằm trong `DocumentLifecycle` và chỉ chạy lúc bấm duyệt.
- Ngoài ra, dữ liệu chủ còn năm thứ cần duyệt: khách hàng, nhà cung cấp, liên kết bù trừ, đề nghị tăng hạn mức, đề nghị sửa thông tin đối tác.
- Chứng từ chỉ có số khi duyệt xong, nên trong hàng chờ không thể nhận ra bằng số.

## Quyết định

1. **Bảng `plt.document_index`**: mỗi chứng từ một dòng, gồm loại, id, đơn vị, ngày, số, trạng thái, diễn giải ngắn, đối tác, số tiền, người lập và các thông tin để chọn luồng duyệt.
2. **Khung chứng từ tự ghi bảng này** trong cùng transaction, bằng chính listener đang ghi lịch sử sửa. Phân hệ nghiệp vụ không gọi gì. Bảng chỉ để tra cứu: **không quyết định nghiệp vụ nào dựa vào nó**.
3. **Mỗi loại chứng từ khai mã chức năng** (`permissionBase()`, ví dụ `sales.order`). Quyền xem là `:read`, quyền duyệt là `:approve`. Một test so mã này với `@PreAuthorize` của service.
4. **Luật duyệt nằm một chỗ.** Phần xét "người này có duyệt được không" tách khỏi `DefaultDocumentLifecycle` thành một lớp dùng chung cho lúc bấm duyệt, cho hàng chờ và cho nút trên màn hình.
5. **Ba API:** hàng chờ của tôi `GET /api/approvals/inbox`; chứng từ của tôi `GET /api/documents/mine`; trạng thái duyệt của một chứng từ `GET /api/documents/{loại}/{id}/approval`.
6. **Dữ liệu chủ** góp vào hàng chờ qua cổng `ApprovalSource` của `platform.kernel`.
7. **Việc theo lịch `document-index-check`** mỗi đêm so bảng này với bảng gốc, sửa chỗ lệch và ghi số chỗ lệch vào nhật ký. Lần chạy đầu tiên sau khi nâng cấp cũng chính là lần nạp chứng từ cũ.

Phương án đã loại:

- **Hỏi lần lượt 34 bảng** mỗi khi mở trang: chậm dần theo số loại chứng từ, và mỗi loại mới phải nhớ thêm vào.
- **Phát sự kiện để worker ghi mục lục:** người vừa trình sẽ không thấy việc của mình trong vài giây, và worker tắt thì hàng chờ đứng.
- **Giao diện tự suy ra nút duyệt:** luật bị chép hai nơi và sẽ lệch.

## Hệ quả

- Được: một câu truy vấn cho mọi loại; liên kết giữa các chứng từ hiện được số thay cho id; loại chứng từ mới tự có mặt.
- Mất: mỗi lần lưu chứng từ thêm một lần ghi.
- Câu SQL sửa thẳng bảng chứng từ không cập nhật mục lục cho tới lượt so ban đêm. Quy tắc hiện nay đã cấm cách sửa đó.
- Số tiền của tạm ứng lương và bảng lương không chép vào mục lục.

## Cập nhật 2026-12-28 (khi code)

- Khóa chính của `plt.document_index` là id của chứng từ, theo quy ước mỗi bảng một cột `id uuid`.
- Lần nạp chứng từ cũ tự chạy khi core-worker mới khởi động lần đầu, không chờ tới đêm.
- Số tiền lương (bảng lương, tạm ứng) không được chép vào mục lục.
- Hàng chờ và nút duyệt đã lọc theo phạm vi đơn vị của quyền duyệt. Việc lõi từ chối khi bấm duyệt ngoài phạm vi làm theo ADR 0074.
