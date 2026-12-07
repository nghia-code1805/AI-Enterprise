# ADR 0013: Keycloak chỉ xác thực; quyền nghiệp vụ và phạm vi đơn vị ở lõi

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-11-23
- **Liên quan:** [kế hoạch base BE + FE](../superpowers/specs/2026-11-22-base-be-fe-design.md) (mốc M3), [mục 9.2](../spec/09-kien-truc.md) (lệch ở bản trước M8, đặc tả đã sửa theo ADR này, xem Hệ quả), [mục 10.1](../spec/10-phan-quyen.md), [ADR 0004](0004-multi-tenant-rls.md), [ADR 0010](0010-khoa-chinh-uuidv7-va-tenant-id-uuid.md), [ADR 0011](0011-rls-bien-phien-va-role-database.md)

## Bối cảnh

Mục 9.2 của đặc tả (bản trước M8; M8 đã sửa theo ADR này) ghi: lõi dùng Spring Security với JWT tự cấp, viết theo chuẩn OAuth2 resource server "để sau thay bằng Keycloak khi khách cần SSO". Kế hoạch base chọn làm sớm hơn: dùng Keycloak ngay từ đầu. Lý do: tự cấp JWT nghĩa là tự viết đăng nhập, đặt lại mật khẩu, khóa tài khoản khi đoán mật khẩu, xoay vòng refresh token; đổi sang Keycloak về sau còn buộc mọi token và người dùng đã có phải chuyển theo.

Cần chốt Keycloak làm gì và không làm gì, vì từ `tenant_id` trong token đến `app.tenant_id` của RLS ([ADR 0011](0011-rls-bien-phien-va-role-database.md)) là một đường thẳng: sai ở đây là lộ dữ liệu giữa tenant.

## Quyết định

**Keycloak 26.x, một realm `mep` cho mọi tenant.** Dev chạy `quay.io/keycloak/keycloak:26.8` bằng `start-dev` ở `docker-compose.yml`, database `keycloak` trên cùng PostgreSQL dev (role `keycloak`, tạo bởi `infra/db/init/02-keycloak.sql`; role `mep_*` không kết nối được vào database này vì script thu CONNECT và TEMP của PUBLIC; chiều ngược lại role `keycloak` vẫn kết nối được database `mep` qua PUBLIC nhưng không có quyền trên schema nghiệp vụ nào; `DatabaseRolesIT` giữ cả hai). Realm là code: `infra/keycloak/realm-mep.json`, Keycloak chỉ import khi realm chưa có. Test dùng đúng file này qua `MepKeycloak` (Testcontainers), nên dev và test thấy cùng người dùng, client, claim.

**Keycloak chỉ xác thực** (bạn là ai, thuộc tenant nào). Quyền nghiệp vụ (`sales.order:approve`…) và phạm vi dữ liệu theo từng lần giao vai trò (pháp nhân, kho, phân xưởng) không biểu diễn được bằng role Keycloak, nên ở lõi ([mục 10.1](../spec/10-phan-quyen.md)): base dùng bản đọc cấu hình cho dev/test, GĐ 0 thay bằng bảng `plt.permission/role/role_permission/user_role`. Lõi nạp quyền theo `sub` và tenant, cache ngắn. Realm không khai role nghiệp vụ.

**Hai claim lõi tin:** `sub` là UUID của người dùng, `tenant_id` là UUID của tenant ([ADR 0010](0010-khoa-chinh-uuidv7-va-tenant-id-uuid.md)). Lõi chỉ lấy tenant và người dùng từ JWT đã kiểm chứng, không từ path, query, header hay body.

**`tenant_id` là thuộc tính người dùng chỉ quản trị sửa được.** Keycloak 24+ không quản lý thuộc tính nào chưa khai trong user profile, nên realm khai `tenant_id`: bắt buộc, kiểm mẫu UUID chữ thường, `view` cho `admin` và `user`, `edit` chỉ cho `admin`. Mapper `oidc-usermodel-attribute-mapper` đưa nó vào claim `tenant_id` (access token, ID token, userinfo). Người dùng gọi Account REST API để đổi `tenant_id` của chính mình bị từ chối (400, `error-user-attribute-read-only`); `KeycloakRealmIT` giữ điều này, và khi thử bỏ khai báo thì cuộc gọi đó được nhận (204) và test đỏ.

**Audience `mep-core`.** Cả ba client có mapper `oidc-audience-mapper` thêm `mep-core` vào access token; lõi từ chối token thiếu audience này. Nhờ vậy token cấp cho client khác (ví dụ `admin-cli` có sẵn của mọi realm) không gọi được lõi dù cùng issuer.

**Ba client:**

| Client | Loại | Dùng cho |
|---|---|---|
| `mep-web` | Public, authorization code + PKCE `S256`, không direct grant; redirect `http://localhost:4200/*` | Giao diện Angular; có mapper `tenant_id` |
| `mep-integration` | Confidential, chỉ service account (client credentials); secret dev `mep-integration-dev-secret` | integration-gateway gọi lõi; không có mapper `tenant_id` |
| `mep-dev-cli` | Public, **chỉ** direct access grant (mật khẩu) | curl và test tích hợp lấy token người dùng mà không qua trình duyệt; **chỉ dev/test**, môi trường thật không tạo client này |

Vì sao có `mep-dev-cli`: `mep-web` cố ý không bật direct grant (luồng mật khẩu bị OAuth 2.1 bỏ), nhưng test và curl cần token của một người dùng cụ thể. Tách client riêng để bật direct grant không chạm `mep-web`.

**Token dịch vụ không có tenant — đóng mặc định.** Service account của `mep-integration` không có thuộc tính `tenant_id` và client không có mapper, nên token không mang claim `tenant_id`. Lõi không đặt được `app.tenant_id` cho nó, nên theo [ADR 0011](0011-rls-bien-phien-va-role-database.md) truy cập bảng có RLS thấy 0 dòng và ghi bị từ chối. Cần thêm việc gì cho gateway thì mở rõ ràng (xem Điểm mở), không nới mặc định.

**Cấu hình realm khác:** `bruteForceProtected`, `revokeRefreshToken` với `refreshTokenMaxReuse` 0 (refresh token xoay vòng, dùng lại là bị thu hồi), `accessTokenLifespan` 300 giây. Bảy người dùng mẫu: `admin.a`, `sales.a`, `salesmgr.a`, `accountant.a`, `chief.a` của tenant A (`0193a000-0000-7000-8000-00000000000a`) và `admin.b`, `sales.b` của tenant B (`…00000000000b`); `id` cố định (`…0000000000a0` đến `a4`, `b0`, `b1`) nên `sub` ổn định cho test. Mật khẩu trùng tên đăng nhập, chỉ dành cho dev/test.

## Hệ quả

- **Lệch [mục 9.2](../spec/09-kien-truc.md) (đã sửa ở M8):** đặc tả từng ghi JWT tự cấp, "sau thay bằng Keycloak"; quyết định này làm Keycloak ngay từ đầu. Cập nhật M8: mục 9.2, 9.4 và 10.5 trong `docs/spec` và file docx gốc đã sửa theo ADR này (commit `1bc4a06`), nên đặc tả và ADR không còn lệch.
- **Realm chỉ import khi chưa có.** Sửa `realm-mep.json` xong phải xóa realm `mep` trong Keycloak (hoặc làm mới volume bằng `docker compose down -v`) mới thấy đổi. Tương tự, `02-keycloak.sql` chỉ chạy khi volume PostgreSQL còn trống: volume dev tạo trước M3 phải làm mới.
- **Người dùng trong file import phải có role mặc định.** `realm-mep.json` gán `default-roles-mep` cho từng người dùng; thiếu thì token không có audience `account` và Account REST API trả 401.
- **Mọi người dùng mới phải có `tenant_id`** (bắt buộc ở user profile), do quản trị đặt lúc tạo. Không có `tenant_id` thì token không có claim và lõi từ chối theo thiết kế.
- **Một realm cho mọi tenant** nghĩa là quản trị realm thấy người dùng mọi tenant; "Quản trị doanh nghiệp" của mục 10.2 là vai trò trong lõi, không phải quản trị Keycloak. Quản trị Keycloak là việc của đội vận hành SaaS. Xem lại nếu có tenant cần realm riêng (SSO riêng, chính sách mật khẩu riêng).
- **Thêm một thành phần phải vận hành**: Keycloak (production dùng `start` với HTTPS và hostname, database riêng hoặc managed, không dùng `start-dev` và không import `realm-mep.json` với mật khẩu mẫu).
- **Lõi công khai metadata tài nguyên được bảo vệ (RFC 9728)** ở `GET /.well-known/oauth-protected-resource` và mọi đường dẫn con của nó, không cần token (filter của resource server phục vụ trước bước kiểm quyền; mọi phản hồi 401 trỏ tới nó). Đường dẫn con công khai là đúng theo RFC 9728 mục 3.1 (metadata của tài nguyên con), kể cả đường dẫn không tồn tại. Nội dung gồm `resource` (suy từ URL của request), `authorization_servers` là issuer của realm `mep` (`MEP_OIDC_ISSUER`), `bearer_methods_supported` là `header` (token chỉ ở header `Authorization`) và việc không ràng buộc chứng chỉ TLS của client; không có dữ liệu nghiệp vụ. `SecurityWebIT` ghim nội dung này, một đường dẫn con, và các đường dẫn `.well-known` khác vẫn bị từ chối.
- **Hai cửa sổ hiệu lực.** Lõi tin các claim của access token cho đến khi nó hết hạn: token sống 300 giây (`accessTokenLifespan`) và lõi cho lệch đồng hồ 30 giây khi so `exp` (`MepJwtValidators`), nên tối đa 330 giây kể từ lúc cấp (Cập nhật M8: bản đầu ghi 300 giây, thiếu phần lệch đồng hồ). Vô hiệu hóa người dùng hoặc đổi `tenant_id` của họ ở Keycloak chỉ có hiệu lực khi access token đang dùng hết hạn (lúc làm mới, Keycloak không cấp token cho người dùng đã vô hiệu hóa, và cấp token mang `tenant_id` mới). Riêng quyền nghiệp vụ nạp ở lõi cache theo `(tenant, người dùng)` 60 giây (`mep.security.permission-cache-ttl`), nên đổi quyền ở lõi có hiệu lực trong vòng 60 giây. Thu hồi tức thì (nghỉ việc, lộ token) chưa có ở base.
- **Lõi không hỗ trợ token ràng buộc người gửi.** Token có claim `cnf` (DPoP, `jkt`; TLS tương hỗ, `x5t#S256`) bị từ chối bằng 401 `invalid_token`, vì lõi không kiểm khóa của người gửi và nhận như Bearer thì bỏ mất ràng buộc. `MepJwtValidators` dựng trên bộ kiểm mặc định của Spring Security (kiểm header `typ`, thời gian, chứng chỉ) cộng issuer, audience, `exp` bắt buộc và việc từ chối `cnf`.
- **Điểm mở:** integration-gateway cần gọi lõi *thay mặt một tenant* (ví dụ nhận kết quả hóa đơn điện tử của tenant X) trong khi token của nó không có tenant. Hai hướng: token exchange của Keycloak để lấy token mang `tenant_id`, hoặc hàm `SECURITY DEFINER` ở lõi nhận mã job rồi tự tra tenant của job đó (giống cách worker lấy outbox ở [ADR 0011](0011-rls-bien-phien-va-role-database.md)). Chốt khi làm tích hợp đầu tiên; ghi vào bảng "Điểm chưa chốt" của `.claude/CLAUDE.md`.

## Cập nhật M8

Các điểm thêm sau khi ADR được chấp nhận (cuối M3, M6, M7), ghi lại để ADR khớp code; quyết định không đổi.

- **Client dịch vụ khai tường minh.** Token không có `tenant_id` chỉ được nhận khi `azp` khai ở `mep.security.service-clients` (mỗi client kèm danh sách quyền; hiện chỉ `mep-integration` với `integration.callback:write`), không thì 401 (`MepJwtAuthenticationConverter`).
- **Danh sách client người dùng** `mep.security.user-clients` (mặc định `mep-web`, profile `dev` thêm `mep-dev-cli`; rỗng thì lõi không khởi động): token có `tenant_id` mà `azp` thiếu hoặc không nằm trong danh sách bị 401, để client khác của realm không thành người dùng của lõi ([ADR 0019](0019-van-hanh-quan-sat-va-cong-quan-ly.md)).
- **Gọi Keycloak bằng địa chỉ nội bộ.** `MEP_OIDC_JWK_SET_URI` (lõi lấy khóa kiểm chữ ký) và `MEP_OIDC_TOKEN_URI` (gateway lấy token) đổi nơi gọi Keycloak, còn `iss` của token vẫn phải khớp `MEP_OIDC_ISSUER`; biến đặt rỗng tính là không đặt.
- **Secret của gateway.** `GatewayStartupGuard` từ chối khởi động gateway khi `MEP_GATEWAY_CLIENT_SECRET` rỗng hoặc còn là secret dev `mep-integration-dev-secret` mà profile `dev` không bật.
- **Client `mep-web`** ([ADR 0018](0018-frontend-angular-mep-ui.md)): redirect và post logout có thêm `http://localhost:4300/*` (e2e), scope mặc định khai tường minh, không có `offline_access`.
