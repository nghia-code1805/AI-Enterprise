# ADR 0072: Tìm theo chữ và tra tên dùng chung

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-28
- **Liên quan:** [mục 9.7](../spec/09-kien-truc.md), [10.1](../spec/10-phan-quyen.md); ADR 0001 (monolith theo module), 0014 (quy ước REST), 0028 (dữ liệu chủ); [bản yêu cầu giao diện](../phases/giao-dien/yeu-cau.md) LO-1 đến LO-3, Q-5 đến Q-8

## Bối cảnh

- Không danh sách nào của lõi nhận chữ để tìm. Mỗi lần lõi trả tối đa 200 dòng, nên giao diện không thể tải hết rồi tự lọc.
- Phần lớn API trả id của khách hàng, mặt hàng, kho, người dùng mà không kèm tên. Mỗi phân hệ một schema và không nối bảng chéo, nên thêm tên vào từng API nghĩa là hàng trăm chỗ gọi sang `MasterDataApi`.
- Người dùng thường gõ không dấu.

## Quyết định

1. **Tham số `q`** cho các danh sách cần tìm. Chữ gõ vào được bỏ dấu, đổi về chữ thường, tách theo khoảng trắng; dòng nào chứa **mọi** từ thì khớp. Tối đa 100 ký tự và 5 từ.
2. **Bỏ dấu bằng hàm SQL của ta** `plt.fold(text)`, bất biến (`immutable`), dùng `normalize`, `lower`, `translate`. Bảng danh mục có cột sinh sẵn `search_text`; chứng từ tìm theo số và diễn giải trong khoảng ngày đang lọc.
3. **Không cài extension và không làm chỉ mục đặc biệt.** Thử trên PostgreSQL 17: một doanh nghiệp có 50.000 mặt hàng, tìm ba từ mất khoảng 18 ms.
4. **Tra tên bằng một API:** `GET /api/labels/{loại}?ids=…`, tối đa 100 id, trả id, mã, tên và dấu ngừng dùng. Id không có trong doanh nghiệp thì bỏ qua, không báo lỗi.
5. **Mỗi phân hệ cài cổng `LabelSource`** của `platform.kernel` cho loại nó làm chủ. `platform` gom lại, không biết bảng của ai.
6. **Ai cũng tra được** mã và tên trong doanh nghiệp của mình; riêng nhân viên cần `hr.employee:read`. API này không trả gì ngoài mã và tên.

Phương án đã loại:

- **Trả tên trong mọi API.** Hàng trăm chỗ sửa, và tên lặp lại ở từng dòng.
- **Extension `unaccent`, `pg_trgm`.** Chưa cần ở cỡ dữ liệu này, và thêm một thứ phải cài ở mọi máy chủ.
- **Máy tìm kiếm riêng** (Elasticsearch). Quá lớn so với nhu cầu.
- **Đòi quyền xem danh mục mới tra được tên.** Giám đốc và Thủ quỹ phải đọc chứng từ mà không có quyền xem một số danh mục.

## Hệ quả

- Được: màn hình nào cũng hiện tên bằng cùng một cách; thêm loại mới là thêm một bean.
- Mất: mỗi màn hình thêm một, hai lần gọi. Giao diện gom id và nhớ tên trong phiên nên phần lớn không phải gọi lại.
- Người dùng của doanh nghiệp đoán được id thì xem được tên khách hàng. Id là UUID nên không dò được theo thứ tự.
- Xem lại khi một doanh nghiệp có hơn khoảng 300.000 dòng ở một danh mục: lúc đó thêm chỉ mục `pg_trgm`.
