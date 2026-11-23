# ADR 0010: Khóa chính `uuid` v7 sinh ở ứng dụng, `tenant_id` kiểu `uuid`

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-11-22
- **Liên quan:** [kế hoạch base BE + FE](../superpowers/specs/2026-11-22-base-be-fe-design.md) (mốc M2; bảng quyết định ghi số 0009, nhưng ADR đánh số theo thứ tự viết nên là 0010), [ADR 0004](0004-multi-tenant-rls.md), [ADR 0005](0005-schema-va-flyway-theo-module.md), [quy ước database](../db/quy-uoc.md)

## Bối cảnh

Mọi bảng cần một kiểu khóa chính chung và một kiểu chung cho `tenant_id` trước khi có bảng `plt` đầu tiên ở GĐ 0. Đổi kiểu khóa sau khi có dữ liệu và khóa ngoại là việc rất tốn. Các ràng buộc:

- Khách lớn có thể chuyển sang database riêng ([ADR 0004](0004-multi-tenant-rls.md)); id không được đụng nhau khi gộp hay tách dữ liệu.
- Id xuất hiện trong URL và API; không nên lộ số lượng chứng từ hay khách hàng của một tenant.
- Module khác chỉ lưu id của nhau, không có khóa ngoại chéo schema, nên id phải duy nhất toàn hệ thống.
- PostgreSQL 17 chưa có hàm sinh UUID v7 sẵn.

## Quyết định

- **Khóa chính** của mọi bảng là cột `id uuid primary key`, **không có `default`**: ứng dụng sinh giá trị. Mọi thực thể kế thừa `BaseEntity` (`vn.mep.platform.kernel`) với `@UuidGenerator(style = UuidGenerator.Style.VERSION_7)`.
- **`tenant_id uuid not null`** ở mọi bảng nghiệp vụ; `TenantEntity` thêm cột này và gán từ `TenantContext` khi lưu.
- **Khóa lạc quan** là cột `version bigint not null`, ánh xạ bằng `@Version Long` (kiểu bọc, không dùng `long`).
- Các cột nhật ký tạo/sửa (`created_at`, `created_by`, `updated_at`, `updated_by`) đều `not null`, không có `default now()`: Spring Data auditing đặt theo bean `Clock` và `TenantContext`, nên test cố định được thời điểm và người dùng. Chi tiết cột ở [quy ước database](../db/quy-uoc.md).

## Hệ quả

- Không lộ số lượng bản ghi qua id; chuyển một tenant sang database riêng không phải đổi id hay khóa tham chiếu giữa các module.
- UUID v7 xếp theo thời gian (48 bit đầu là mili giây), nên chỉ mục B-tree của khóa chính gần như ghi tuần tự, ít phân mảnh hơn UUID v4 ngẫu nhiên. Đổi lại id chứa thời điểm tạo (đến mili giây); chấp nhận được vì không phải bí mật.
- Id lớn hơn `bigint` (16 byte so với 8 byte), mỗi chỉ mục và khóa ngoại tốn thêm chỗ.
- **Id chỉ có khi lưu.** Thực thể chưa lưu có `getId() == null`; chỗ nào bắt buộc đã lưu thì dùng `requireId()`. Có id ngay ở ứng dụng nên không cần gọi database để biết id trước khi ghi các dòng con.
- **`equals` theo id, `hashCode` theo lớp.** Hai thực thể bằng nhau khi cùng lớp thật và cùng id khác `null`; thực thể chưa lưu chỉ bằng chính nó. `hashCode` cố định theo lớp để không đổi khi id được cấp lúc lưu (thực thể đã nằm trong `HashSet` vẫn tìm thấy sau đó).
- **`@Version` kiểu `Long` để Spring Data nhận biết bản ghi mới.** Khi `version` là `null` thì thực thể là mới và `save` làm `persist`, ngược lại làm `merge`; `id` do Hibernate cấp lúc lưu nên không dùng được để nhận biết.
- Dữ liệu nạp sẵn bằng SQL (migration) phải tự đưa id vào vì cột không có `default`.
- Xem lại khi PostgreSQL có hàm sinh UUID v7 sẵn (bản 18) và có nhu cầu sinh id ở phía database.
