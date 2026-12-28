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

## Cập nhật 2026-12-08: cài đặt quản lý vai trò, giao vai trò và tách nhiệm

Phần cài đặt nằm ở `vn.mep.platform.internal.iam` (thực thể gắn `@AuditTrail`, `AccessService`, `AccessController`, `DefaultRoleProvisioner`). Các điểm cài đặt đã quyết thêm, không đổi bốn quyết định trên:

- **`plt.app_user.id` là `sub` của Keycloak.** `BaseEntity` dùng bộ sinh id riêng (`@UuidV7Generated`) giữ id đã đặt thay vì cấp id mới; thực thể có id từ nơi khác gọi `assignId` ở hàm dựng. Lõi không tạo tài khoản Keycloak (điểm chưa chốt "Quản trị doanh nghiệp tạo người dùng"): `POST /api/users` đăng ký hồ sơ cho tài khoản đã có, `userId` do người gọi cung cấp. Không tạo hồ sơ tự động ở lần đăng nhập đầu: người chưa được đăng ký thì không có quyền, đúng ý "chưa có hồ sơ thì không có quyền nào".
- **Quyền vai trò sửa bằng `PUT` thay nguyên tập.** Tập quyền là các dòng `role_permission` (thực thể riêng, mỗi thay đổi một dòng nhật ký), nên sửa quyền mà không đổi dòng `role` vẫn tăng `version` của vai trò (`OPTIMISTIC_FORCE_INCREMENT`) để `ETag` đổi theo. Không xóa được vai trò còn đang giao.
- **Cảnh báo tách nhiệm (mục 10.3) làm lúc giao vai trò và lúc đổi quyền của vai trò đang có người giữ.** `DutyPairs` là bảng năm cặp (sửa tài khoản ngân hàng nhà cung cấp với duyệt thanh toán, đơn mua với nhập kho, kho với ghi sổ kế toán, tính lương với duyệt lương, quỹ tiền mặt với đề nghị chi); mỗi cặp có hai phía, người giữ quyền ở cả hai phía là xung đột. Xung đột tính theo **quyền hiệu lực của người đó từ mọi lần giao vai trò, bỏ qua phạm vi đơn vị** (thận trọng hơn là tính theo từng đơn vị). Cặp đầu của mục ("lập và duyệt chính chứng từ đó") không nằm trong bảng: khung chứng từ đã chặn cứng lúc duyệt (ADR 0017).
- **Xung đột bị từ chối `MEP-PLT-DUTY-CONFLICT` (422, liệt kê từng cặp ở `errors[]`) trừ khi người gọi giữ `platform.user-role:approve` và gửi kèm `exception.reason`.** Quyền này là quyền nhạy cảm riêng, vai trò mẫu Giám đốc giữ nó. Ngoại lệ ghi vào `plt.duty_exception` (chỉ thêm dòng: ai xác nhận, lúc nào, lý do, cặp nào). Ngoại lệ gắn với **lần giao vai trò làm phát sinh nó** (`user_role_id`): thu hồi lần giao đó thì ngoại lệ hết tác dụng nhưng dòng vẫn ở lại cho kiểm toán; giao lại thì phải xác nhận lại. Cặp đã có ngoại lệ còn hiệu lực thì giao thêm vai trò cùng phía không hỏi lại.
- **Mã quyền trong `DutyPairs` là mã dự kiến** của chức năng chưa làm (thanh toán, kho, bút toán, lương, quỹ). Module làm chức năng đó phải dùng đúng mã hoặc sửa bảng cùng migration thêm quyền (điểm chưa chốt ở `.claude/CLAUDE.md`). Quyền chưa có trong danh mục thì không ai giữ được nên cặp chưa có tác dụng.
- **Vai trò mẫu (`DefaultRoleTemplates`, mười một vai trò của mục 10.2)** chỉ gồm các mã quyền đã có trong danh mục; chức năng chưa làm thì vai trò vẫn được tạo, chưa có quyền tương ứng. `DefaultRoleProvisioner.provision()` tạo vai trò chưa có tên đó trong tenant hiện tại, chạy lại không tạo trùng; việc gọi nó khi tạo tenant mới làm cùng sổ tenant `plt.tenant` (việc khác của GĐ 0), hiện chưa có chỗ gọi.
- **Giới hạn đã biết:** `org_unit_id` của lần giao chưa được kiểm có thật (`md.org_unit` chưa có và `platform` không phụ thuộc `masterdata`); sẽ đảo phụ thuộc khi dữ liệu chủ có tổ chức. (Đã gỡ ở mục "Cập nhật 2026-12-10" cuối file.)
- Mã lỗi mới nhóm `PLT` (`AccessErrorCode`, tám mã) ở [docs/api/ma-loi.md](../api/ma-loi.md).

## Cập nhật 2026-12-10: quyền sửa tham số pháp lý bị gỡ

[ADR 0027](0027-tham-so-phap-ly-chi-ben-van-hanh-ghi.md): `plt.legal_param` dùng chung mọi tenant nên quyền `platform.legal-param:update` ở danh sách quyền nhạy cảm trên đã bị gỡ khỏi `plt.permission`; tenant chỉ đọc (`platform.legal-param:read`), bên vận hành thêm dòng bằng `operator.legal-param:create` ngoài danh mục.

## Cập nhật 2026-12-10: phạm vi đơn vị được kiểm có thật (ADR 0028)

`md.org_unit` đã có ([ADR 0028](0028-du-lieu-chu-md.md)). `AccessService.assignRole` kiểm `org_unit_id` là một đơn vị đang dùng của tenant qua interface `platform.kernel.OrgUnitDirectory` do `masterdata` cài (đảo phụ thuộc: `platform` vẫn không phụ thuộc `masterdata`); không có hoặc đã ngừng dùng thì 422 `MEP-PLT-ORG-UNIT-NOT-FOUND`, nên `AccessErrorCode` có chín mã. Đơn vị ngừng dùng sau khi đã giao không làm mất vai trò đã giao (xem Hệ quả của ADR 0028).

## Cập nhật 2026-12-28: ai được quản trị (giao diện C1 lát 3)

Ba lỗ hổng tìm ra khi làm màn hình quản trị, vá ở `AdminGuard` (`internal.iam`):

- **Quyền quản trị phải giao ở toàn doanh nghiệp.** Tạo và sửa người dùng, vai trò, việc giao vai trò, luồng duyệt, cài đặt chung và yêu cầu tài khoản đòi quyền có `org_unit_id` trống. Giao ở một đơn vị thì xem được, ghi là `403 MEP-API-FORBIDDEN`. Trước đây quản trị một chi nhánh giao được quyền ở mọi nơi.
- **Không tự nâng quyền.** Không tự giao vai trò cho mình, không thêm quyền vào vai trò mình đang giữ, khi doanh nghiệp còn người khác đang hoạt động làm được việc đó (`MEP-PLT-SELF-GRANT`). Chỉ có một quản trị thì vẫn tự làm được, vì chủ doanh nghiệp nhỏ thường vừa quản trị vừa là Giám đốc.
- **Luôn còn một người quản trị.** Quản trị là người đang hoạt động, giữ ở toàn doanh nghiệp đủ `platform.user:read`, `platform.role:read`, `platform.user-role:create`. Thu hồi vai trò, đổi quyền của vai trò, vô hiệu hóa hay khóa người dùng mà không còn ai như vậy là `MEP-PLT-LAST-ADMIN`. Các việc này xếp hàng bằng khóa advisory theo doanh nghiệp.

Vai trò mẫu Giám đốc thêm bốn quyền xem (người dùng, vai trò, việc giao vai trò, cài đặt), vì không xem được thì không xác nhận được ngoại lệ tách nhiệm. `GET /api/duty-exceptions` liệt kê các lần xác nhận đó, dùng quyền `platform.separation-exception:read`.

**Giới hạn:** hai người thông đồng vẫn nâng quyền cho nhau được. Nhật ký thay đổi ghi lại, còn màn hình xem nhật ký để việc riêng.
