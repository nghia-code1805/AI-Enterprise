# ADR 0012: Nhân dùng chung đặt trong `platform`, mở bằng named interface `kernel`

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-11-22
- **Liên quan:** [kế hoạch base BE + FE](../superpowers/specs/2026-11-22-base-be-fe-design.md) (mốc M2; bảng quyết định ghi số 0013, nhưng ADR đánh số theo thứ tự viết nên là 0012), [ADR 0001](0001-modular-monolith-va-integration-gateway.md), [ADR 0010](0010-khoa-chinh-uuidv7-va-tenant-id-uuid.md), [ADR 0011](0011-rls-bien-phien-va-role-database.md), [mục 9.3](../spec/09-kien-truc.md)

## Bối cảnh

Mọi thực thể và mọi transaction cần chung vài kiểu nhỏ: ngữ cảnh tenant và người dùng (`TenantContext`), lớp nền thực thể (`BaseEntity`, `TenantEntity`). Quy tắc module ([CLAUDE.md](../../CLAUDE.md)) chỉ cho module khác dùng `XxxApi` ở gói gốc và gói `events`, không chạm `internal`, nên các kiểu này chưa có chỗ đặt hợp lệ. Hai hướng loại trừ:

- Đặt vào `mep-contracts`: module đó là Java thuần, `maven-enforcer-plugin` cấm Spring ([ADR 0009](0009-rao-chan-chat-luong-tu-dong.md)), mà `BaseEntity` dùng annotation JPA, Hibernate và Spring Data.
- Thêm một module Maven riêng (ví dụ `mep-kernel`): thêm ranh giới build cho vài kiểu nhỏ, trong khi chúng gắn chặt với `platform` (tenant, người dùng).

## Quyết định

- Các kiểu dùng chung nằm trong gói `vn.mep.platform.kernel` của module `platform`, khai báo `@NamedInterface("kernel")` ở `package-info.java`. Hiện có `TenantContext`, `BaseEntity`, `TenantEntity`.
- Module nào cần dùng khai báo thêm `"platform :: kernel"` trong `allowedDependencies`, bên cạnh `"platform"` (gói gốc, `PlatformApi`): `masterdata` và `accounting` đã khai báo như vậy. Module chưa khai báo `allowedDependencies` thì chưa bị giới hạn; khi khai báo danh sách thì phải có dòng này nếu dùng kernel.
- **Không thêm module Maven.** Kernel vẫn nằm trong `mep-core`.
- Giữ kernel nhỏ và ổn định: chỉ kiểu mà mọi module cần, không chứa logic nghiệp vụ, không phụ thuộc `internal` của `platform`. Thứ gì cần ngoài tầm đó đi qua `PlatformApi`.

## Hệ quả

- `ModularityTests` vẫn chặn mọi truy cập vào `platform.internal`; chỉ `platform.kernel` được mở thêm. `platform` vẫn không phụ thuộc module nào.
- Kiểu trong kernel là API công khai của `platform` cho cả 10 module còn lại: đổi chữ ký là đổi cho tất cả, nên thêm kiểu vào kernel là một quyết định có cân nhắc, không phải chỗ chứa tiện ích chung.
- Mọi thực thể kế thừa `BaseEntity` hoặc `TenantEntity` nên có cùng khóa chính, khóa lạc quan, nhật ký tạo/sửa và kiểm tra tenant ở tầng ứng dụng ([ADR 0010](0010-khoa-chinh-uuidv7-va-tenant-id-uuid.md)).
- Nếu sau này tách một module thành service ([mục 9.6](../spec/09-kien-truc.md)), kernel là phần phải nhân bản hoặc chuyển thành thư viện dùng chung; ADR mới quyết lúc đó.
