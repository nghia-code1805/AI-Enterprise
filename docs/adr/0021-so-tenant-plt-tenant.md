# ADR 0021: Sổ tenant `plt.tenant`: đăng ký, trạng thái hoạt động và danh sách cho job

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-08
- **Liên quan:** [mục 9](../spec/09-kien-truc.md), [mục 5](../spec/05-phan-he.md), [ADR 0004](0004-multi-tenant-rls.md), [ADR 0011](0011-rls-bien-phien-va-role-database.md), [ADR 0013](0013-keycloak-xac-thuc-quyen-o-loi.md), [ADR 0016](0016-ham-security-definer-da-tenant.md), [ADR 0017](0017-co-che-nghiep-vu-dung-chung.md), [ADR 0020](0020-nguoi-dung-vai-tro-quyen-va-pham-vi-du-lieu.md)

## Bối cảnh

Đến nay `tenant_id` chỉ là một UUID trong token và trong các bảng: lõi không biết tenant nào có thật, tenant nào đang bị tạm ngưng, và không có danh sách tenant cho job chạy theo từng tenant. Checklist GĐ 0 đòi sổ tenant với ba việc: tạo doanh nghiệp thuê mới, trạng thái hoạt động kiểm ở mỗi request, và danh sách cho job. Ba ràng buộc quyết định cách làm:

- Mọi bảng chịu RLS theo `app.tenant_id` và `mep_app` không bỏ qua RLS (ADR 0011): chưa có tenant thì chưa có phạm vi để ghi vào; ai tạo tenant đứng ngoài mọi tenant.
- Người đứng ngoài mọi tenant là **bên vận hành SaaS**, không phải người dùng của một doanh nghiệp. Lõi chưa có khái niệm này; token dịch vụ (client credentials, `mep.security.service-clients`) là cửa duy nhất có sẵn không mang tenant (ADR 0013).
- Tên và trạng thái của doanh nghiệp là dữ liệu của chính doanh nghiệp đó: tenant này không được đọc tên tenant khác.

## Quyết định

**1. `plt.tenant` là bảng theo tenant, không phải bảng global: dòng của tenant có `id = tenant_id`.** Cột `tenant_id` luôn bằng `id` (ràng buộc `check`), policy RLS là policy chuẩn. Một tenant đọc được đúng dòng của mình (tên, trạng thái, gói) và không thấy dòng nào khác. Cột: `code` (mã ngắn duy nhất toàn hệ thống, chữ thường, số, gạch ngang), `name`, `status` (`ACTIVE` | `SUSPENDED`), `plan_code`, `initial_admin_id`/`initial_admin_name` (tài khoản Keycloak của quản trị viên đầu tiên, dùng một lần lúc khởi tạo), `provisioned_at` (đã khởi tạo xong), cộng cột chung. Không xóa tenant: ngừng dịch vụ là `SUSPENDED` (dữ liệu kế toán phải giữ theo [mục 12](../spec/12-luu-tru.md)).

**2. Ghi chéo tenant bằng hàm `SECURITY DEFINER` hẹp.** Đăng ký tenant, đổi trạng thái và liệt kê đều đứng ngoài phạm vi tenant nên không đi qua JPA. Làm bốn hàm do `mep_cross_tenant` làm chủ ([ADR 0016](0016-ham-security-definer-da-tenant.md)): `plt.register_tenant`, `plt.set_tenant_status`, `plt.list_active_tenants`, `plt.list_tenants_to_provision`. Đây là hàm **ghi** đầu tiên của loại này (ADR 0016 chỉ có hàm liệt kê và xóa theo hạn): ngoại lệ có chủ ý vì `with check` của RLS không cho `mep_app` thêm dòng của tenant chưa có, và vẫn giữ nguyên tinh thần của ADR 0016 (mỗi hàm làm đúng một việc, thu quyền của PUBLIC, `search_path` cố định, chỉ trả id hoặc số đếm). Mỗi lần đăng ký hoặc đổi trạng thái ghi thêm một dòng vào `plt.tenant_event` (chỉ thêm dòng: loại sự kiện, người thực hiện dạng chữ, lý do), vì `@AuditTrail` không bắt thay đổi qua SQL.

**3. Bên vận hành đi qua token dịch vụ với quyền `operator.*`, tách khỏi danh mục quyền của tenant.** `POST /api/operator/tenants` (đăng ký), `POST /api/operator/tenants/{id}/suspend` và `/reactivate`. Quyền kiểm ở service bằng `operator.tenant:create` và `operator.tenant:update`, chỉ cấp được cho client dịch vụ qua `mep.security.service-clients` (ví dụ client `mep-ops` do đội vận hành tạo ở Keycloak): các mã này **không** có trong `plt.permission`, nên không vai trò nào của tenant giữ được; service còn từ chối principal không phải `ServiceClient`. `PermissionCatalogIT` miễn tiền tố `operator.` ở chiều "mã trong code phải có trong danh mục" và kiểm chiều ngược lại. Đăng ký trùng `code` là 409 nên gửi lại an toàn (client dịch vụ không có `Idempotency-Key`, ADR 0014). Realm dev chưa có client `mep-ops`: hướng dẫn tạo ở `docs/ops/trien-khai.md`.

**4. Khởi tạo tenant là việc của worker, chạy lại được.** Đăng ký chỉ ghi dòng `ACTIVE` chưa khởi tạo. Job `tenant-provisioning` (profile `worker`, ShedLock) đọc `plt.list_tenants_to_provision`, rồi **mỗi tenant một transaction** dưới `WorkerScope.callInTenant`: tạo mười một vai trò mẫu (`DefaultRoleProvisioner`, ADR 0020), nếu có `initial_admin_id` thì đăng ký hồ sơ người dùng đó và giao vai trò "Quản trị doanh nghiệp" toàn tenant, rồi đặt `provisioned_at`. Lỗi một tenant không chặn tenant khác; tenant lỗi được thử lại ở lần chạy sau. Không có quản trị viên đầu tiên thì tenant vẫn khởi tạo xong nhưng chưa ai quản trị được: bên vận hành phải kèm `adminUserId` khi đăng ký (cách tạo tài khoản Keycloak cho nó vẫn là điểm chưa chốt "Quản trị doanh nghiệp tạo người dùng").

**5. Trạng thái kiểm ở mỗi request bằng cache ngắn.** `TenantContextFilter`, sau khi đặt `TenantContext`, hỏi `TenantStatusChecker`: tenant không có dòng hoặc `SUSPENDED` thì trả 403 `MEP-PLT-TENANT-INACTIVE` (một mã cho cả hai trường hợp, không lộ tenant có tồn tại hay không) và không chạy tiếp. Trạng thái `ACTIVE` giữ trong cache `mep.tenant.status-cache-ttl` (mặc định 30 giây, `Caffeine`); trạng thái không có dòng không được nhớ, để tenant vừa đăng ký dùng được ngay. Tạm ngưng vì vậy có hiệu lực chậm nhất bằng chừng đó cộng thời gian của request đang chạy (nhanh hơn 330 giây của token, mục 10.5); bản api xử lý lệnh tạm ngưng còn xóa cache của chính nó. Tenant chưa đăng ký bị từ chối, nên môi trường dev đăng ký hai tenant mẫu A và B lúc khởi động (`DevTenantSeeder`, profile `dev`) và test đăng ký cùng hai tenant đó bằng migration của test. Token dịch vụ không có tenant nên không qua bước này.

**6. Danh sách cho job.** `TenantDirectory.activeTenantIds(sau, lô)` (phân trang khóa theo id, chỉ tenant `ACTIVE`) là nguồn duy nhất để job nghiệp vụ chạy theo từng tenant; job tự mở `WorkerScope.callInTenant` cho từng id. Tenant tạm ngưng không được job chạm tới. Outbox của tenant tạm ngưng vẫn được xử lý như cũ (sự kiện đã commit là việc đã xảy ra); xem lại khi có nhu cầu dừng hẳn.

**7. Tên tenant lên giao diện.** `GET /api/me` thêm `tenantName` (từ dòng `plt.tenant` của người dùng); header của `mep-web` hiện tên thay UUID rút gọn, chốt điểm "Tên tenant trên giao diện" của `.claude/CLAUDE.md` và quyết định 14 của [ADR 0018](0018-frontend-angular-mep-ui.md).

Phương án đã loại:

- **Bảng global** (như `plt.permission`): `mep_app` đọc được tên và gói của mọi khách hàng, một lỗi truy vấn là lộ danh sách khách. Bảng theo tenant tốn thêm hàm `SECURITY DEFINER` cho phần vận hành, nhưng giữ cách ly ở database.
- **Tạo tenant bằng JPA dưới `TenantContext.runAs(tenantMới)`:** chỉ filter bảo mật và lớp worker được mở phạm vi tenant (`TENANT_SCOPE_ONLY_IN_ENTRY_POINTS`); mở thêm cho controller vận hành là nới quy tắc cách ly.
- **Cấp `operator.*` qua `plt.permission`:** vai trò của tenant nhận được quyền tạo tenant, nghĩa là quản trị doanh nghiệp tự tạo được tenant khác.
- **Kiểm trạng thái bằng claim của token:** hiệu lực tạm ngưng bằng thời sống của token (đến 330 giây) và phải đổi Keycloak mỗi lần ngưng.

## Hệ quả

- Mọi request của người dùng có thêm một lần đọc `plt.tenant` mỗi 30 giây mỗi tenant mỗi tiến trình api (cache).
- Tenant mới chưa dùng được đầy đủ cho tới khi worker khởi tạo xong (vai trò mẫu, quản trị viên đầu tiên): job chạy theo `mep.jobs.tenant-provisioning.cron` (mặc định mỗi phút); phải có ít nhất một bản core-worker.
- Thay đổi ghi chéo tenant không có trong `plt.audit_log` mà ở `plt.tenant_event`; việc đặt `provisioned_at` của worker đi qua JPA nên có trong `audit_log`.
- Bên vận hành cần một client Keycloak dịch vụ (`mep-ops`) và dòng cấu hình `mep.security.service-clients`; chưa có giao diện vận hành.
- Chưa làm: gói thuê bao với hạn mức (`plan_code` mới là nhãn), đổi tên hay đổi gói tenant, cổng self-service đăng ký, danh sách tenant cho bên vận hành (hàm liệt kê chỉ trả id).
- `mep_app` được `execute` hai hàm ghi sổ, nên một đường code của ứng dụng bị chiếm (SQL injection ở request của một tenant) tạo được tenant hay tạm ngưng được tenant khác nếu gọi hàm ngoài transaction. Hai hàm từ chối khi `app.tenant_id` đã đặt (lời gọi trong transaction của tenant, mọi đường `@Transactional` của request người dùng) nên chặn phần lớn trường hợp; câu lệnh tự commit không có biến phiên thì không bị chặn. Đây là giới hạn đã biết, cùng loại với hệ quả của ADR 0016; muốn đóng hẳn thì cho hàm kiểm một bí mật hay một role riêng của bên vận hành (chưa làm).
- Quyền ghi trực tiếp của `mep_app` trên `plt.tenant` chỉ còn `update` bốn cột (`provisioned_at, version, updated_at, updated_by`) cho việc đánh dấu khởi tạo; mọi thay đổi trạng thái đi qua hàm và để lại `plt.tenant_event`.
- Đăng ký thành công nhưng mất phản hồi: lần gửi lại ra 409 `MEP-PLT-TENANT-CODE-TAKEN` không kèm `id`, và chưa có API tra tenant theo mã; bên vận hành tìm `id` ở `plt.tenant_event` hoặc log. Hướng sửa: cho yêu cầu mang `id` do bên vận hành sinh (cùng `id` và mã thì trả lại kết quả cũ).
- Quản trị viên đầu tiên có `id` đã là hồ sơ của một tenant khác (`app_user.id` là khóa chính toàn bảng) thì tenant mới không khởi tạo xong: job `tenant-provisioning` ghi `FAILED` mỗi lần chạy (cảnh báo `JobFailing`) cho tới khi bên vận hành tạm ngưng tenant đó (tenant tạm ngưng không được khởi tạo) và đăng ký lại bằng tài khoản khác. Chưa có API sửa `initial_admin_id`.
- Xem lại khi có nhu cầu database riêng cho khách lớn (mục 9): `plt.tenant` phải đi cùng bản đồ tenant → database.
