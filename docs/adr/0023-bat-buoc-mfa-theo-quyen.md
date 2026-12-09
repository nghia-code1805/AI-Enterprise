# ADR 0023: Bắt buộc đăng nhập hai lớp (MFA) theo quyền, báo thiếu theo RFC 9470

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-09
- **Liên quan:** [mục 10.5](../spec/10-phan-quyen.md), [ADR 0013](0013-keycloak-xac-thuc-quyen-o-loi.md), [ADR 0020](0020-nguoi-dung-vai-tro-quyen-va-pham-vi-du-lieu.md) (quyền nhạy cảm), [ADR 0022](0022-tach-nhiem-nguoi-duyet-da-sua-hoac-trinh.md); [RFC 9470](https://www.rfc-editor.org/rfc/rfc9470) (OAuth 2.0 Step Up Authentication Challenge)

## Bối cảnh

Mục 10.5 đòi đăng nhập hai lớp cho vai trò duyệt tiền, khóa kỳ và quản trị. Vai trò nằm ở lõi, còn Keycloak chỉ biết tài khoản (ADR 0013): Keycloak không thể "bật MFA cho vai trò Kế toán trưởng". Hai hướng đã cân nhắc:

- Quản trị bật OTP cho từng người ở Keycloak khi giao vai trò: dễ lệch (đổi vai trò mà quên bật OTP thì hở), và không ép được theo từng quyền.
- Lõi đòi bằng chứng đã qua MFA trong token cho các quyền nhạy cảm (step-up).

## Quyết định

**1. Step-up ở lõi, theo quyền, không theo vai trò.** Bảng `plt.permission` thêm cột `requires_mfa boolean not null default false` (migration riêng; mã nào cần MFA ghi cùng migration thêm quyền). Quyền cần MFA là chức năng riêng, cùng cách với cờ `sensitive` ([ADR 0020](0020-nguoi-dung-vai-tro-quyen-va-pham-vi-du-lieu.md)).

**2. Danh mục quyền cần MFA** (mỗi nhóm một hoặc nhiều mã `<module>.<chức năng>:<hành động>`; module làm chức năng thêm mã vào đúng nhóm, `PermissionCatalogIT` giữ khớp):

| Nhóm | Mã (hiện có hoặc dự kiến) |
|---|---|
| Duyệt chi | `finance.payment:approve`, `finance.cash-voucher:approve` |
| Duyệt lương | `hr.payroll:approve` |
| Khóa và mở lại kỳ | `accounting.period:approve`, `accounting.period:reopen` |
| Sửa tham số pháp lý | `platform.legal-param:update` |
| Quản trị người dùng và vai trò | `platform.user:create\|update`, `platform.role:create\|update`, `platform.user-role:create\|cancel\|approve`, `platform.account-request:create` |
| Sửa tài khoản ngân hàng của NCC, KH, nhân viên | `masterdata.supplier-bank-account:update`, `masterdata.customer-bank-account:update`, `hr.employee-bank-account:update` |
| Cấu hình luồng và hạn mức phê duyệt | `platform.approval-flow:create\|update` |
| Bật và dùng ngoại lệ tách nhiệm | `platform.tenant-setting:update`, `platform.separation-exception:approve` |
| Hủy hoặc ghi đảo chứng từ đã ghi sổ | `<module>.<chứng từ>:cancel` của chứng từ đã ghi sổ và `accounting.journal:reverse` |
| Xuất hàng loạt dữ liệu lương và dữ liệu cá nhân | `hr.salary:export`, `hr.employee:export` |
| Quản lý khóa API, webhook, tích hợp | `platform.api-key:create\|update\|cancel`, `platform.webhook:create\|update\|cancel`, `platform.integration:update` |

**3. Lõi kiểm `acr` ngay trong token của request, không qua cache quyền.** Cache 60 giây theo `(tenant, người dùng)` ([ADR 0020](0020-nguoi-dung-vai-tro-quyen-va-pham-vi-du-lieu.md)) chỉ lưu **quyền người đó giữ** (kèm cờ `requiresMfa` của từng quyền), không bao giờ gộp kết quả "đã MFA hay chưa". Mỗi request, `MepJwtAuthenticationConverter` đọc `acr` và `auth_time` của token và đặt vào `MepAuthenticationToken` cờ `mfaSatisfied`: `acr` bằng mức cấu hình (`mep.security.mfa.acr`, mặc định `mep-mfa`) **và** `now - auth_time <= mep.security.mfa.max-age` (mặc định 15 phút, theo `Clock`). Quyền `requiresMfa` mà người dùng giữ nhưng token chưa thỏa thì kiểm ở `@PreAuthorize("hasAuthority('…')")` ra **lỗi step-up**, không ra 403 thường; quyền không cần MFA không bị ảnh hưởng.

**4. Báo thiếu MFA theo RFC 9470.** Lỗi step-up là **401** với `WWW-Authenticate: Bearer error="insufficient_user_authentication", error_description="…", acr_values="mep-mfa", max_age="900"` (`error_description` là tiếng Anh ASCII ngắn như quy ước của ADR 0013) và thân `ProblemDetail` `MEP-PLT-MFA-REQUIRED` (tiếng Việt, có `acr_values` và `max_age` ở thuộc tính mở rộng). Giao diện nhận 401 này thì đăng nhập lại với `acr_values` và `max_age` đó (không mất trạng thái màn hình) rồi gửi lại. Người không giữ quyền vẫn nhận 403 như cũ: không lộ việc quyền đó cần MFA.

**5. Không cho gán quyền cần MFA cho service account.** Client dịch vụ không có người ngồi gõ mã OTP. `MepSecurityProperties` từ chối khởi động khi `mep.security.service-clients.<client>` có mã `requires_mfa` ở danh mục (kiểm lúc khởi động, sau khi nạp danh mục); mã `operator.*` nằm ngoài danh mục ([ADR 0021](0021-so-tenant-plt-tenant.md)) nên không bị ảnh hưởng. Vai trò mẫu và `static-grants` của dev theo cùng quy tắc: dev đặt `mep.security.mfa.enabled=false` (chỉ profile `dev`, như `static-grants`); production không tắt được.

**6. Keycloak.** Realm khai mức xác thực (`acr` → LoA) trong luồng đăng nhập có điều kiện: yêu cầu `acr_values=mep-mfa` thì buộc OTP (hoặc WebAuthn), yêu cầu thường thì không. `auth_time` và `acr` có sẵn trong token; refresh token giữ nguyên `acr` và `auth_time` của lần đăng nhập gốc (đó là lý do phải kiểm `max-age`, vì phiên làm mới kéo dài hơn).

## Kiểm thử bắt buộc

- `acr` thiếu, `acr` thấp hơn mức, `acr` đúng: 401 step-up, 401 step-up, qua; quyền không cần MFA không bị ảnh hưởng ở cả ba ca.
- **Refresh token:** token mới từ lần làm mới giữ `acr` và `auth_time` cũ; trong `max-age` thì qua, quá `max-age` (đặt `MutableClock`) thì 401 step-up dù `acr` vẫn đúng.
- **Hết `max-age`:** đúng biên (bằng, lệch một giây); `auth_time` thiếu hoặc ở tương lai thì coi như chưa thỏa.
- Cache: đổi `acr` giữa hai request của cùng một người trong 60 giây cho kết quả khác nhau (chứng minh cache không gộp MFA); đổi quyền vẫn theo TTL.
- Thân 401: có `acr_values`, `max_age`, `traceId`; không lộ tên quyền; 403 của người không có quyền không có `acr_values`.
- Service account có quyền `requires_mfa` thì lõi không khởi động.
- Đường thật với Keycloak: `KeycloakIT` đăng nhập với `acr_values=mep-mfa` (người dùng mẫu có OTP cấu hình sẵn ở realm test) lấy được token thỏa.

## Hệ quả

- Việc làm thật (cột `requires_mfa`, converter, biểu thức step-up, mã lỗi, cấu hình Keycloak, giao diện) là mục riêng của GĐ 0 và phải xong **trước chức năng duyệt chi đầu tiên** (GĐ 1). Điểm chưa chốt "Bắt buộc MFA theo vai trò" được xóa.
- Người dùng chạm quyền nhạy cảm bị hỏi OTP lại sau mỗi `max-age` (15 phút mặc định, mỗi doanh nghiệp không tự đổi được: là cấu hình của bên vận hành).
- Vẫn cần `mep-web` xử lý 401 step-up (quyết định ở mục 4) và hộp thoại báo "cần xác thực hai lớp" cho thao tác không thể tự gửi lại.
- Realm dev chưa bật OTP nên thao tác nhạy cảm của dev chạy với `mfa.enabled=false`; `KeycloakIT` có realm riêng cho ca MFA.

## Cập nhật 2026-12-10: bỏ nhóm "Sửa tham số pháp lý"

[ADR 0027](0027-tham-so-phap-ly-chi-ben-van-hanh-ghi.md) gỡ quyền `platform.legal-param:update`: chỉ bên vận hành thêm dòng, bằng token dịch vụ (không có đăng nhập tương tác để đòi hai lớp). Dòng "Sửa tham số pháp lý" trong bảng danh mục ở mục 2 không còn áp dụng.
