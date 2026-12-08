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
