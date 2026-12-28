# ADR 0018: Frontend `mep-web` — Angular 22, `mep-ui` trên PrimeNG, token ở `sessionStorage`, kiểu API sinh từ OpenAPI (M7)

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-06
- **Liên quan:** [kế hoạch M7](../superpowers/plans/2026-11-30-base-m7-frontend.md), [kế hoạch base BE + FE](../superpowers/specs/2026-11-22-base-be-fe-design.md) (mốc M7), [mục 9.2, 9.3, 9.7](../spec/09-kien-truc.md), [ADR 0007](0007-polling-15-giay.md), [ADR 0013](0013-keycloak-xac-thuc-quyen-o-loi.md), [ADR 0014](0014-quy-uoc-rest-api.md), [ADR 0015](0015-lam-tron-half-up.md), [ADR 0017](0017-co-che-nghiep-vu-dung-chung.md), [ADR 0019](0019-van-hanh-quan-sat-va-cong-quan-ly.md), [docs/api/ma-loi.md](../api/ma-loi.md), [mep-web/README.md](../../mep-web/README.md), [docs/ops/trien-khai.md](../ops/trien-khai.md)

## Bối cảnh

Đặc tả chỉ nói ít về giao diện: ứng dụng web Angular, file tĩnh qua CDN ([mục 9.2, 9.3](../spec/09-kien-truc.md)); dữ liệu hiển thị được phép chậm 10–20 giây, giao diện tự hỏi lại mỗi 15 giây và ngừng hỏi khi tab ẩn ([mục 9.7](../spec/09-kien-truc.md), [ADR 0007](0007-polling-15-giay.md)). Phía lõi đã có hợp đồng cho giao diện từ M3 và M4: Keycloak, client công khai `mep-web` có PKCE ([ADR 0013](0013-keycloak-xac-thuc-quyen-o-loi.md)); lỗi `ProblemDetail` có mã `MEP-…`, tiền là chuỗi, `ETag`/`If-Match`, `Idempotency-Key` bắt buộc cho `POST`, `docs/api/openapi.json` ([ADR 0014](0014-quy-uoc-rest-api.md)); change feed `GET /api/updates` có `reset`/`hasMore` ([ADR 0017](0017-co-che-nghiep-vu-dung-chung.md)).

Hợp đồng đó chỉ an toàn khi giao diện giữ đúng nó ở mọi màn hình: không đổi tiền sang số thực, mỗi lần bấm một khóa và thử lại giữ khóa, token không đi tới host khác lõi, một vòng hỏi cho cả ứng dụng. M7 dựng nền giao diện sao cho mỗi quy tắc đó có một rào chắn tự động trong `npm run verify` và CI, như ADR 0009 làm cho lõi. Số hiệu 0018 để dành cho ADR này từ M5/M6.

"Task N" trong ADR này là task của [kế hoạch M7](../superpowers/plans/2026-11-30-base-m7-frontend.md), ghi lại lúc quyết định hay số đo ra đời (Cập nhật M8).

## Quyết định

Đánh số như kế hoạch M7; code dẫn "quyết định N của ADR 0018" theo số này.

### 1. Một ứng dụng, ranh giới lớp do plugin ESLint `mep`

Một ứng dụng Angular standalone, zoneless, strict ở `mep-web/` (không Nx, không thư viện npm riêng). Các lớp trong `src/app/`: `api/` (kiểu sinh và `ApiClient`), `core/` (cấu hình, auth, HTTP, lỗi, polling, phiên và quyền, state, layout), `shared/` (decimal, định dạng, `*mepCan`, kiểu chứng từ, hợp đồng `Notifier`), `shared/ui` (= `mep-ui`), `features/<module>/` (11 module nạp lazy), `dev/` (showcase). Luật `mep/layer-boundaries` (`eslint/mep-plugin.js`) xác định lớp theo đường dẫn, giải cả alias lẫn đường tương đối, kiểm `import`, `export … from`, `import()`, kiểu import:

| Lớp nguồn | Được import (ngoài gói npm thường) |
|---|---|
| `api/**` | `api` |
| `shared/**` (trừ `ui`) | `shared`, `api` |
| `shared/ui/**` | `ui`, `shared`, `api`, `primeng*`, `@primeuix/*` |
| `core/**` | `core`, `shared`, `api`, `@ui/shell` (giá trị), `@ui` (chỉ `import type`) |
| `features/<m>/**` | cùng `<m>`, `core`, `shared`, `api`, `@ui` |
| `dev/**` | `dev`, `core`, `shared`, `api`, `@ui` |
| gốc `src/app/*.ts` | mọi lớp (kể cả `import()` feature); như `core` với `mep-ui` |

PrimeNG (`primeng*`, `@primeuix/*`) chỉ được import trong `shared/ui/**`, **kể cả `core` cũng không**: chặt hơn kế hoạch base ("feature không import PrimeNG") để đổi PrimeNG chỉ phải sửa một lớp. `mep-ui` có **hai cổng**: `@ui` (`shared/ui/index.ts`, mọi thành phần) cho feature và `dev`; `@ui/shell` (`shared/ui/shell.ts`: `provideMepUi`, `MepNotifyHost`, `MepNavMenu`, `MepBreadcrumb`) cho gốc ứng dụng và `core`. Lý do có cổng thứ hai (đo ở Task 13): gói đầu import barrel `@ui` bằng giá trị thì bundler kéo mọi thành phần nặng (bảng, `AutoComplete`, `Scroller`…) vào gói đầu ngay khi một feature lazy dùng một thành phần, gói đầu từ 0,9 MB lên 1,5 MB. Luật `uiBarrelValue` chặn import giá trị từ `@ui` ở `core` và gốc; import sâu vào `shared/ui/...` là `deepUi`. Sai thì tách `shared/ui` thành thư viện npm bằng cách dời thư mục; import `@ui` giữ nguyên.

### 2. Kiểu API sinh bằng `@hey-api/openapi-ts`, chỉ kiểu

`@hey-api/openapi-ts` 0.99.0, chỉ plugin `@hey-api/typescript` (không SDK), sinh vào `src/app/api/generated/` (commit, không sửa tay; lint và Prettier bỏ qua). `ApiClient` viết tay trên `HttpClient` (`get`, `getWithETag`, `post`, `put`, `patch`, `delete`; `ApiOptions = { context?, ifMatch? }`; `{id}` qua `encodeURIComponent`, tham số rỗng, `.`, `..` là lỗi trước khi gửi; query bỏ `null`/`undefined`, mọi giá trị qua `String()`), để interceptor, `HttpContext`, `If-Match` và `ETag` chạy như thường. `ApiClient` không bao giờ thêm `Idempotency-Key` (quyết định 5). `npm run check:api` sinh lại vào thư mục tạm và so từng byte với bản đã commit; lệch thì đỏ kèm lệnh sửa. Tên trùng `MeResponse` (schema và kiểu hợp của operation): hey-api đặt hậu tố `MeResponse2`; `ApiClient` chỉ dùng `XxxData`/`XxxResponses`, lõi không đổi `operationId`. hey-api chưa tới 1.0 nên ghim đúng bản, nâng kèm diff bản sinh.

Spike của Task 5 (scratchpad, TypeScript 6.0.2, trên `docs/api/openapi.json` và một fixture có chuỗi `decimal`, chuỗi nullable, `$ref` nullable, enum, thuộc tính tùy chọn, `default` problem+json). `openapi-typescript` 7.13.0 bị loại trước spike: peer `typescript ^5.x` xung đột TypeScript 6.0 của Angular 22.3, muốn cài phải dùng `overrides`.

| Tiêu chí | `@hey-api/openapi-ts` 0.99.0 (plugin `@hey-api/typescript`) | `orval` 8.50.0 (client `angular`, mode `split`) |
|---|---|---|
| 1. `--save-exact`, không ép peer cạnh TS 6.0 | Qua (peer `typescript >=5.5.3 \|\| >=6.0.0`) | Qua (peer chỉ `typedoc`, `prettier`, `typedoc-plugin-markdown`) |
| 2. `format: decimal` thành `string` | Qua | Qua |
| 3. `required` không `?`; `["string","null"]` thành `string \| null`; `anyOf` null với `$ref`; enum thành union | Qua cả bốn | Qua, nhưng enum sinh thêm hằng `as const` (runtime vào bundle) |
| 4. Hai lần sinh giống từng byte, không dấu thời gian | Qua | Qua |
| 5. Dùng được với `HttpClient` (interceptor, `HttpContext`, `If-Match`, `ETag`) | Qua (chỉ kiểu, `ApiClient` viết tay) | Qua về lý thuyết; service sinh theo tag vẫn phải bọc |
| 6. Không đưa runtime vào bundle ngoài runtime trên `HttpClient` | Qua (chỉ `export type`, bundle không đổi) | Trượt một phần (service `@Injectable`, hằng enum) |
| 7. Có kiểu `ProblemDetail` | Qua (`ProblemDetail`, `FieldViolation`, `XxxErrors`) | Qua |

Phía lõi đổi hợp đồng để sinh được kiểu đúng (Task 1): mọi thuộc tính của DTO `record` nằm trong `required` (Jackson ghi cả `null`), thành phần `@Nullable` (JSpecify) có kiểu `[<kiểu>, "null"]` hoặc `anyOf` với `$ref` (`NullabilityModelConverter`, chép schema trước khi sửa để không sửa lây `StringSchema` dùng chung của `BigDecimal`); schema `ProblemDetail` và `FieldViolation` dùng chung, mọi operation có `responses.default` problem+json; `springdoc.api-docs.version: openapi_3_1` ghim.

### 3. Đăng nhập: `angular-auth-oidc-client`, code + PKCE `S256`, token ở `sessionStorage`

`angular-auth-oidc-client` 22.0.3, client công khai `mep-web`, `responseType: 'code'` (PKCE `S256` do realm ép), `useRefreshToken` và `silentRenew` bật, làm mới trước hạn 30 giây, `ignoreNonceAfterRefresh`, `autoUserInfo: false`, `secureRoutes: []` (token do interceptor của MEP gắn, quyết định 6), `logLevel: Error` (mức `Debug` của thư viện in access token ra console), `triggerAuthorizationResultEvent: true` (thư viện không tự điều hướng sau callback, `AuthService` quyết định). `redirectUrl` và `postLogoutRedirectUri` là `${origin}/` để khớp mẫu `…/*` của realm. Realm (Task 2): access token 300 giây, refresh token xoay vòng (`revokeRefreshToken`, dùng lại 0 lần), redirect và post logout chỉ `http://localhost:4200/*` (`ng serve`) và `http://localhost:4300/*` (e2e), `webOrigins` hai origin đó, scope mặc định khai tường minh (giữ `basic`, thiếu nó access token mất `sub`), **không `offline_access`** (realm bỏ khỏi optional scope, `parseAppConfig` và `buildOidcConfig` từ chối scope có nó); refresh token gắn phiên SSO (realm không đặt, dùng mặc định của Keycloak: nhàn rỗi 30 phút, tối đa 10 giờ). `RealmFileContractTest` và `KeycloakRealmIT` ghim các điểm này.

**Token ở `sessionStorage`** (lưu trữ mặc định của thư viện, một khóa JSON `0-mep-web`), không thuần bộ nhớ, không `localStorage`. Đây là điểm thách thức giả định "token chỉ trong bộ nhớ" của kế hoạch base: lưu thuần bộ nhớ thì `code_verifier` và `state` mất khi trang chuyển hẳn sang Keycloak rồi quay về, không đăng nhập được. `sessionStorage` tách theo tab và mất khi đóng tab; cái giá là mã độc chạy trong cùng tab (XSS) đọc được token. Giảm rủi ro bằng CSP chặt (`script-src 'self'`, e2e chạy dưới đúng CSP đó, xem "CSP và CSS quan trọng"), không `innerHTML` với văn bản của máy chủ (`detail` hiện bằng nội suy, kể cả trong hộp thoại xác nhận của PrimeNG), `AuthService` không đọc, ghi hay log token. Chống XSS mạnh hơn cần BFF (cookie `HttpOnly`): xem lại khi cần.

`AuthService`: `init()` chạy `checkAuth` một lần (initializer duy nhất `AppBootstrap.init()`); callback lỗi đặt `loginError` và dẫn tới trang `/dang-nhap-loi` thay vì lặp vòng Keycloak; tự chuyển sang Keycloak bị chặn nếu lần tự động trước cách chưa tới 30 giây (`AUTO_LOGIN_WINDOW_MS`, mốc theo tab), nút do người dùng bấm ("Thử đăng nhập lại" của trang lỗi, "Đăng nhập lại" của shell, cùng gọi `retryLogin`) là đường duy nhất vượt cửa sổ; `returnUrl` chỉ nhận đường dẫn nội bộ (`safeReturnUrl`) và bỏ tham số callback. `logout()` = thu hồi refresh và access token ở `revocation_endpoint` rồi `end_session`; thu hồi lỗi thì vẫn đăng xuất SSO, luôn xóa phiên cục bộ; sau 10 giây (`LOGOUT_WAIT_MS`) mà trang chưa rời đi thì hiện "Không đăng xuất được" kèm nút thử lại. Phiên kết thúc giữa chừng (làm mới thất bại) hiện "Phiên đăng nhập đã kết thúc" kèm nút đăng nhập lại giữ URL hiện tại.

### 4. Cấu hình đọc lúc chạy từ `/config.json`

`main.ts` tải `/config.json` (`cache: 'no-store'`) trước `bootstrapApplication`: `apiBaseUrl`, `oidc.{authority, clientId, scope}`, `primeLicenseKey?`. `apiBaseUrl` và `authority` là URL http(s) tuyệt đối, không `/` cuối, không userinfo, query hay fragment; `apiBaseUrl` chỉ là origin (pathname `/`); khóa lạ trong `oidc` bị bỏ nên file không bật được tùy chọn nguy hiểm của thư viện. Lỗi thì hiện thông báo tĩnh tiếng Việt, không chép thân phản hồi. `environment*.ts` chỉ giữ cờ lúc build. Lý do: một bản build cho mọi môi trường (CDN), e2e trỏ bản production tới stack thử. Thêm `/config.local.json` tùy chọn **chỉ để đặt `primeLicenseKey` ở máy dev** (mục "Giấy phép PrimeNG"): mọi sự cố của file này bị bỏ qua im lặng, mọi trường khác trong đó bị bỏ qua, để một file đặt nhầm không đổi được nơi gửi token.

### 5. `Idempotency-Key` tạo ở chỗ gọi; chỉ `GET`/`HEAD` tự thử lại

`IdempotentCommand<T>` sinh khóa `crypto.randomUUID()` ở mỗi `execute()` (mỗi lần bấm); `retry()` gửi lại đúng khóa; đang chạy thì `execute()`/`retry()` ném `CommandPendingError` (`pending` là signal để tắt nút gửi). 409 `MEP-API-IDEMPOTENCY-IN-PROGRESS` → tự gửi lại cùng khóa tối đa 3 lần, cách 2 giây. Khóa đi qua `HttpContextToken` `IDEMPOTENCY_KEY` (`withIdempotencyKey`); `idempotencyInterceptor` gắn header cho `POST` tới lõi và **ném lỗi trước khi gửi** nếu thiếu hay sai dạng khóa, không bao giờ tự sinh. `retryInterceptor` chỉ thử lại `GET`/`HEAD` tới lõi khi status 0, 502, 503, 504: tối đa 3 lần, chờ `500·2^n` ms cộng nhiễu 0–250 ms; 500 không thử lại; `SKIP_RETRY` tắt; thao tác ghi không bao giờ tự thử lại (người dùng bấm "Thử lại" là `IdempotentCommand.retry()`, cùng khóa).

### 6. Chuỗi interceptor và lỗi theo `code`

Thứ tự (`provideMepHttp()`), request đi từ ngoài vào trong, lỗi quay ngược:

1. `problemInterceptor`: thấy lỗi cuối cùng sau khi thử lại đã hết, đổi `HttpErrorResponse` thành `ApiError` (`status`, `code`, `title`, `detail`, `traceId`, `errors[]`); thân không phải problem+json thành `MEP-WEB-UNEXPECTED`, status 0 thành `MEP-WEB-NETWORK` (mã chỉ của giao diện mang tiền tố `MEP-WEB-`).
2. `retryInterceptor` (quyết định 5): đứng trước `auth` nên mỗi lần thử lại chạy lại `auth` và lấy token hiện tại.
3. `idempotencyInterceptor`: kiểm khóa trước khi hỏi token.
4. `authTokenInterceptor`: gắn `Authorization: Bearer` sát lúc gửi, **chỉ** khi `isCoreApiUrl` (so `origin` sau khi chuẩn hóa bằng `new URL` và `pathname` bắt đầu `/api/`): token không bao giờ tới Keycloak (kể cả token endpoint, vì request của thư viện OIDC cũng qua chuỗi này), origin khác hay host giả kiểu `localhost:8180.evil.test`.

Cả bốn chỉ đụng request tới lõi. **401 từ lõi:** làm mới token một lần cho mọi 401 đồng thời (`AuthService.refreshSession()`, single-flight), gửi lại request đúng một lần (cùng thân, header, `Idempotency-Key`); vẫn 401 hay làm mới thất bại thì `login()` một lần (gộp trong 10 giây) rồi trả `ApiError` 401. `ERROR_POLICY` (`core/errors/error-policy.ts`) ánh xạ mọi mã `MEP-API-*`, `MEP-PLT-*` của `ma-loi.md` sang cách xử lý (`field-errors`, `conflict-reload`, `relogin`, `forbidden`, `not-found`, `retry-same-key`, `busy-retry`, `document-state-reload`, `self-approval`, `numbering-unavailable`, `programming-error`, `show-detail`) theo cột "Giao diện nên"; `npm run check:error-codes` đỏ khi bảng TS và `ma-loi.md` lệch nhau theo bất kỳ chiều nào (`MEP-WEB-*` được miễn). Mã lạ hay `MEP-WEB-UNEXPECTED` xét status trước: 502/503/504 là `busy-retry` (proxy trả HTML vẫn có nút "Thử lại" cùng khóa), 5xx khác hiện câu chung, không tin `detail`. `ErrorPresenter.present` hiện thông báo qua `Notifier` trừu tượng (cài đặt ở `mep-ui`), luôn kèm `traceId` và nút chép; `applyFieldErrors` đặt lỗi `server` theo đường `lines[0].quantity`.

### 7. `UpdatesService`: một vòng hỏi 15 giây cho cả ứng dụng

Máy trạng thái (`core/updates/updates.service.ts`):

- `start()`: đang chạy thì bỏ qua; ngược lại đăng ký `visibilitychange` và, nếu tab hiện, hỏi ngay. Chỉ một timer (`setTimeout`, không `setInterval`) và một request đang bay; timer chỉ hẹn khi request xong.
- Mỗi lần hỏi: `GET /api/updates`, lần đầu không `since`, sau đó `since` là `version` nguyên chuỗi (không qua số, `"9007199254740993"` đi qua nguyên vẹn); request mang `SKIP_RETRY` và `SILENT_ERRORS`.
- Thành công: lỗi về 0; `reset` → mọi `listener.reset()`, ngược lại gom `changes` theo `topic` → `changed(ids)`; `hasMore` → hỏi tiếp ngay, tối đa 10 lần liền (`MAX_FOLLOW_UPS`), ngược lại hẹn 15 giây (`INTERVAL_MS`, viết cứng theo ADR 0007, không đọc từ `config.json`).
- Lỗi: 401 → `stop()` (đăng nhập lại là việc của `problemInterceptor`); lỗi khác → hẹn `min(15 s × 2^lỗi, 300 s)` (30, 60, 120, 240, 300 giây); từ lần lỗi thứ 3 liền `connectionLost` bật (shell hiện băng "Mất kết nối…"), thành công thì tắt. Thân 200 sai dạng (không phải đối tượng, thiếu `changes`, `version` rỗng hay không phải chuỗi) tính như một lần lỗi: giãn cách như trên và giữ `version` cũ, vòng không chết.
- `visibilitychange`: ẩn → hủy timer (request đang bay chạy nốt, không hẹn vòng mới); hiện khi đang chạy → hỏi ngay, **trừ** khi đang giãn cách do lỗi: khi đó chỉ hẹn phần còn lại của giãn cách (quá hạn rồi thì hỏi ngay), để đổi tab liên tục không vượt backoff.
- Listener ném lỗi không chặn listener khác hay vòng hỏi. `stop({ resetVersion: true })` khi đăng xuất hay đổi người dùng; phản hồi trễ của request cũ bị bỏ (so danh tính request).

Shell bật vòng hỏi khi đã đăng nhập và phiên (`/api/me`) sẵn sàng, tắt khi không còn. Store đăng ký bằng `UpdatesService.watch(topic, listener)` (trả hàm hủy), tự tải lần đầu và tải lại khi `reset`.

### 8. State: NgRx SignalStore, `withPagedList` và `withDocument`

Không global store. `withPagedList` (`core/state`): `page/size/sort/filter` là truy vấn đã yêu cầu, `items/totalItems/totalPages` là kết quả tốt gần nhất; `rxMethod` + `switchMap` (request mới hủy cũ); `size` ngoài 1–200, `page` âm, `sort` sai dạng thì ném `RangeError` trước khi gửi (lõi không tự kẹp); `setSort`/`setFilter` về trang 0; sự kiện change feed và `reset` gộp trong 300 ms rồi `reload()`; lỗi chỉ đặt `error` trong state (màn hình hiện kèm nút tải lại), không thông báo nổi. `withDocument`: `load` lưu `etag`; `save` gửi `If-Match` bằng `etag` nguyên chuỗi, chốt **một lần lúc bấm**: nút "Thử lại" sau lỗi tạm thời gửi lại đúng `If-Match` đó dù kho đã nhận ETag mới qua tải ngầm (lệch thì lõi trả 409 và hộp thoại xung đột hiện ra; nếu lần đầu thực ra đã ghi mà phản hồi mất thì "Thử lại" cũng ra 409, an toàn, không ghi đè); `load(cùng id)` và `reload()` không làm gì khi đang lưu hay chuyển trạng thái (lần GET bắt đầu giữa lúc ghi không hủy được và có thể làm `doc`/`etag` lùi); `transition('submit' | 'approve' | 'returnToDraft')` mỗi lần một `IdempotentCommand` mới, `retryLast()` giữ khóa cho lỗi tạm thời; 409 `MEP-API-CONFLICT` → `conflict`, hộp thoại "Tải lại / Giữ bản đang sửa"; `MEP-PLT-DOCUMENT-INVALID-STATE` → tải lại ngầm; sự kiện của chứng từ đang mở → tải lại trừ khi đang lưu hay đang xung đột. Store cấp ở route hay component, không `providedIn: 'root'`.

Hai ngoại lệ có hạn của "không viết tay kiểu API", vì `openapi.json` chưa có endpoint danh sách hay chứng từ: `PageResult<T>`/`ListQuery` (`core/state/paging.ts`) chép theo `vn.mep.platform.kernel.PageResult`; `DocumentStatus` (`shared/document`) chép theo kernel; `ApprovalHistoryEntry` tạm đến khi GĐ 0 có bảng luồng duyệt. Endpoint danh sách hay chứng từ đầu tiên (GĐ 0) phải thêm test kiểu khẳng định kiểu sinh ra gán được cho bản chép, hoặc bỏ bản chép.

### 9. `mep-ui` bọc PrimeNG 22, preset Aura, bản dịch tiếng Việt

`primeng` 22.1.6, `@primeuix/themes` 3.1.1, `primeicons` 8.0.2, `@angular/cdk` 22.3.0. `provideMepUi(options?)` là điểm cấu hình duy nhất: `providePrimeNG` với `MepPreset` (Aura, primary `blue`, bo góc nhỏ hơn, bảng đặc hơn; không dark mode, ripple tắt, CSS layer `primeui` để CSS của ứng dụng luôn thắng mà không cần `!important`), bản dịch `PRIMENG_VI` viết tay (spec so đủ khóa với bản mặc định của PrimeNG, nâng PrimeNG thêm khóa thì đỏ), khóa giấy phép, `MessageService`, `ConfirmationService`, `Notifier` → `MepNotifier`. Locale `vi`, `DEFAULT_CURRENCY_CODE` `VND`, giờ `+0700` (`provideViLocale()`). Thành phần: `mep-money`, `mep-quantity`, `mep-date` (rỗng không hiện, sai hiện `—` kèm `title`, không ném lỗi ra trang), `mep-document-status`, `mep-field-error` (hiện khi `touched || dirty`), `mep-notify-host` (đặt một lần ở gốc `App`), `mep-data-table` (bọc `p-table` lazy, chỉ phát `pageChange`/`sortChange` khi khác đầu vào), `mep-lookup` (bọc `p-autoComplete`, `ControlValueAccessor` giữ `id`, debounce 300 ms, `forceSelection`), `mep-lifecycle-actions` (output gửi duyệt tên `submitForApproval`, vì `submit` trùng sự kiện DOM của form; người lập thấy dòng chữ "Người lập không được tự duyệt" thay cho tooltip), `mep-approval-history`, `mep-nav-menu`, `mep-breadcrumb` (hai thành phần cuối dựng bằng HTML, không lộ `MenuItem` của PrimeNG). Không kiểu PrimeNG nào lọt qua `index.ts` (spec ghim danh sách export). Giấy phép: xem mục riêng dưới.

`*mepCan="'mã'"` (có `else`) ở `shared/permissions`, đọc token `PERMISSIONS` (`Signal<ReadonlySet<string>>`) do `core` cấp từ `SessionStore.permissions`, vì `shared` không được import `core`. Tập quyền là hợp `permissions` và `grants[].permission` của `/api/me`; principal không phải `USER` hay thiếu `tenantId` thì không có quyền nào (đóng mặc định). Guard `requirePermission`/`requireModule` (`canMatch`) kiểm đăng nhập trước rồi tới quyền, thiếu quyền về `/khong-co-quyen`. Giao diện chỉ ẩn/khóa; lõi vẫn kiểm quyền cuối cùng.

### 10. `/dev/showcase` chỉ ở bản dev

`dev-routes.ts` thay bằng `dev-routes.prod.ts` (mảng rỗng) qua `fileReplacements` của cấu hình `production`. `npm run check:dist` (bước cuối của `verify`) đỏ khi bản production chứa `data-mep-showcase`, `dev/showcase` hay file `config.local.json`; `assets` của `production` còn loại `config.local.json` khi chép `public/`. Showcase đứng ngoài shell, không cần đăng nhập, trình bày mọi thành phần `mep-ui` (số tiền lớn hơn 2^53, bốn trạng thái, bảng và tra cứu giả).

### 11. Kiểm thử

Vitest 5 qua `ng test` (`@angular/build:unit-test`, jsdom) cho code ứng dụng; `node --test` cho công cụ (luật ESLint, script `check:*`; chạy theo glob vì Node 24 coi thư mục `eslint` là module). Playwright chạy trên stack thật bằng `e2e/stack.sh test`: project compose `mep-m7check` (cổng gốc 19000: PostgreSQL 19432, Keycloak 19280, api 19180, quản lý 19182; không bao giờ đụng project `mep`) gồm PostgreSQL, Keycloak và `core-api` (ảnh dựng từ JAR, profile compose `app`, Spring `api,dev`) chạy với `MEP_WEB_ORIGIN=http://localhost:4300` và `MEP_SECURITY_USER_CLIENTS=mep-web` (chứng minh danh sách client của production là đủ); bản build production phục vụ bởi `e2e/serve-dist.mjs` ở 4300 với CSP thật. Bài e2e: đăng nhập PKCE `S256` → shell hiện người dùng và mã tenant → `/api/me` mang Bearer, không request nào tới Keycloak mang `Authorization` → menu theo quyền → vòng hỏi 15 giây (đồng hồ giả của Playwright), dừng khi ẩn tab, hỏi đúng một lần khi hiện lại → đăng xuất về trang đăng nhập Keycloak; cộng 401 giả → một lần làm mới bằng refresh token và gửi lại với token mới, showcase không có ở bản production, liên kết sâu `/sales` khi chưa đăng nhập đi thẳng tới Keycloak rồi về đúng trang. Mọi bài đỏ khi có vi phạm CSP hay lỗi console của ứng dụng.

### 12. Phía lõi chỉ đổi hợp đồng OpenAPI và realm

Lõi chỉ đổi ở Task 1 (quyết định 2) và Task 2 (quyết định 3). CORS của lõi không đổi: origin từ `MEP_WEB_ORIGIN`; header gửi được **chỉ** `Authorization`, `Content-Type`, `Idempotency-Key`, `If-Match`; header đọc được `ETag`, `Location`, `Idempotent-Replayed`.

### 13. CI và Dependabot

Job `web` (Node theo `mep-web/.nvmrc`, `npm ci`, `npm run verify`) chạy song song với job Maven; job `web-e2e` cần `static-and-unit` và `web`, dựng JAR rồi chạy `bash e2e/stack.sh test`, tải log (gồm thư mục ẩn `e2e/.out`) khi lỗi. Dependabot `npm` cho `/mep-web` theo nhóm họ gói, bỏ qua major của `@angular/*`, `primeng`, `@ngrx/*`, `angular-auth-oidc-client`, `angular-eslint`, `typescript` (nâng có kế hoạch như Spring Boot). `npm run verify` = `format:check`, `lint`, `check:api`, `check:error-codes`, `test` (Vitest rồi `test:tools`), `build`, `check:dist`. Ghim chính xác: `.npmrc` `save-exact=true`, `engine-strict=true`; `engines.node` `^24.15.0`; `.nvmrc` `24.18.0`; không `--force`, `--legacy-peer-deps`, `overrides`.

### 14. Header hiện mã tenant rút gọn

`/api/me` chưa có tên tenant (bảng `plt.tenant` là việc của GĐ 0), nên header hiện UUID tenant rút gọn `0193a000…000a` (8 ký tự đầu, `…`, 4 ký tự cuối), `title` là UUID đầy đủ. Cập nhật 2026-12-08: `/api/me` đã có `tenantName` ([ADR 0021](0021-so-tenant-plt-tenant.md)); header hiện tên doanh nghiệp, chỉ rơi về mã rút gọn khi thiếu tên.

### 15. Số hiệu ADR

ADR này là 0018 (để dành từ M5/M6; ADR 0019 của M6 viết trước).

### Các quyết định kèm theo

**Tiền và số.** Tiền, số lượng, đơn giá và `version` của change feed luôn là chuỗi (`DecimalString`, kiểu thường có JSDoc, không brand vì JSON là chuỗi thường). Luật `mep/no-number-coercion` chặn `Number(…)`, `new Number(…)`, `parseFloat`, `parseInt`, `Number.parseFloat/parseInt`, `+` một ngôi (trừ literal số) và `.map(Number)` trong `src/app/**` trừ `shared/decimal/**` và `api/generated/**`; `@typescript-eslint/restrict-plus-operands` (typed lint) bắt `"1000" + 1`; tắt luật phải ghi lý do sau `--` (`eslint-comments/require-description`). Luật này là **dây báo cho ép số tường minh, không phải bằng chứng**: `-x`, `x * 1`, `Math.round(x)`, `globalThis.Number` và `.toNumber()` trên giá trị trả về của `dec()` không bị bắt; TypeScript strict phủ phần số học trên chuỗi. Chỉ `shared/decimal` import `decimal.js` (`no-restricted-imports` chặn nơi khác, kể cả `import type`) và chỉ nó làm tròn hay tính toán: decimal.js 10.6.0, `precision: 40`, `ROUND_HALF_UP` (khớp [ADR 0015](0015-lam-tron-half-up.md)), không ký pháp khoa học, không `-0`; `sum`/`multiply` ném lỗi khi kết quả quá 40 chữ số có nghĩa thay vì mất chữ số im lặng. Hiển thị: **làm tròn bằng decimal.js trước, `Intl.NumberFormat('vi-VN')` chỉ nhóm nghìn** (nhận chuỗi, `maximumFractionDigits` bằng đúng scale nên Intl không còn gì để làm tròn): một chỗ làm tròn duy nhất, không phụ thuộc mặc định ICU của từng trình duyệt. Giả định trình duyệt: `Intl.NumberFormat` v3 nhận chuỗi (Chrome 106, Firefox 116, Safari 15.4); kiểu lib của TypeScript chỉ khai `number | bigint` nên có một chỗ ép kiểu có chú thích. VND scale 0, số lượng và đơn giá tối đa 4 số lẻ (bỏ 0 thừa). `viDate` không dùng `DatePipe`: tự đổi thời điểm có múi giờ sang `+0700`, ngày không giờ giữ nguyên (tránh `LocalDate` bị dịch theo giờ máy). `parseViDecimalInput('1.250.000,5')` → `'1250000.5'` theo quy ước vi-VN (dấu chấm nhóm nghìn, phẩy thập phân).

**CSP và CSS quan trọng.** Bản production phải chạy dưới CSP của `e2e/serve-dist.mjs`: `default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; connect-src 'self' <lõi> <Keycloak>; img-src 'self' data:; font-src 'self' data:; frame-ancestors 'none'; base-uri 'self'; form-action 'self' <Keycloak>` (`style-src 'unsafe-inline'` vì PrimeNG chèn thẻ style lúc chạy; không có `script-src 'unsafe-inline'`). Vì vậy `angular.json` đặt `optimization.styles.inlineCritical: false` ở cấu hình `production`: mặc định bộ tối ưu (beasties) chèn CSS quan trọng kèm một **script nội tuyến** đổi `media="print"` của stylesheet chính, `script-src 'self'` chặn nó nên CSS chính không bao giờ được áp và console báo vi phạm (e2e bắt được ở Task 14). Cái giá: stylesheet tải thường, chặn render một request (~15 kB). Phương án thay (băm sha256 của script vào CSP) không chọn vì vỡ khi Angular đổi script.

**Ngân sách bundle.** Gói đầu đo lần cuối ở Task 14: 866,03 kB raw; `budgets` của `production`: cảnh báo 910 kB, lỗi 1100 kB (cảnh báo ≥ số đo × 1,05, lỗi là bội 100 kB nhỏ nhất ≥ số đo × 1,2 theo số đo của Task 13). 11 chunk feature mỗi chunk dưới 0,5 kB, không chứa PrimeNG. Số cuối của mốc ghi ở nhật ký `docs/phases/base/README.md`.

### Giấy phép PrimeNG

PrimeNG 22 **không phải mã nguồn mở**: `node_modules/primeng/LICENSE.md` là "PrimeUI License" thương mại của PrimeTek (trường `license` của npm là `SEE LICENSE IN LICENSE.md`); kế hoạch base giả định khác, ADR này sửa giả định đó.

- **Community (miễn phí)** chỉ cho tổ chức có doanh thu dưới 1 triệu USD/năm, **và** dưới 5 lập trình viên, dưới 10 nhân viên, dưới 3 triệu USD vốn bên ngoài; hỗ trợ tối đa 4 lập trình viên; **gia hạn hằng năm** bằng cách xác nhận còn đủ điều kiện.
- **Commercial**: theo từng lập trình viên, vĩnh viễn, kèm một năm cập nhật.
- Cần khóa hợp lệ. Kiểm khóa **ngoại tuyến, không telemetry, không kết nối mạng** (`@primeui/license-manager` 1.1.0, `providePrimeNG` có một initializer kiểm khóa theo ngày phát hành của bản đang dùng). Thiếu, sai hay hết hạn khóa: ứng dụng vẫn chạy nhưng PrimeNG ghi `console.warn('[PrimeUI] …')` và chèn biểu ngữ đỏ "Invalid PrimeUI License" cố định ở góc màn hình, trong **shadow DOM đóng** (không kiểm hay gỡ được từ ngoài, và giấy phép cấm gỡ cơ chế giấy phép). Ảnh hưởng e2e: không có khóa thì mọi lần chạy có biểu ngữ và cảnh báo đó (bài e2e lọc riêng dòng `[PrimeUI]`, không chụp ảnh so sánh).
- **Khóa lấy từ đâu:** `primeLicenseKey` trong `config.json` lúc chạy của từng môi trường (production), hoặc `public/config.local.json` ở máy dev (bị `.gitignore` và `.prettierignore`, loại khỏi `assets` của bản production, `check:dist` đỏ nếu lọt vào `dist`). `provideMepUi({ licenseKey })` nhận khóa qua tham số; khóa **không bao giờ được commit** vào repo, không hard-code, không log. Khóa nằm trong `config.json` công khai là bình thường (mã giao diện chạy ở trình duyệt nên khóa vốn lộ ra trình duyệt).
- **Quyết định của người dùng (ruling M7-R4):** giữ PrimeNG 22 và tự cấp khóa. Ai cấp khóa ở production và chuyện gì xảy ra khi MEP không còn đủ điều kiện Community là điểm chưa chốt "Giấy phép PrimeNG" ở `.claude/CLAUDE.md`.
- **Phương án rút lui:** thay PrimeNG bằng Angular Material/CDK sau cùng ranh giới `shared/ui`. Luật lớp giữ PrimeNG trong `shared/ui` (kể cả `core`), API công khai của `@ui` không lộ kiểu PrimeNG, nên chi phí là viết lại `shared/ui` (bảng, tra cứu, thông báo, preset, bản dịch), không phải các feature.

## Hệ quả

- **Phiên bản cài thật** (`package-lock.json`, đều đúng bản của kế hoạch): `@angular/*` 22.3.0 (gồm `cdk`, `build`, `cli`), TypeScript 6.0.2, `primeng` 22.1.6 (kéo theo `@primeuix/styled` 1.2.0, `@primeuix/styles` 3.1.1, `@primeicons/angular` 8.1.0, `@primeui/license-manager` 1.1.0), `@primeuix/themes` 3.1.1, `primeicons` 8.0.2, `@ngrx/signals` 22.0.1, `angular-auth-oidc-client` 22.0.3, `decimal.js` 10.6.0, `rxjs` 7.8.2, `@hey-api/openapi-ts` 0.99.0, `vitest` 5.1.2, `jsdom` 31.0.1, `@playwright/test` 1.65.1, `angular-eslint` 22.8.0, `eslint` 10.16.0, `@eslint/js` 10.0.1, `typescript-eslint` 8.74.0, `@eslint-community/eslint-plugin-eslint-comments` 4.8.1, `prettier` 3.10.1. **Lệch:** thêm `@types/node` 24.19.4 (chỉ để kiểm kiểu `e2e/`); `ng add angular-eslint` chọn `eslint`/`typescript-eslint` khác bản ghim, đã cài lại đúng bản; cờ `--test-runner` của `ng new` 22.3.0 đã deprecated (Vitest là mặc định); `test:tools` chạy theo glob (Node 24); CI dùng `actions/setup-node@v7` cạnh `actions/checkout@v5`; npm 11.16 cảnh báo `allow-scripts` (esbuild, lmdb…) khi cài, vô hại; lúc Task 11 kiểm, `npm audit` báo 5 lỗ hổng, đều trong cây phụ thuộc của `@hey-api/openapi-ts` (chỉ dev, không vào bundle).
- **Realm phải import lại ở máy dev.** M7 đổi client `mep-web` (origin 4300, `post.logout.redirect.uris`, scope tường minh, bỏ `offline_access`) mà realm chỉ import khi chưa có ([ADR 0013](0013-keycloak-xac-thuc-quyen-o-loi.md)): xóa realm `mep` ở `http://localhost:8280` (quản trị `admin`/`admin`) rồi `docker compose restart keycloak`. Không làm thì realm dev lệch file (thiếu origin 4300, `post.logout.redirect.uris` còn mặc định, còn `offline_access` ở optional scope) và hành vi ở máy dev khác hành vi đã ghim bằng test; e2e không bị vì dựng realm mới mỗi lần.
- **CORS chỉ bốn header** (quyết định 12): request tới lõi không được mang header tự đặt nào khác (preflight hỏng); cần header mới thì sửa `SecurityConfiguration` của lõi cùng lúc.
- **`crypto.randomUUID` cần ngữ cảnh an toàn** (HTTPS hoặc `localhost`): giao diện phục vụ qua HTTP ở host khác `localhost` không sinh được `Idempotency-Key`, mọi `POST` lỗi trước khi gửi.
- **Thu hồi token không vô hiệu hóa access token ở lõi:** lõi kiểm JWT cục bộ, nên sau đăng xuất access token đã phát vẫn được lõi nhận tới hết hạn (tối đa 330 giây: sống 300 giây cộng 30 giây lệch đồng hồ, ADR 0013; Cập nhật M8: bản đầu ghi 300 giây). Cùng cửa sổ với [ADR 0013](0013-keycloak-xac-thuc-quyen-o-loi.md) (Hai cửa sổ hiệu lực).
- **Nạp lại trang sau khi access token hết hạn** phải chuyển qua Keycloak (`checkAuth` không làm mới bằng refresh token đã lưu); phiên SSO của Keycloak còn thì thường không phải gõ lại mật khẩu (chưa kiểm đầu–cuối).
- **Nhân đôi tab dùng chung refresh token:** trình duyệt chép `sessionStorage` sang tab mới; hai tab làm mới cùng một refresh token thì Keycloak (dùng lại 0 lần) thu hồi phiên và một tab bị đăng xuất. Chấp nhận; mở tab mới bình thường (không nhân đôi) không bị.
- **Route của ứng dụng không được dùng query** `code`, `state`, `session_state`, `iss`, `error`, `error_description`: đó là tham số callback của Keycloak, thư viện coi URL có chúng là callback và `AuthService` bỏ chúng khỏi `returnUrl`.
- **Mọi `POST` từ giao diện đi qua `IdempotentCommand`** (hoặc tự đặt `withIdempotencyKey`): thiếu khóa là lỗi trước khi gửi, không phải 400 của lõi.
- **Đổi API thì sinh lại kiểu cùng commit:** `npm run gen:api` sau khi cập nhật `docs/api/openapi.json`; `check:api` của job `web` đỏ nếu quên. Thêm mã lỗi ở `ma-loi.md` thì thêm dòng ở `error-policy.ts` (`check:error-codes`).
- **Giới hạn đã biết, chưa kiểm ở trình duyệt thật:** hành vi của `mep-lookup` (chọn mục trong lúc đang tìm, danh sách có đóng hẳn không) chỉ kiểm bằng jsdom; showcase chỉ có ở bản dev nên e2e chạy bản production không phủ. Token hết hạn thật (300 giây) và việc làm mới chủ động 30 giây trước hạn chưa kiểm đầu–cuối (e2e chỉ dùng 401 giả); một lần làm mới lỗi mạng có thể làm vòng kiểm định kỳ của thư viện dừng, khi đó 401 kế tiếp vẫn được làm mới một lần nhờ `problemInterceptor`. Job `web-e2e` chưa chạy thật trên CI (chỉ actionlint). Không kiểm hình ảnh (căn phải, `tabular-nums`, màu).
- Máy dev ít RAM: mỗi lúc một tiến trình nặng (`ng build`/`ng test`, Maven, stack Docker); stack e2e dùng tới ~2,2 GiB trong VM Docker (Keycloak lúc khởi động ~1,8 GiB).

## Xem lại khi

- `@hey-api/openapi-ts` lên 1.0 (hoặc đổi định dạng bản sinh): đánh giá lại theo bảy tiêu chí, dùng `scripts/fixtures/contract.openapi.json` làm test cho bộ sinh.
- TypeScript 7 (trình biên dịch mới): kiểm lại typed lint, `expectTypeOf` của spec và bộ sinh kiểu.
- Cần chống XSS mạnh hơn hay token không được nằm trong trình duyệt: chuyển sang BFF (cookie `HttpOnly`), bỏ `sessionStorage`.
- ~~GĐ 0 đưa tên tenant vào `/api/me` (`plt.tenant`): header hiện tên thay mã rút gọn.~~ Đã làm (2026-12-08, ADR 0021): header hiện `tenantName`, thiếu tên thì rơi về mã rút gọn.
- ~~Endpoint danh sách hay chứng từ đầu tiên vào `openapi.json`: thêm test kiểu cho `PageResult`/`ListQuery`/`DocumentStatus` hoặc bỏ bản chép; thêm `putWithETag`/`postWithETag` vào `ApiClient`.~~ Đã làm (2026-12-28, phần 1d của đợt giao diện): `contract.spec.ts` so các kiểu này với kiểu sinh ra, `ApprovalHistoryEntry` bỏ và dùng `DocumentHistoryEntry`. Ngưỡng cảnh báo của gói đầu lên 965 kB (đo được 917 kB).
- DTO tiền đầu tiên thì kiểm `StringSchema` không bị sửa lây.
- PrimeNG lên major mới hoặc đổi điều khoản giấy phép, hoặc MEP không còn đủ điều kiện Community: quyết định mua Commercial hay rút lui sang Angular Material/CDK (mục "Giấy phép PrimeNG"); kiểm lại các phụ thuộc nội bộ đã ghi ở Javadoc của `mep-lookup` và `mep-data-table`.
