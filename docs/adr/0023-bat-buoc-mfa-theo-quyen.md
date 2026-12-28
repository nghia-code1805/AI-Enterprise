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

## Cập nhật 2026-12-11: cài đặt

Cài đặt xong ở lõi, giao diện và realm dev. Các chỗ cài đặt khác hoặc cụ thể hơn quyết định ở trên:

- **Cột và danh mục:** migration `V202612111700__plt_permission_requires_mfa.sql` thêm cột `requires_mfa` và đặt `true` cho các mã **đã có** ở danh mục (quản trị người dùng, vai trò, giao vai trò, yêu cầu tài khoản, luồng duyệt, cài đặt tenant, ngoại lệ tách nhiệm, tài khoản ngân hàng nhà cung cấp, khóa và mở lại kỳ). Mã của chức năng chưa làm (duyệt chi, lương, xuất dữ liệu…) do module làm chức năng đó thêm cùng migration thêm quyền, đặt `requires_mfa = true` theo bảng ở mục 2.
- **Kiểm ở `@PreAuthorize`:** `MfaAuthorizationManagerFactory` bọc `hasAuthority`, `hasAnyAuthority` và `hasAllAuthorities` của bộ xử lý biểu thức method security (`SecurityConfiguration.methodSecurityExpressionHandler`); biểu thức khác giữ bản mặc định. Danh mục mã cần MFA đọc từ `plt.permission` qua `MfaPermissionCatalog` (cache cùng TTL với cache quyền, lỗi database thì ném, không rơi về "không cần MFA"). Với `hasAnyAuthority`, chỉ cần một quyền đang giữ mà không cần MFA là đủ qua; với `hasAllAuthorities`, một quyền cần MFA là đòi MFA.
- **Client dịch vụ (lệch mục 5):** thay vì từ chối khởi động, lõi **từ chối lúc chạy**: client dịch vụ gọi chức năng đòi quyền `requires_mfa` nhận 403 dù cấu hình có cấp quyền đó (thất bại theo hướng đóng, cùng kết quả an toàn, không cần đọc danh mục lúc khởi động). Worker (`SystemActor`) không bị hỏi MFA: phần việc tự chạy, không có đăng nhập tương tác.
- **Tắt MFA:** `mep.security.mfa.enabled=false` chỉ được ở profile `dev` (`MfaStartupGuard` từ chối khởi động ở profile khác); `application-dev.yml` tắt, nên token dev (`mep-dev-cli`, luồng mật khẩu trực tiếp không nâng được `acr`) vẫn dùng được cho chức năng nhạy cảm.
- **`auth_time` ở tương lai:** cho phép lệch đồng hồ 30 giây (như cửa sổ hiệu lực của token ở ADR 0013); xa hơn thì coi như chưa thỏa.
- **Principal dựng bằng code** (`new MepAuthenticationToken(CurrentUser)`: test, `TestPrincipals`) coi như đã qua MFA vì không có token; ca chưa qua dùng `TestPrincipals.userWithoutMfa` hoặc `new MepAuthenticationToken(user, false)`.
- **Giới hạn đã biết:** kiểm quyền bằng code (`CurrentUser.hasPermission` trong `AccessService` và ngoại lệ Giám đốc của `DefaultDocumentLifecycle`) không đi qua `@PreAuthorize` nên chưa có step-up; các quyền đó đều đi kèm một thao tác ở endpoint đã có `@PreAuthorize` cần MFA (`platform.user-role:approve`, `platform.separation-exception:approve` nằm trong danh mục), nhưng riêng nhánh Giám đốc duyệt chứng từ bằng ngoại lệ thì chưa đòi MFA: làm khi có chứng từ nghiệp vụ đầu tiên (GĐ 1).
- **Realm dev:** `acr.loa.map` = `{"mep-mfa":"2"}`; luồng `forms` có hai nhánh có điều kiện: mức 1 (mật khẩu, nhớ 10 giờ) và mức 2 (OTP, `loa-max-age` 0 nên hỏi lại mỗi lần lõi đòi). Yêu cầu thường ra `acr=1`, yêu cầu `acr_values=mep-mfa` chỉ hỏi OTP (người đã có phiên SSO không nhập lại mật khẩu), token mới có `acr=mep-mfa` và `auth_time` mới. `admin.a` có OTP cấu hình sẵn (TOTP, bí mật `mep-dev-otp-secret-admin-a`, **chỉ dành cho dev/test**). Luồng `direct grant` tắt nhánh OTP có điều kiện: token dev lấy bằng mật khẩu trực tiếp, không có người gõ OTP. Realm chỉ import khi chưa có: Keycloak dev cũ phải xóa realm `mep` rồi khởi động lại.
- **Kiểm thử:** `MfaSatisfiedTest`, `MfaAuthorizationManagerFactoryTest` (unit), `MfaStepUpIT` (lõi, principal dựng bằng `TestPrincipals`: 401 step-up, 403 không lộ cờ, quyền không cần MFA), `KeycloakStepUpIT` (Keycloak thật: đăng nhập thường bị 401 step-up, step-up bằng OTP qua, quá `max-age` bị đòi lại; `KeycloakBrowserLogin` đi qua các trang đăng nhập bằng PKCE, không cần trình duyệt). Giao diện: `core/errors` và `core/auth` (nhận 401 step-up, `acr_values`/`max_age` chỉ nhận khi đúng mẫu, đăng nhập lại với tham số đó, không tự thử lại thao tác ghi).
- **Giao diện rời trang (lệch mục 4):** `AuthService.stepUp` chuyển cả trang sang Keycloak rồi quay về `returnUrl`, nên dữ liệu chưa lưu trên màn hình **không** được giữ; thông báo nói rõ để người dùng lưu trước. Giữ nguyên màn hình (cửa sổ phụ) để dành khi có màn hình nhập liệu dài ở GĐ 1.
- **Đăng ký OTP lần đầu (tin ở lần dùng đầu):** người dùng chưa có OTP mà bị đòi `acr_values=mep-mfa` được Keycloak mời đăng ký OTP ngay lúc đó (hành vi mặc định của `CONFIGURE_TOTP`), nên kẻ chỉ biết mật khẩu có thể tự đăng ký OTP của mình ở lần đầu. Bên vận hành phải đăng ký OTP cho người giữ quyền nhạy cảm trước khi giao vai trò (hoặc tắt `CONFIGURE_TOTP` và cấp OTP qua quản trị); chưa chặn bằng cấu hình realm vì cần chốt quy trình cấp OTP với bên vận hành. Ghi ở `docs/ops/trien-khai.md`.
- **Hợp đồng realm:** `RealmFileContractTest` ghim `acr.loa.map`, hai luồng mức và nhánh OTP của direct grant.

## Cập nhật 2026-12-17: lát 4 việc 4 GĐ 1 (nhánh ngoại lệ, phiếu đảo, tài khoản ngân hàng khách hàng)

Làm nốt các điểm GĐ 1 còn treo ở trên, sau khi đã có chứng từ nghiệp vụ đầu tiên:

- **`StepUp` (`platform.kernel`):** cổng để code nghiệp vụ tự đòi đăng nhập hai lớp ở chỗ mã quyền không phân biệt được (cài đặt `MfaStepUp` ở `internal.security`, cùng quyết định với `MfaAuthorizationManagerFactory`: người dùng chưa thỏa nhận 401 step-up `MEP-PLT-MFA-REQUIRED`, client dịch vụ 403, worker qua, `mep.security.mfa.enabled=false` ở profile `dev` qua). Gọi `require()` **trước** việc không đảo ngược được.
- **Nhánh ngoại lệ Giám đốc (đóng "giới hạn đã biết" ở mục cài đặt):** `DefaultDocumentLifecycle` gọi `StepUp.require()` khi cả bốn điều kiện của ngoại lệ đã đủ (tenant bật, quyền, lý do, có xung đột) rồi mới duyệt. Duyệt không có xung đột, dù gửi kèm lý do, không bị đòi MFA. Áp cho mọi chứng từ dùng khung chứng từ.
- **Duyệt phiếu đảo:** nhóm "ghi đảo chứng từ đã ghi sổ" không có mã quyền riêng (ADR 0032 bỏ `accounting.journal:reverse`: đảo là lập phiếu đảo rồi duyệt bằng `:approve` chung với phiếu thường), nên `JournalVoucherService.approve` và `NettingVoucherService.approve` gọi `StepUp.require()` khi phiếu có `reversalOfId`, ở mọi cấp duyệt. Phiếu thường không đổi. Lập phiếu đảo (`:create`) không đòi MFA vì chưa ghi sổ.
- **`masterdata.customer-bank-account:update`** đặt `requires_mfa = true` (migration `V202612171000`): ADR này đã liệt kê nhóm "tài khoản ngân hàng của NCC, KH, nhân viên" nhưng lát 2 chỉ đặt cờ cho `supplier-bank-account:update`.
- **`finance.cash-voucher:approve` không tồn tại:** phiếu chi dùng một bảng `fin.payment` cho cả quỹ tiền mặt lẫn ngân hàng (ADR 0036), nên "duyệt chi" chỉ có `finance.payment:approve` (đã cần MFA từ lát 2). Mã `finance.cash-voucher:*` chỉ là mã dự kiến cũ ở bảng mục 2.
- **Không đòi MFA** (có chủ ý): `finance.receipt:approve` (tiền vào), `finance.cash-account:*`, `finance.bank-statement:*` (đối chiếu không tạo bút toán), `accounting.journal:approve` và `accounting.netting:approve` của phiếu thường, `accounting.open-item:cancel` (hủy lần khớp công nợ không đổi sổ cái, không phải chứng từ).
- **Phiếu đảo của phiếu thu và phiếu chi chưa có** (ADR 0035, 0036): khi thêm, duyệt phiếu đảo phải gọi `StepUp.require()` như phiếu kế toán.
- **Vận hành:** người đang giữ `masterdata.customer-bank-account:update` (vai trò mẫu Kế toán viên) từ nay bị hỏi OTP khi sửa tài khoản khách hàng, nên phải được đăng ký OTP trước (mục "Đăng ký OTP lần đầu").
- **Thứ tự:** `require()` chạy sau tìm chứng từ và kiểm `If-Match`, trước `lifecycle.approve`; phiếu đảo không ở trạng thái chờ duyệt hoặc do chính người duyệt lập vẫn bị hỏi OTP trước rồi mới nhận lỗi trạng thái. Chấp nhận: người đó đã có quyền `:approve` và xem được phiếu, nên không lộ gì, và không có dữ liệu nào đổi trước lúc ném.

## Cập nhật 2026-12-28: giao diện hỏi trước khi mở màn hình

- `GET /api/me` trả `mfa.acrValues` (= `mep.security.mfa.acr`), để giao diện xin đúng mức khi **chủ động** đăng nhập lại, không phải đợi một lần 401 mới biết.
- `MfaGate` (`mep-web/src/app/core/session`) hỏi trước khi mở màn hình sửa cần hai lớp: lần xác thực còn từ 5 phút thì vào thẳng, còn ít hơn thì mời xác thực lại (vẫn được làm tiếp), hết hạn thì phải xác thực. Lúc chủ động xin thì gửi `max_age` 60 giây, để Keycloak hỏi lại thật chứ không nhận lần đăng nhập cũ.
- Xác thực xong, người dùng tự bấm lại. Lõi vẫn kiểm ở mỗi lần gọi.
