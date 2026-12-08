# ADR 0020: Người dùng, vai trò, quyền và phạm vi dữ liệu ở lõi

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-08
- **Liên quan:** [mục 10.1–10.3](../spec/10-phan-quyen.md), [ADR 0013](0013-keycloak-xac-thuc-quyen-o-loi.md), [ADR 0004](0004-multi-tenant-rls.md), [ADR 0011](0011-rls-bien-phien-va-role-database.md), [ADR 0017](0017-co-che-nghiep-vu-dung-chung.md), [quy ước database](../db/quy-uoc.md)

## Bối cảnh

ADR 0013 chốt Keycloak chỉ xác thực, còn quyền nghiệp vụ và phạm vi dữ liệu ở lõi, và để lại việc cài đặt cho GĐ 0: base chỉ có `StaticPermissionResolver` đọc `mep.security.static-grants` (dev/test), mỗi quyền áp cho toàn tenant. Mục 10.1 nêu bốn bảng `plt.permission, role, role_permission, user_role` nhưng chưa nói ba điều cần quyết trước khi viết migration:

- bảng `permission` có `tenant_id` không (mã quyền do code định nghĩa, không do tenant đặt, nhưng tập quyền của vai trò do tenant cấu hình);
- lần giao vai trò áp cho cả tenant thì ghi thế nào (Giám đốc, Quản trị doanh nghiệp, Kế toán trưởng không gắn với đơn vị nào);
- bộ hành động của mã quyền: mục 10.1 liệt kê xem, tạo, sửa, duyệt, hủy, xuất file, còn dữ liệu dev dùng thêm `edit`, `post`, `manage`, `close`.

Người dùng đã duyệt mô hình bốn sơ đồ ngày 2026-12-08; ADR này ghi lại ba quyết định trên và hình dạng bảng đi kèm.

## Quyết định

**1. `plt.permission` là bảng global; `plt.role`, `plt.role_permission`, `plt.user_role` thuộc từng tenant.**

- `plt.permission(id, code, module, function, action, sensitive, description)`: không có `tenant_id`, không RLS, đánh dấu `global:` theo `docs/db/quy-uoc.md`. `code` duy nhất, đúng dạng `<module>.<chức năng>:<hành động>`. Mã quyền đi cùng code (`@PreAuthorize`), nên thêm quyền mới bằng migration. `mep_app` chỉ `select` trên bảng này, `mep_owner` ghi.
- `plt.app_user(id, tenant_id, …)`: `id` bằng claim `sub` (không sinh mới), có RLS. Là hồ sơ ở lõi của tài khoản Keycloak; tài khoản có trong Keycloak mà chưa có dòng này thì không có quyền nào.
- `plt.role(id, tenant_id, name, …)`: vai trò do tenant tự cấu hình; mười một vai trò mẫu của mục 10.2 là dữ liệu khởi tạo cho tenant mới, không phải hằng trong code.
- `plt.role_permission(tenant_id, role_id, permission_id)`: khóa ngoại ghép về `role`; khóa ngoại sang `permission` là khóa ngoại sang bảng dùng chung nên không cần ghép.
- Cả bốn bảng của tenant có RLS đủ bộ, và đổi vai trò hay quyền ghi nhật ký bằng `@AuditTrail`.

**2. `plt.user_role(id, tenant_id, user_id, role_id, org_unit_id)` với `org_unit_id` được để trống; để trống nghĩa là toàn tenant.**

- Khớp `PermissionGrant.orgUnitId` ở lõi (null là toàn tenant, đã có từ base).
- Khóa duy nhất `(tenant_id, user_id, role_id, org_unit_id)` dùng `nulls not distinct`, để hai dòng "toàn tenant" của cùng người và vai trò không cùng tồn tại.
- `org_unit_id` trỏ `md.org_unit` mà không có khóa ngoại (không khóa ngoại chéo schema); kiểm đơn vị có thật và cùng tenant ở service lúc giao vai trò.
- Phạm vi chỉ thu hẹp dữ liệu, không bao giờ mở thêm quyền. Chỗ duy nhất tính phạm vi từ các lần giao vai trò là một lớp của `platform` (làm cùng với việc giao vai trò); truy vấn của module lọc qua đó, không tự viết `where org_unit_id …`.

**3. Bộ hành động của mã quyền: bảy hành động cố định cộng `reopen`.**

- `read`, `create`, `update`, `approve`, `cancel`, `export` (mục 10.1) và `post` (ghi sổ, tách khỏi `approve` vì mục 10.3 tách "giữ kho" khỏi "ghi sổ"), cộng `reopen` (mở lại kỳ đã khóa; khác `update` về bản chất và sẽ cần MFA riêng).
- `edit` đổi thành `update` (mã mẫu của test `tst.voucher:edit` thành `tst.voucher:update`); `manage` và `close` bỏ, vì mỗi cái gộp nhiều việc (tạo, sửa, vô hiệu hóa người dùng; khóa kỳ). Mã cũ thay bằng mã tách riêng: `platform.user:manage` thành `platform.user:create` và `platform.user:update`; `accounting.period:close` thành `accounting.period:approve` (khóa kỳ là một lần duyệt của kế toán trưởng).
- Quyền nhạy cảm là chức năng riêng với `read` hoặc `update` (`hr.salary:read`, `inventory.cost:read`, `purchasing.price:read`, `masterdata.supplier-bank-account:update`, `platform.legal-param:update`, `accounting.period:reopen`), không phải hành động đặc biệt. Cột `sensitive` của `plt.permission` đánh dấu chúng cho báo cáo rà soát hằng quý và cho việc đòi MFA sau này.
- Quyền vận hành toàn SaaS (`platform.actuator:read`) không thuộc danh mục theo tenant; bỏ khỏi dữ liệu dev vì từ M6 nó không mở được gì.
- Một test (`PermissionCatalogIT`) giữ danh mục khớp code: mọi mã trong `hasAuthority('…')` của code chính phải có dòng trong `plt.permission`, và mọi dòng phải đúng mẫu mã quyền và dùng một trong tám hành động trên.

**4. Nạp quyền.** `DatabasePermissionResolver` đọc `user_role → role → role_permission → permission` của `(tenant, người dùng)`, trả `PermissionGrant(code, org_unit_id)`; người dùng chưa có dòng `plt.app_user` hoặc ở trạng thái `DISABLED` thì không có quyền nào (lõi chặn người nghỉ việc trong vòng 60 giây, sớm hơn hiệu lực khóa tài khoản ở Keycloak là 330 giây); `CachingPermissionResolver` giữ nguyên (60 giây). Nguồn cấu hình `static-grants` giữ cho profile `dev` và test, gộp hợp với nguồn bảng; môi trường thật không đặt `static-grants` (không chạy profile `dev`).

Phương án đã loại:

- `permission` theo tenant (có `tenant_id`): mỗi tenant mới phải nhân bản cả danh mục, và thêm quyền mới phải ghi vào mọi tenant.
- Dòng sentinel hay đơn vị gốc thay cho "toàn tenant": phải tạo và giữ đơn vị gốc cho mỗi tenant, và `null` đã có sẵn nghĩa đó ở `PermissionGrant`.
- Giữ `manage` và `close`: không kiểm toán được ai làm được việc gì cụ thể; khóa kỳ và mở lại kỳ không tách được quyền.

## Hệ quả

- GĐ 0 dựng các bảng ở trên cùng `DatabasePermissionResolver`; giao diện giao vai trò và luồng duyệt (`plt.approval_flow`, `approval_step`) là việc sau, ADR riêng nếu có quyết định mới. Các điểm chưa chốt còn lại: MFA theo vai trò, quản trị doanh nghiệp tạo người dùng, tách nhiệm người duyệt đã sửa (`.claude/CLAUDE.md`).
- Mã quyền dev/test đổi theo tám hành động; test mẫu `tst.voucher:edit` đổi thành `tst.voucher:update`.
- Bảng global ghi bằng migration: một dòng sai ảnh hưởng mọi tenant, nên danh mục có test khớp với code và `mep_app` không có quyền ghi.
- `org_unit_id` trống mở quyền trên toàn tenant: ai giao vai trò (kể cả quản trị doanh nghiệp) phải được ghi nhật ký, và cảnh báo xung đột tách nhiệm (mục 10.3) làm ở việc giao vai trò.
- Xem lại khi có tenant muốn tự định nghĩa quyền riêng (cần bảng quyền theo tenant) hoặc khi `user_role` đủ lớn để phạm vi đơn vị phải tính bằng bảng đóng (closure) của cây đơn vị.
