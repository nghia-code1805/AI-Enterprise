# ADR 0024: Tài khoản người dùng của tenant: hàng đợi yêu cầu, credential Keycloak chỉ ở `mep-ops`

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-09
- **Liên quan:** [mục 10.2 và 10.5](../spec/10-phan-quyen.md), [ADR 0013](0013-keycloak-xac-thuc-quyen-o-loi.md), [ADR 0020](0020-nguoi-dung-vai-tro-quyen-va-pham-vi-du-lieu.md), [ADR 0021](0021-so-tenant-plt-tenant.md), [ADR 0023](0023-bat-buoc-mfa-theo-quyen.md)

## Bối cảnh

Mục 10.2 cho "Quản trị doanh nghiệp" tạo người dùng. Tài khoản nằm ở Keycloak, `tenant_id` chỉ quản trị realm sửa được (ADR 0013), còn hồ sơ và quyền nằm ở lõi (ADR 0020). Dự kiến **30 tenant trong năm đầu**; đội vận hành nhận yêu cầu trong ngày (đã xác nhận).

Phương án cho lõi gọi Admin API của Keycloak bằng một client dịch vụ riêng (đặt `tenant_id` theo tenant của người gọi) bị **loại**. Lý do chính không phải "client đó mạnh" mà là hai điều:

- **Chiếm tài khoản.** Quản trị doanh nghiệp tạo được tài khoản mới nghĩa là kẻ chiếm một tài khoản quản trị (hay một lỗi ở lõi) tạo được tài khoản tùy ý, đặt vào tenant tùy ý, đăng nhập bằng chúng, và ngoài tầm với của RLS: RLS chỉ cách ly theo biến phiên do chính lõi đặt, nên một lõi bị chiếm đặt `app.tenant_id` thế nào cũng được.
- **Cửa hậu còn sống sau khi vá lõi.** Tài khoản đã tạo và mật khẩu đã đặt vẫn nằm ở Keycloak sau khi lỗ hổng của lõi được vá; credential của client ghi Keycloak, nếu từng bị lộ, cũng còn hiệu lực cho tới khi ai đó xoay nó. Vá lõi không thu hồi được những thứ này.

## Quyết định

**1. Credential ghi Keycloak chỉ nằm ở `mep-ops`**, công cụ của đội vận hành (ngoài lõi, ngoài giao diện của khách). Lõi không giữ credential ghi Keycloak và không gọi Admin API.

**2. Hàng đợi yêu cầu trong MEP.** Bảng `plt.account_request` (theo tenant, RLS đủ bộ): `id`, `tenant_id`, `request_type` (`CREATE_USER | DISABLE_USER`), `username`, `email`, `display_name`, `user_id` (id hồ sơ, với `DISABLE_USER`), `status` (`PENDING | CLAIMED | DONE | REJECTED`), người yêu cầu, người xử lý (`actor` của `mep-ops`), `keycloak_sub`, `reject_reason`, thời điểm các bước. Chỉ thêm và đổi trạng thái theo thứ tự (trigger chặn lùi).

- Quản trị doanh nghiệp gửi yêu cầu bằng `POST /api/account-requests` (một người) hoặc `POST /api/account-requests/import` nhận **thân `text/csv` thô** tối đa 1 MiB (cột `username,email,display_name`, mỗi dòng một yêu cầu, kết quả từng dòng trả về; **không dùng `multipart`**, vì `Idempotency-Key` đọc body trước controller). Quyền `platform.account-request:create|read` (nhạy cảm, MFA theo ADR 0023). Yêu cầu import tạo khi onboard tenant (tenant mới đã có quản trị viên đầu tiên theo ADR 0021) và khi thêm hàng loạt.
- `mep-ops` đọc hàng đợi qua API vận hành (token dịch vụ, `operator.account-request:read|process`, ngoài `plt.permission` như `operator.tenant:*`): `GET /api/operator/account-requests?status=PENDING`, rồi `POST …/{id}/claim` (đặt `CLAIMED`, một `mep-ops` một lần), tạo tài khoản ở Keycloak (đặt `tenant_id`, `username`, bắt buộc đổi mật khẩu và cấu hình OTP ở lần đăng nhập đầu), rồi `POST …/{id}/complete` kèm `keycloak_sub` hoặc `…/reject` kèm lý do.
- Đọc yêu cầu của mọi tenant và ghi trạng thái đứng ngoài phạm vi tenant, nên đi qua hàm `SECURITY DEFINER` của `mep_cross_tenant` như sổ tenant ([ADR 0021](0021-so-tenant-plt-tenant.md)); hàm liệt kê trả **cả họ tên và email** (dữ liệu cá nhân của tenant) vì `mep-ops` cần chúng để tạo tài khoản: ngoại lệ có chủ ý của quy tắc "chỉ trả id" ở ADR 0016, giới hạn ở yêu cầu `PENDING`/`CLAIMED`, bốn cột, lô tối đa 100, và `mep_app` không có quyền ghi trực tiếp lên bảng đổi trạng thái. Giới hạn đã biết như ADR 0021: một đường code bị chiếm gọi được hàm.
- **Tạo hồ sơ MEP do worker làm**, không phải controller vận hành (chỉ filter bảo mật và worker mở được phạm vi tenant): job `account-provisioning` (profile `worker`) đọc yêu cầu `DONE` chưa có hồ sơ, rồi mỗi yêu cầu một transaction dưới `WorkerScope.callInTenant` tạo `plt.app_user` (id = `keycloak_sub`, trạng thái `ACTIVE`) bằng `AccessService`. `DISABLE_USER` đặt hồ sơ `DISABLED` ngay ở lõi (quyền mất trong vòng cache 60 giây); `mep-ops` khóa tài khoản Keycloak song song (hiệu lực chậm nhất 330 giây, mục 10.5).
- Vai trò vẫn do quản trị doanh nghiệp giao ở MEP qua `/api/user-roles` (cảnh báo tách nhiệm của ADR 0020); hàng đợi chỉ lo tài khoản.

**3. Gom việc xác định tenant về một chỗ ngay bây giờ.** Hiện `tenant_id` được đọc ở `MepJwtAuthenticationConverter` (claim `tenant_id`). Tách thành `TenantResolver` (một lớp trong `internal.security`, nơi **duy nhất** biến claim của token thành `tenantId`, kèm kiểm dạng UUID và các thông báo lỗi hiện có). Mọi chỗ khác (kể cả test) lấy tenant từ `CurrentUser`/`TenantContext`, không đọc claim. Lý do: hướng nâng cấp ở mục 4 chỉ đổi một lớp.

**4. Hướng nâng cấp: Keycloak Organizations (phương án C).** Khi số khách lớn lên và đội vận hành thành nút thắt: mỗi tenant là một organization của Keycloak, quản trị tổ chức tự thêm thành viên, `tenant_id` suy ra từ organization (`TenantResolver` đọc claim của organization thay claim tay). **Điều kiện: Keycloak >= 26.7** (và đã thử nghiệm riêng: ai sửa được thuộc tính nào, phạm vi quyền của quản trị tổ chức, khóa tài khoản). Chưa làm; ghi ở bảng điểm chưa chốt không cần (đã có hướng và điều kiện ở đây).

## Hệ quả

- Không có credential ghi Keycloak trong lõi; một lõi bị chiếm không tạo được tài khoản. Đổi lại mỗi nhân viên mới cần `mep-ops` xử lý (cam kết trong ngày; 30 tenant nên khối lượng nhỏ) và có độ trễ giữa lúc yêu cầu và lúc đăng nhập được.
- `mep-ops` là một thành phần mới ngoài repo này (hoặc thư mục `mep-ops/` sau): chưa có trong phạm vi hiện tại, ghi như điều kiện triển khai ở `docs/ops/trien-khai.md`. Realm dev không có client này.
- Hai migration (bảng `account_request` và các hàm), hai job và ba nhóm API: mục riêng của GĐ 0 (checklist có dòng mới); điểm chưa chốt "Quản trị doanh nghiệp tạo người dùng" được xóa.
- Điểm chưa chốt mới: công nhân xưởng (MES) có tài khoản Keycloak riêng hay đăng nhập bằng tài khoản trạm cộng mã thẻ hoặc PIN trong MEP (ảnh hưởng số tài khoản, vòng đời và tách nhiệm ở xưởng); quyết khi làm MES (GĐ 3).

## Cập nhật 2026-12-10: cài đặt hàng đợi

Phần "Quyết định" mục 2 đã cài ở `vn.mep.platform.internal.account` (migration `V202612101200__plt_account_request.sql`). Chỗ cài đặt cụ thể hơn hoặc lệch nhẹ so với câu chữ ở trên:

- **Bảng:** thêm `claimed_by` (azp của client vận hành đã nhận, không phải người dùng), `claimed_at`, `completed_at` và `provisioned_at` (lúc job tạo xong hồ sơ). Ràng buộc `check` ghim hình dạng từng loại và từng trạng thái (ví dụ `DONE` của `CREATE_USER` phải có `keycloak_sub`, của `DISABLE_USER` thì không). Chỉ một yêu cầu mở cho mỗi tên đăng nhập (không phân biệt hoa thường) và mỗi người dùng cần khóa (chỉ mục duy nhất một phần). Trigger `plt.forbid_account_request_regression()` (`MEP05`) chặn lùi trạng thái.
- **Quyền ghi của `mep_app`:** chỉ `select`, `insert` và `update (provisioned_at, version, updated_at, updated_by)`; trạng thái đổi bằng bốn hàm `SECURITY DEFINER` (`list_open_account_requests`, `claim_`, `complete_`, `reject_account_request`, mỗi hàm từ chối khi `app.tenant_id` đã đặt, `42501`) và job tìm yêu cầu cần tạo hồ sơ bằng `list_account_requests_to_provision` (chỉ trả id và tenant). Hàm liệt kê trả chín cột (id, tenant, loại, tên đăng nhập, email, tên hiển thị, id hồ sơ, trạng thái, lúc gửi), không phải bốn: `mep-ops` cần id yêu cầu và loại để xử lý. Hàm báo xong và từ chối chỉ chấp nhận bên đã nhận (`claimed_by`); trả `0` khi sai trạng thái (thành 409 `MEP-PLT-ACCOUNT-REQUEST-INVALID-STATE`).
- **Phía doanh nghiệp:** `POST /api/account-requests` (một người), `POST /api/account-requests/disable` (khóa: hồ sơ `DISABLED` ngay, yêu cầu chờ `mep-ops` khóa tài khoản Keycloak; không tự khóa mình), `POST /api/account-requests/import` (thân `text/csv` thô, tối đa 500 dòng, mỗi dòng độc lập và có kết quả riêng `CREATED | INVALID | DUPLICATE | LIMIT`), `GET /api/account-requests[/{id}]`. Mỗi doanh nghiệp có tối đa `mep.account-requests.max-open` (mặc định 200) yêu cầu mở, để không làm ngập hàng đợi của bên vận hành (`MEP-PLT-ACCOUNT-REQUEST-LIMIT`). Quyền `platform.account-request:read|create` là quyền nhạy cảm, đã nằm trong vai trò mẫu Quản trị doanh nghiệp.
- **Phía vận hành:** `GET /api/operator/account-requests?status=&limit=` (tối đa 100, cũ nhất trước), `POST …/{id}/claim`, `…/complete` (thân `{"keycloakSub": …}`; bắt buộc khi tạo, phải trống khi khóa) và `…/reject` (thân `{"reason": …}`). Quyền `operator.account-request:read|process` do `mep.security.service-clients.mep-ops` khai; không nằm trong `plt.permission`, và mỗi phương thức gọi `Operators.requireOperator()`.
- **Job `account-provisioning`** tạo `plt.app_user` trực tiếp (như `TenantProvisioner`, không qua `AccessService` vì không có người dùng để kiểm quyền); hồ sơ đã có sẵn cùng id trong tenant thì chỉ đánh dấu xong; `sub` đã là hồ sơ của tenant khác thì yêu cầu đó lỗi, các yêu cầu còn lại vẫn chạy, lần chạy ghi `FAILED`. Gỡ yêu cầu lỗi cần người xử lý (xem `docs/ops/trien-khai.md`).
- **Điều đã chốt sau khi review cài đặt:**
  - Trigger `plt.guard_account_request_status()` chạy cả `before insert`: `mep_app` có `insert` trên mọi cột nên nếu không thì một đường code của lõi chèn thẳng dòng `DONE` kèm `keycloak_sub` tùy ý, và job tạo hồ sơ cho nó mà `mep-ops` chưa thấy yêu cầu nào. Dòng mới luôn `PENDING`.
  - Hàm báo xong từ chối (`MEP-PLT-ACCOUNT-REQUEST-ACCOUNT-TAKEN`, 409) khi `keycloakSub` đã là hồ sơ của **tenant khác**: id hồ sơ là khóa chính toàn bảng, nên nếu cho qua thì job `account-provisioning` lỗi mãi và dòng kẹt đứng đầu lô. Hồ sơ cùng id trong **cùng** tenant thì cho qua và job chỉ đánh dấu xong (kể cả khi hồ sơ đang `DISABLED`: người đó có tài khoản nhưng chưa có quyền cho tới khi quản trị doanh nghiệp kích hoạt lại, đó là việc của `PUT /api/users/{id}`).
  - Gửi và nhập yêu cầu lấy khóa advisory theo tenant (`pg_advisory_xact_lock`) trước khi đếm yêu cầu mở và kiểm trùng, vì mỗi `POST` chạy trong transaction READ COMMITTED riêng: không có khóa thì hai request đồng thời vượt được giới hạn `mep.account-requests.max-open` hoặc đụng chỉ mục duy nhất ra lỗi toàn vẹn thay vì `MEP-PLT-ACCOUNT-REQUEST-DUPLICATE`.
  - Tên hiển thị và email không được chứa ký tự điều khiển hay ký tự định dạng Unicode (xuống dòng, tab, NUL, đảo chiều chữ): ô CSV có nháy kép vẫn nhiều dòng được ở mức CSV nhưng bị dòng `INVALID` ở mức nghiệp vụ.
  - **Dữ liệu cá nhân:** `AccountRequest` gắn `@AuditTrail` nên tên đăng nhập, email và tên hiển thị vào `plt.audit_log` (chỉ thêm dòng, không có đường xóa, mục 12). Đây là chỗ duy nhất của lõi giữ email (`plt.app_user` không có cột email). Chấp nhận có chủ ý để biết ai đã xin tài khoản nào; nếu sau này phải xóa dữ liệu cá nhân theo yêu cầu của chủ thể thì cần ADR riêng (che trường trong nhật ký hoặc bỏ email khỏi nhật ký).
  - **Tên đăng nhập là duy nhất trong cả realm** `mep`, còn chỉ mục chỉ chặn trùng trong một tenant: hai tenant có thể cùng xin một tên, `mep-ops` từ chối ở bước tạo (lý do từ chối nên trung tính, đừng nêu tenant nào đang giữ tên). Khuyến nghị đặt tên đăng nhập có tiền tố mã tenant.

## Cập nhật 2026-12-28: yêu cầu mở lại tài khoản (giao diện C1 lát 3)

Trước đây khóa rồi thì doanh nghiệp không có đường mở lại. Thêm loại yêu cầu `ENABLE_USER` (`POST /api/account-requests/enable`, cùng quyền `platform.account-request:create`), cùng hình dạng và cùng quy trình với yêu cầu khóa:

- Hồ sơ hoạt động lại ngay lúc gửi, giữ các vai trò cũ. Người đó đăng nhập được khi `mep-ops` mở tài khoản ở Keycloak rồi `complete` với thân `{}`.
- Còn yêu cầu khóa chưa xử lý của cùng người thì yêu cầu mở bị từ chối (`409 MEP-PLT-ACCOUNT-REQUEST-DUPLICATE`), để hai việc không bị làm ngược thứ tự. Chiều ngược lại, **khóa luôn được nhận ngay** dù yêu cầu mở còn chờ. Khi đó `mep-ops` phải xử lý theo thứ tự thời gian: yêu cầu cũ trước.
- Quên mật khẩu hay mất thiết bị nhận mã vẫn phải gọi đội vận hành: người chiếm được tài khoản quản trị sẽ dùng nút như vậy để chiếm tài khoản khác.
