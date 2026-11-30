# M7 · Frontend base (`mep-web`) — Kế hoạch triển khai

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** `mep-web` là ứng dụng Angular 22 chạy với lõi thật. Người dùng đăng nhập Keycloak (code + PKCE); shell hiện tenant và người dùng lấy từ `GET /api/me`, menu theo quyền. Cả app có đúng một vòng hỏi `/api/updates` 15 giây, dừng khi tab ẩn. Lớp `mep-ui` bọc PrimeNG; SignalStore dùng lại cho danh sách và chứng từ. Mọi quy tắc có rào chắn tự động trong `npm run verify` và CI: ranh giới lớp, cấm ép số tiền, client sinh từ `openapi.json`, mã lỗi khớp `docs/api/ma-loi.md`, ngân sách bundle, showcase chỉ ở bản dev. Playwright chạy trên stack thật.

**Architecture:** một ứng dụng Angular standalone, zoneless, strict ở `mep-web/` (không Nx). Các lớp trong `src/app/`:
- `api/`: kiểu sinh từ `docs/api/openapi.json` (không sửa tay) cộng `ApiClient` mỏng trên `HttpClient`.
- `core/`: cấu hình chạy, auth, HTTP, lỗi, polling, phiên và quyền, state, layout.
- `shared/`: decimal, định dạng vi-VN, `*mepCan`, kiểu chứng từ, hợp đồng `Notifier`. `shared/ui` = `mep-ui`: nơi duy nhất import PrimeNG, công khai qua `index.ts`.
- `features/<module>/`: 11 module nạp lazy. `dev/`: showcase, bản production thay bằng mảng rỗng.

Ranh giới do plugin ESLint cục bộ `mep` chặn. URL lõi và Keycloak đọc lúc chạy từ `/config.json`, nên một bản build dùng cho mọi môi trường. Phía lõi chỉ đổi hợp đồng OpenAPI (Task 1) và realm (Task 2); CORS của lõi đã đủ.

**Tech Stack** (kiểm bằng `npm view` ngày 2026-11-30; implementer kiểm lại trước khi cài, ghi mọi lệch vào báo cáo task rồi vào ADR 0018):
- Node 24.18.0, npm 11.16.0 (Angular 22 cần Node `^22.22.3 || ^24.15.0 || >=26`, TypeScript `>=6.0 <6.1`). `@angular/cli`/`core`/`build`/`cdk` 22.3.0.
- `primeng` 22.1.6 (peer `@angular/cdk ^22.1.0`), `@primeuix/themes` 3.1.1, `primeicons` 8.0.2, `@ngrx/signals` 22.0.1, `angular-auth-oidc-client` 22.0.3, `decimal.js` 10.6.0, `@hey-api/openapi-ts` 0.99.0 (chọn ở Task 5).
- Test: `vitest` 5.1.2 (`@angular/build` 22.3 nhận `^4.0.8 || ^5.0.0`), `jsdom` 31.0.1, `@playwright/test` 1.65.1. Lint: `angular-eslint` 22.8.0, `eslint` 10.16.0, `typescript-eslint` 8.74.0 (peer TS `<6.1.0`), `@eslint-community/eslint-plugin-eslint-comments` 4.8.1, `prettier` 3.10.1.
- Phía lõi: Spring Boot 4.1.3, springdoc 3, Keycloak 26.8.

**Spec:** `docs/superpowers/specs/2026-11-22-base-be-fe-design.md`, mục "M7 · Frontend base". Việc mốc trước chuyển sang: `docs/phases/base/README.md` (nhật ký 2026-11-24, 2026-11-25, 2026-11-30) và memory `project-base-m1-viec-de-sau` (mục M7).

**Việc hoãn đưa vào M7:**
- `openapi.json`: `required`/nullable, kiểu `ProblemDetail` dùng chung, ghim `springdoc.api-docs.version`, `OpenApiDocumentIT` in chỗ lệch và kiểm "chỉ API lõi" trước khi ghi, test `POST /v3/api-docs` → 401, `StringSchema` dùng chung không bị sửa lây khi đánh dấu nullable (Task 1).
- Realm: `post.logout.redirect.uris` của `mep-web`; test ghim realm (bruteForce, xoay vòng refresh token, PKCE, không password grant ở `mep-web`/`mep-integration`, người dùng mới bắt buộc `tenant_id`) (Task 2). Nơi lưu token của SPA và `offline_access` (quyết định 3; Task 2, 7).
- Giao diện xử lý `reset=true` của `/api/updates` (Task 9) và mã `MEP-PLT-*` (Task 8). Câu cũ ở `mep-web/README.md:7` (Task 15).
- Từ M6: `MEP_WEB_ORIGIN` và `azp=mep-web` trong `mep.security.user-clients`: e2e chạy lõi với `MEP_SECURITY_USER_CLIENTS=mep-web` (Task 14), triển khai ghi ở `docs/ops/trien-khai.md` (Task 15).

**Không đưa vào M7:** IT cho 406/415/413 và nhánh chỉ-status của `/error` → **M8** (vệ sinh test lớp lỗi phía lõi; giao diện chỉ đọc `code`). Kiểm `StringSchema` với DTO tiền thật đầu tiên → **GĐ 0** (Task 1 mới chống sửa lây do chính converter của M7). Coverage frontend, SSR, PWA, dark mode → ngoài phạm vi.

## Global Constraints

- **RAM ~1–2 GB trống: mỗi lúc chỉ một tiến trình nặng** (`ng build`/`ng test`, Maven, hoặc stack Docker). Không để `ng serve` chạy nền khi chạy Maven hay e2e. `npx playwright install chromium` chỉ một lần (CI dùng `--with-deps`).
- Lệnh npm chạy trong `mep-web/` (PowerShell và Git Bash như nhau). Script bash (`e2e/stack.sh`) chạy bằng Git Bash, đặt `MSYS_NO_PATHCONV=1` như `infra/docker/smoke.sh`.
- Maven: JDK 21 (`$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.12.1'`), `spotless:apply` trước commit. Maven **không** build frontend (không frontend-maven-plugin).
- Ghim chính xác: `mep-web/.npmrc` có `save-exact=true`, `engine-strict=true`; `package.json` có `engines.node: "^24.15.0"`; `.nvmrc` = `24.18.0`. Trước khi cài: `npm view <gói>@<bản> version peerDependencies`. Không `--force`, `--legacy-peer-deps`, `overrides`; xung đột peer thì dừng và báo.
- Định danh tiếng Anh; chữ trên giao diện, comment, JSDoc, thông điệp lỗi, tên test (`describe`/`it`) tiếng Việt có dấu. Prettier: `singleQuote`, `printWidth: 120`, thụt 2, LF.
- Không sửa tay `src/app/api/generated/**` (lint và Prettier bỏ qua).
- Tiền, số lượng, đơn giá và `version` của change feed luôn là **chuỗi**; không `Number()`, `parseFloat`, `parseInt`, `+x` trên chúng. Chỉ `src/app/shared/decimal/**` làm tròn hay tính toán (decimal.js, `ROUND_HALF_UP`, khớp ADR 0015).
- Interceptor chỉ đụng request tới URL lõi (`isCoreApiUrl`, Task 7); token không bao giờ tới Keycloak hay host khác. Request tới lõi chỉ mang header CORS cho phép: `Authorization`, `Content-Type`, `Idempotency-Key`, `If-Match` (header tự đặt khác làm preflight hỏng).
- Phía lõi chỉ đổi ở Task 1 và Task 2. Task sau thấy cần sửa lõi thì dừng và hỏi.
- Docker: e2e chỉ dùng project `mep-m7check`, cổng gốc 19000. **Không bao giờ** `docker compose down -v` ở project `mep` (dữ liệu dev).
- Commit mỗi task với đúng thông điệp ghi ở task, trailer theo system reminder của phiên đang chạy. Không `--no-verify`, không `--amend`, không push.
- Mỗi task để `npm run verify` xanh (từ Task 3), và `.\mvnw.cmd -B verify -DskipITs` xanh khi chạm lõi.

## Quyết định có chủ ý (ruling của controller, ghi vào ADR 0018 ở Task 15)

1. **Một ứng dụng, không Nx.** `mep-ui` = `src/app/shared/ui`, công khai qua `index.ts` (alias `@ui`). `mep/layer-boundaries` chặn import sâu vào `mep-ui` và chặn `primeng*`/`@primeuix/*` ngoài `shared/ui/**`, kể cả ở `core`: chặt hơn spec ("feature không import PrimeNG"), đúng mục tiêu "đổi PrimeNG chỉ sửa một lớp". Sai thì tách thư viện npm bằng cách dời một thư mục, import `@ui` giữ nguyên.
2. **Sinh client: `@hey-api/openapi-ts`, chỉ sinh kiểu** (plugin `@hey-api/typescript`, không SDK), cộng `ApiClient` viết tay trên `HttpClient` để interceptor, `HttpContext`, `If-Match`, `observe: 'response'` chạy như thường. `openapi-typescript` 7.13.0 khai peer `typescript ^5.x`, xung đột TS 6.0 của Angular 22.3 (cần `overrides`, trái Global Constraints). `orval` 8.50.0 dùng được nhưng sinh service theo tag mà ta vẫn phải bọc. Task 5 spike theo tiêu chí cố định để xác nhận; hey-api trượt thì dùng orval và báo. Bản sinh commit ở `src/app/api/generated/`; `npm run check:api` (trong `verify`, CI) sinh lại và đỏ khi lệch. hey-api chưa 1.0 nên ghim đúng bản, nâng kèm diff.
3. **`angular-auth-oidc-client`, code + PKCE `S256`, client public `mep-web`; token ở `sessionStorage` (mặc định thư viện), không thuần bộ nhớ.** Đây là điểm **thách thức** giả định "token trong bộ nhớ": lưu thuần bộ nhớ thì `code_verifier`/`state` mất khi trang chuyển hẳn sang Keycloak và quay lại, không đăng nhập được. `sessionStorage` tách theo tab, mất khi đóng tab, không dùng `localStorage`. Access token 300 giây, refresh token xoay vòng (`revokeRefreshToken`, dùng lại 0 lần), làm mới trước hạn 30 giây. **Không xin `offline_access`**: cấu hình chạy từ chối, realm bỏ khỏi optional scope; refresh token gắn phiên SSO (nhàn rỗi 30 phút, tối đa 10 giờ). Giảm rủi ro XSS: CSP chặt (`script-src 'self'`, e2e chạy dưới CSP này), không `innerHTML` không qua sanitize. Xem lại khi cần chống XSS mạnh hơn → BFF (cookie `HttpOnly`).
4. **Cấu hình đọc lúc chạy từ `/config.json`** (`main.ts` tải trước `bootstrapApplication`): `apiBaseUrl`, `oidc.{authority, clientId, scope}`. `environment*.ts` chỉ giữ cờ lúc build. Lý do: một bản build cho CDN mọi môi trường; e2e trỏ bản production tới stack thử.
5. **`Idempotency-Key` tạo ở chỗ gọi, không trong interceptor.** `IdempotentCommand` tạo khóa (`crypto.randomUUID()`) mỗi `execute()` (mỗi lần bấm), `retry()` gửi lại đúng khóa; 409 `MEP-API-IDEMPOTENCY-IN-PROGRESS` → tự gửi lại cùng khóa tối đa 3 lần, cách 2 giây. Interceptor đọc `HttpContextToken` `IDEMPOTENCY_KEY`; `POST` tới lõi thiếu khóa thì ném lỗi trước khi gửi, không bao giờ tự sinh. Thử lại tự động chỉ cho `GET`/`HEAD` khi status 0, 502, 503, 504: tối đa 3 lần, chờ `500·2^n` ms + nhiễu 0–250 ms.
6. **Lỗi rẽ nhánh theo `code`.** Interceptor đổi `HttpErrorResponse` thành `ApiError` (`status`, `code`, `title`, `detail`, `traceId`, `errors[]`). `ERROR_POLICY` (mã → cách xử lý) theo cột "Giao diện nên" của `ma-loi.md`; `npm run check:error-codes` kiểm hai chiều. Mã chỉ của frontend mang tiền tố `MEP-WEB-`. Mọi thông báo lỗi hiện `traceId` kèm nút chép.
7. **`UpdatesService` một vòng cho cả app:** chuỗi `setTimeout` (không `setInterval`); 15 giây viết cứng theo ADR 0007, không đọc từ `config.json` (e2e dùng đồng hồ giả); lỗi → giãn gấp đôi, tối đa 5 phút; 401 → dừng; `hasMore` → hỏi tiếp ngay, tối đa 10 lần liền; `reset` → mọi store tải lại; request gắn `SKIP_RETRY`, `SILENT_ERRORS`.
8. **State chỉ NgRx SignalStore** (`withPagedList`, `withDocument`), không global store. Hai ngoại lệ có hạn của "không viết tay kiểu API": `PageResult<T>`/`ListQuery` chép theo `vn.mep.platform.kernel.PageResult`, `DocumentStatus` chép theo kernel, vì `openapi.json` chưa có endpoint danh sách hay chứng từ. Endpoint đầu tiên (GĐ 0) thêm test kiểu khẳng định kiểu sinh ra gán được cho bản chép (ghi ở `.claude/rules/frontend.md`).
9. **`mep-ui` bọc PrimeNG 22, preset Aura** (`definePreset`: primary, bo góc, mật độ bảng). Bản dịch PrimeNG tiếng Việt viết tay (`primeng-vi.ts`) có test đủ khóa; locale `vi`, giờ `+0700`. `provideMepUi()` là điểm cấu hình duy nhất. `*mepCan` ở `shared/permissions`, đọc token `PERMISSIONS` (Signal) do `core` cung cấp, vì `shared` không import `core`.
10. **`/dev/showcase` chỉ ở bản dev:** `dev-routes.ts` thay bằng `dev-routes.prod.ts` (mảng rỗng) qua `fileReplacements` của `production`; `npm run check:dist` đỏ khi bản production chứa `data-mep-showcase` hoặc `dev/showcase`. Showcase đứng ngoài shell, không cần đăng nhập.
11. **Kiểm thử:** Vitest qua `ng test` (`@angular/build:unit-test`, jsdom) cho code app; `node --test` cho công cụ (luật ESLint, script). Playwright trên stack thật bằng `e2e/stack.sh`: project `mep-m7check` gồm PostgreSQL, Keycloak, `core-api` (profile compose `app`, Spring `api,dev`, ảnh dựng từ JAR như `smoke.sh`) chạy với `MEP_WEB_ORIGIN=http://localhost:4300` và `MEP_SECURITY_USER_CLIENTS=mep-web` (chứng minh danh sách client của production là đủ); bản build production phục vụ bởi `e2e/serve-dist.mjs` ở 4300 có CSP. Realm thêm origin 4300 cho e2e; 4200 cho `ng serve`.
12. **Phía lõi chỉ Task 1 và Task 2.** CORS đã đủ, không đổi: origin từ `MEP_WEB_ORIGIN`; header gửi `Authorization`, `Content-Type`, `Idempotency-Key`, `If-Match`; header đọc `ETag`, `Location`, `Idempotent-Replayed`.
13. **CI:** job `web` (Node theo `.nvmrc`, `npm ci`, `npm run verify`); job `web-e2e` cần `static-and-unit` và `web`. Dependabot `npm` cho `/mep-web`, nhóm theo họ gói, bỏ qua major của gói gắn Angular (nâng có kế hoạch như Spring Boot).
14. **Header hiện mã tenant** (UUID rút gọn `0193a000…000a`, `title` đầy đủ) vì `/api/me` chưa có tên tenant (`plt.tenant` là GĐ 0). Ghi thành điểm chưa chốt ở Task 15.
15. **Số ADR 0018** (để dành từ M5/M6).

## Review Focus

1. Token lọt ra ngoài lõi: Keycloak, origin khác, host giả `http://localhost:8180.evil.test`; interceptor chạy cả trên request của chính thư viện OIDC (token endpoint). Task 7, 8.
2. `Idempotency-Key`: mỗi lần bấm một khóa, thử lại giữ khóa, `POST` thiếu khóa bị chặn trước khi gửi, thử lại `GET` chạy lại interceptor auth (dùng token vừa làm mới). Task 8, 13.
3. Số lớn hơn 2^53 và số thập phân (tiền, số lượng, `version` `"9007199254740993"`): `+` nối chuỗi, `Intl` sai dấu phẩy/chấm. Task 6, 9.
4. Polling: hai vòng song song (`start()` hai lần), tab ẩn vẫn hỏi, giãn cách không reset, `reset`/`hasMore`, đổi người dùng mà giữ `version` cũ. Task 9, 14.
5. Rò ranh giới: showcase lọt production, PrimeNG ngoài `mep-ui`, client lệch `openapi.json`, realm sửa mà máy dev không import lại.

---

### Task 1: Hợp đồng OpenAPI cho client TypeScript (phía lõi)

**Files:**
- Create: `mep-core/src/main/java/vn/mep/platform/internal/web/NullabilityModelConverter.java`, `mep-core/src/test/java/vn/mep/platform/internal/web/NullabilityModelConverterTest.java`
- Modify: `mep-core/src/main/java/vn/mep/platform/internal/web/OpenApiConfiguration.java` (bean converter, `OpenApiCustomizer` cho `ProblemDetail`), `mep-core/src/main/resources/application.yml` (`springdoc.api-docs.version: openapi_3_1`)
- Test: `mep-core/src/test/java/vn/mep/platform/{OpenApiDocumentIT,OpenApiConventionsIT,ApiErrorHandlingIT}.java`, `mep-core/src/test/java/vn/mep/testsupport/web/MoneyProbeController.java` (thêm `@Nullable BigDecimal discount`)
- Modify: `docs/api/openapi.json` (sinh lại), `docs/api/ma-loi.md` (một câu trỏ tới schema `ProblemDetail`)

**Interfaces:**
- Consumes: record DTO `@NullMarked`/`@Nullable` (JSpecify, TYPE_USE); `ApiProblems` (8 member).
- Produces: mọi thuộc tính của schema sinh từ `record` nằm trong `required` (Jackson ghi cả `null`, không có `NON_NULL`); thành phần `@Nullable` có `type: [<kiểu>, "null"]`, `$ref` nullable thành `anyOf: [{$ref}, {type: "null"}]`. `components.schemas.ProblemDetail` (`type, title, status, detail, instance, code, traceId, errors`, cả 8 bắt buộc; `code` theo pattern của ma-loi, `traceId` `^[0-9a-f]{32}$`) và `FieldViolation` (`field`, `message`). Mỗi operation có `responses.default` → `application/problem+json` → `$ref ProblemDetail`.

- [ ] **Step 1: Write the failing tests.**
  - (a) `NullabilityModelConverterTest` (không Spring; `ModelConverters` của swagger-core chế độ 3.1 có converter, `readAll(MeResponse.class)`): `required` đủ 7 thuộc tính; `userId`, `tenantId`, `displayName` là `["string","null"]`, `name` chỉ `"string"`; `GrantResponse.orgUnitId` nullable; record thăm dò trong test có `@Nullable` kiểu `$ref` ra `anyOf`.
  - (b) `OpenApiConventionsIT`: `MoneyProbe.amount` vẫn `type: "string"`, `format: "decimal"`, trong `required`; `discount` là `["string","null"]`, `format: "decimal"` (không sửa lây `StringSchema` dùng chung); có `ProblemDetail`, `FieldViolation` đúng `required`; mọi operation có `default` problem+json; `openapi` = `3.1.0`.
  - (c) `OpenApiDocumentIT`: `POST /v3/api-docs` không token → 401, `$.code` = `MEP-API-UNAUTHENTICATED`; chế độ cập nhật gặp đường `/api/test/**` thì từ chối ghi; khi lệch, thông điệp liệt kê tối đa 50 JSON pointer khác nhau.
  - (d) `ApiErrorHandlingIT`: một 404 và một 401 (chuỗi bảo mật) có đủ 8 member, `errors` là mảng.
- [ ] **Step 2: Run** `.\mvnw.cmd -B -pl mep-core -am test "-Dtest=NullabilityModelConverterTest" "-Dsurefire.failIfNoSpecifiedTests=false"` và `.\mvnw.cmd -B -pl mep-core -am verify -DskipUTs "-Dit.test=OpenApiConventionsIT,OpenApiDocumentIT,ApiErrorHandlingIT" "-Dfailsafe.failIfNoSpecifiedTests=false" "-Dsurefire.failIfNoSpecifiedTests=false"`. Mong đợi (a)–(c) đỏ; (d) có thể đã xanh, ghi lại.
- [ ] **Step 3: Implement.** `NullabilityModelConverter` cài `io.swagger.v3.core.converter.ModelConverter`, bean package-private trong `OpenApiConfiguration` (springdoc tự nhận): gọi converter kế tiếp, lấy model đã định nghĩa trong `context`, chỉ xử lý `record` (xét `RecordComponent.getAnnotatedType().isAnnotationPresent(org.jspecify.annotations.Nullable.class)`), **chép** schema thuộc tính trước khi thêm `"null"` (instance `StringSchema` của `BigDecimal` dùng chung cho mọi thuộc tính tiền); lớp không phải record để nguyên, ghi ở Javadoc. `OpenApiCustomizer` thêm hai schema và response `default` (Javadoc nói vì sao không dùng `override-with-generic-response`). Diff của `OpenApiDocumentIT` đi đệ quy trên `JsonNode`. Javadoc tiếng Việt.
- [ ] **Step 4: Regenerate and run.** Lệnh cập nhật ở `CLAUDE.md` (`-Dmep.openapi.update=true`); rà diff `docs/api/openapi.json`: chỉ thêm `required`, kiểu nullable, `ProblemDetail`, `FieldViolation`, `default`. Chạy lại Step 2 → xanh; `.\mvnw.cmd -B verify -DskipITs` → xanh (Spotless, NullAway, ArchUnit).
- [ ] **Step 5: Commit** `feat(m7): openapi.json có required/nullable theo JSpecify và ProblemDetail dùng chung, ghim OpenAPI 3.1`

### Task 2: Realm Keycloak cho SPA và test ghim realm (phía lõi)

**Files:**
- Modify: `infra/keycloak/realm-mep.json` (client `mep-web`)
- Create: `mep-core/src/test/java/vn/mep/testsupport/security/RealmFileContractTest.java` (surefire, đọc bằng `tools.jackson`, tìm file như `OpenApiDocumentIT.committedPath`)
- Test: `mep-core/src/test/java/vn/mep/testsupport/security/KeycloakRealmIT.java`

**Interfaces:**
- Produces: `mep-web` có `redirectUris` `["http://localhost:4200/*", "http://localhost:4300/*"]`, `webOrigins` `["http://localhost:4200", "http://localhost:4300"]`, `attributes."post.logout.redirect.uris"` `"http://localhost:4200/*##http://localhost:4300/*"`; `defaultClientScopes` khai tường minh, giữ đủ mặc định của Keycloak 26 (`acr`, `basic`, `email`, `profile`, `roles`, `web-origins`; thiếu `basic` thì access token mất `sub`); `optionalClientScopes` không có `offline_access`.
- Consumes: `MepKeycloak` (Testcontainers, nạp đúng file realm).

- [ ] **Step 1: Write the failing tests.**
  - (a) `RealmFileContractTest` ghim: realm `bruteForceProtected`, `revokeRefreshToken` = true, `refreshTokenMaxReuse` = 0, `accessTokenLifespan` = 300; `mep-web` public, chỉ standard flow (implicit, direct, service account = false), `pkce.code.challenge.method` = `S256`, ba danh sách URI đúng như trên, mọi URI bắt đầu `http://localhost:`, không `*` trần hay `+`, không scope `offline_access`, có mapper audience `mep-core` và mapper `tenant_id`; `mep-integration` confidential, chỉ service account, không mapper `tenant_id`; `mep-dev-cli` chỉ direct grant; user profile `tenant_id` có `required.roles` = `[admin, user]`, `permissions.edit` = `[admin]`, pattern UUID chữ thường; mọi người dùng mẫu có `tenant_id`.
  - (b) `KeycloakRealmIT`: `mepWebRejectsPasswordGrant` và `mepIntegrationRejectsPasswordGrant` (`grant_type=password` → 4xx, `error` = `unauthorized_client`); `adminCannotCreateUserWithoutTenantId` (token quản trị realm `master` của container, `POST /admin/realms/mep/users` thiếu `tenant_id` → 400; nếu ra 201 thì **không nới test**, báo controller vì đó là lỗ hổng); `mepWebClientScopesExcludeOfflineAccess` (đọc client qua Admin API).
- [ ] **Step 2: Run** `.\mvnw.cmd -B -pl mep-core -am test "-Dtest=RealmFileContractTest" "-Dsurefire.failIfNoSpecifiedTests=false"` và `.\mvnw.cmd -B -pl mep-core -am verify -DskipUTs "-Dit.test=KeycloakRealmIT,KeycloakIT" "-Dfailsafe.failIfNoSpecifiedTests=false" "-Dsurefire.failIfNoSpecifiedTests=false"` → đỏ.
- [ ] **Step 3: Implement.** Trước khi sửa, in biểu diễn client `mep-web` từ container của IT để lấy đúng scope mặc định của 26.8; ghi danh sách vào báo cáo.
- [ ] **Step 4: Run** hai lệnh trên cùng `KeycloakIT`, `SecurityWebIT` → xanh.
- [ ] **Step 5: Commit** `feat(m7): realm mep-web cho SPA (origin 4200/4300, post logout, bỏ offline_access) và test ghim realm`

### Task 3: Khởi tạo `mep-web`, script npm, job CI `web`, Dependabot npm

**Files:**
- Create: `mep-web/**` do `ng new` sinh (giữ `README.md` cũ tới Task 15), `mep-web/.npmrc`, `.nvmrc`, `.prettierrc.json`, `.prettierignore`
- Modify: `mep-web/angular.json`, `package.json`, `tsconfig.json` (alias `@api/*`, `@core/*`, `@shared/*`, `@ui`, `@features/*`; `noUncheckedIndexedAccess` nếu không vỡ bản sinh), `.gitignore` (`/e2e/.out/`, `/playwright-report/`, `/test-results/`), `.github/workflows/ci.yml` (job `web`), `.github/dependabot.yml` (mục `npm`, bỏ comment "thêm ở M7")

**Interfaces:**
- Produces scripts: `start` (`ng serve`), `build` (production), `test` (`ng test --watch=false`; Task 4 nối `&& npm run test:tools`), `lint`, `format`, `format:check`, `verify` = `format:check && lint && test && build`. Task sau nối bước kiểm vào `verify`.

- [ ] **Step 1: Kiểm cờ** `npx --yes @angular/cli@22.3.0 new --help`; ghi cờ zoneless, runner test mặc định (Vitest từ Angular 21), `--ai-config`, `--ssr`.
- [ ] **Step 2: Sinh project** ở gốc repo: `npx --yes @angular/cli@22.3.0 new mep-web --directory=mep-web.new --style=scss --routing --ssr=false --prefix=mep --skip-git --skip-install --package-manager=npm --interactive=false` (thêm `--zoneless --test-runner=vitest --ai-config=none` nếu Step 1 có cờ và chưa là mặc định). Chuyển mọi thứ trừ `README.md` sang `mep-web/`, xóa `mep-web.new`, bỏ `.editorconfig` sinh ra (đã có ở gốc), giữ `.gitignore` của Angular; `cd mep-web; npm install`.
- [ ] **Step 3: Cấu hình.** `.npmrc`, `engines`, `.nvmrc`; Prettier ghim bản, `.prettierignore` (`dist`, `.angular`, `node_modules`, `src/app/api/generated`, `package-lock.json`, `*.md`); `npx ng add angular-eslint@22.8.0 --skip-confirmation` (flat config). Khẳng định: không `zone.js`, không `provideZoneChangeDetection`; target `test` dùng `@angular/build:unit-test` runner `vitest` (cài `jsdom` nếu builder đòi; nếu sinh karma thì chuyển theo hướng dẫn chính thức và ghi lại). Spec mặc định đổi sang tiếng Việt. Budget giữ mặc định; Task 13 chỉnh theo số đo.
- [ ] **Step 4: CI và Dependabot.** Job `web` (`ubuntu-latest`, `defaults.run.working-directory: mep-web`): `actions/checkout@v5`, `actions/setup-node` (major mới nhất đã kiểm) với `node-version-file: mep-web/.nvmrc`, `cache: npm`, `cache-dependency-path: mep-web/package-lock.json`, `npm ci`, `npm run verify`; độc lập với job Maven. Dependabot `npm`, `directory: /mep-web`, weekly; nhóm `angular` (`@angular/*`, `@angular-devkit/*`, `@schematics/angular`, `angular-eslint`, `typescript`), `primeng` (`primeng`, `@primeuix/*`, `primeicons`), `ngrx`, `testing` (`vitest`, `@vitest/*`, `jsdom`, `@playwright/test`), `lint` (`eslint`, `@eslint*`, `typescript-eslint`, `prettier`), `api-gen` (`@hey-api/*`); bỏ `semver-major` của `@angular/*`, `primeng`, `@ngrx/*`, `angular-auth-oidc-client`, `angular-eslint`, `typescript`. Kiểm workflow bằng actionlint qua Docker như M6.
- [ ] **Step 5: Run** `npm ci; npm run verify` → xanh; `npm ls zone.js` rỗng; `git status` không có `node_modules`, `dist`, `.angular`.
- [ ] **Step 6: Commit** `feat(m7): khởi tạo mep-web (Angular 22 zoneless strict, Vitest, ESLint, Prettier), job CI web và Dependabot npm`

### Task 4: Plugin ESLint `mep`: ranh giới lớp và cấm ép số

**Files:**
- Create: `mep-web/eslint/mep-plugin.js` (cùng kiểu module với `eslint.config.js`), `mep-web/eslint/mep-plugin.test.mjs`
- Modify: `mep-web/eslint.config.js`, `package.json` (`test:tools` = `node --test eslint scripts`)

**Interfaces:**
- Produces `mep/layer-boundaries`: lớp theo đường dẫn so với `src/app/`, giải cả đường tương đối lẫn alias, kiểm `import`, `export … from`, `import()`; file ngoài `src/app` không xét.

  | Lớp nguồn | Được import (ngoài gói npm thường) |
  |---|---|
  | `api/**` | `api` |
  | `shared/**` (trừ `ui`) | `shared`, `api` |
  | `shared/ui/**` | `ui`, `shared`, `api`, `primeng*`, `@primeuix/*` |
  | `core/**` | `core`, `shared`, `@ui` (chỉ `index.ts`), `api` |
  | `features/<m>/**` | cùng `<m>`, `core`, `shared`, `@ui` (chỉ `index.ts`), `api` |
  | `dev/**` | `dev`, `core`, `shared`, `@ui` (chỉ `index.ts`), `api` |
  | gốc `src/app/*.ts` | mọi lớp (kể cả `import()` feature), trừ PrimeNG và import sâu vào `ui` |

- Produces `mep/no-number-coercion` cho `src/app/**` trừ `shared/decimal/**`, `api/generated/**`: `Number(…)`, `new Number(…)`, `parseFloat`, `parseInt`, `Number.parseFloat/parseInt`, `+` một ngôi trên toán hạng không phải literal số.
- Cấu hình thêm: typed lint (`projectService`) với `@typescript-eslint/restrict-plus-operands` (`allowNumberAndString: false`) bắt `"1000" + 1`; `@eslint-community/eslint-comments/require-description` và `no-unlimited-disable` (tắt luật phải có lý do sau `--`); bộ recommended và accessibility của angular-eslint cho template.

- [ ] **Step 1: Write the failing tests.** `mep-plugin.test.mjs` dùng `RuleTester` của ESLint gắn `node:test`, tên file ảo dưới `src/app/...`; mỗi ô bảng ít nhất một ca hợp lệ và một ca vi phạm; thêm: `../accounting/x` từ feature khác, `@ui/table/x` từ feature, đường tương đối tới `shared/ui/index` từ `core` (hợp lệ), `import('primeng/button')`, `Number(order.amount)` và `+total` (vi phạm), `-1` và `Number` trong `shared/decimal` (hợp lệ). Thông điệp tiếng Việt, nói cách sửa.
- [ ] **Step 2: Run** `node --test eslint` → đỏ (chưa có plugin).
- [ ] **Step 3: Implement** plugin, nối vào `eslint.config.js`, `ignores`: `src/app/api/generated/**`, `dist`, `.angular`.
- [ ] **Step 4: Run** `node --test eslint` và `npm run verify` → xanh. Cố ý vi phạm bằng file tạm (`npx eslint <file>` thấy đỏ đúng luật, rồi xóa): (a) `src/app/features/sales/tmp.ts` import `primeng/button`; (b) file đó import `../accounting/tmp`; (c) `const n = Number(x.amount)`; (d) `// eslint-disable-next-line mep/no-number-coercion` không lý do. Ghi bốn kết quả vào báo cáo.
- [ ] **Step 5: Commit** `feat(m7): plugin ESLint mep — ranh giới lớp (mep-ui, feature, PrimeNG) và cấm ép số tiền/số lượng`

### Task 5: Client API sinh từ `openapi.json` (spike chọn công cụ) và `ApiClient`

**Files:**
- Create: `mep-web/openapi-ts.config.ts`, `src/app/api/generated/**` (sinh ra), `src/app/api/{api-client.ts,api-base-url.ts,index.ts,api-client.spec.ts}`, `mep-web/scripts/{check-api.mjs,check-api.test.mjs}`, `scripts/fixtures/contract.openapi.json`
- Modify: `package.json` (`gen:api` = `openapi-ts`; `check:api` = `node scripts/check-api.mjs`; `verify` thêm `check:api` sau `lint`)

**Interfaces:**
- Consumes: `docs/api/openapi.json` của Task 1.
- Produces: `API_BASE_URL: InjectionToken<string>`; `ApiClient` (root): `get<TData extends OperationData, TResponses>(data: Omit<TData, 'body'>, options?: ApiOptions): Observable<SuccessBody<TResponses>>`, `getWithETag` → `Observable<{ body; etag: string }>`, `post`, `put`, `delete`; `ApiOptions = { context?: HttpContext; ifMatch?: string }`; `OperationData = { url: string; path?: object; query?: object; body?: unknown }` (`{id}` qua `encodeURIComponent`, query bỏ `undefined`/`null`). Kiểu sinh cho `/api/me`, `/api/updates`, `ProblemDetail`, `FieldViolation`.

- [ ] **Step 1: Spike (scratchpad, không commit).** Chạy cả ba công cụ trên `docs/api/openapi.json` và fixture chép tay (chuỗi `format: decimal`, chuỗi nullable, `$ref` nullable `anyOf`, enum `$ref`, thuộc tính bắt buộc và tùy chọn, `default` problem+json). Tiêu chí, phải qua hết: (1) cài `--save-exact` không ép peer cạnh TS 6.0; (2) `decimal` → `string`; (3) `required` → không `?`, `["string","null"]` → `string | null`, enum → union; (4) hai lần sinh giống hệt từng byte, không dấu thời gian; (5) dùng được với `HttpClient` (interceptor, `HttpContext`, `If-Match`, đọc `ETag`); (6) không đưa runtime vào bundle trừ runtime chạy trên `HttpClient`; (7) có kiểu `ProblemDetail`. Ghi bảng kết quả vào báo cáo (Task 15 chép vào ADR). Mặc định hey-api chỉ sinh kiểu; trượt thì orval Angular client; cả hai trượt thì dừng và báo. Tên trùng `MeResponse` (schema và response của operation `me`): không đổi `operationId` ở lõi; cấu hình cách đặt tên nếu bản đã ghim hỗ trợ, không thì chấp nhận hậu tố số và `ApiClient` chỉ dùng `XxxData`/`XxxResponses`.
- [ ] **Step 2: Write the failing tests.** `check-api.test.mjs`: cây sinh khớp → thoát 0; sửa một byte ở bản sao tạm → thoát 1 và nêu tên file. `api-client.spec.ts` (`provideHttpClient()`, `provideHttpClientTesting()`): URL = `API_BASE_URL` + đường dẫn; thay `{id}`; bỏ query rỗng; `getWithETag` đọc `ETag` nguyên dạng (`"3"`); `ifMatch` đặt `If-Match`; `context` đi qua nguyên vẹn; `expectTypeOf(client.get<MeData, MeResponses>({ url: '/api/me' }))` là `Observable<MeResponse>` với `tenantId: string | null`.
- [ ] **Step 3: Run** `node --test scripts` và `npx ng test --watch=false --include="src/app/api/**/*.spec.ts"` → đỏ.
- [ ] **Step 4: Implement.** `npm install -D --save-exact @hey-api/openapi-ts@0.99.0`; config: input `../docs/api/openapi.json`, output `src/app/api/generated`, plugins `['@hey-api/typescript']`, không formatter/lint sau sinh (xem `npx openapi-ts --help` của bản đã ghim). `check-api.mjs` sinh vào `os.tmpdir()` rồi so từng file (thiếu, thừa, khác); lỗi: "chạy `npm run gen:api` trong mep-web và commit cùng `docs/api/openapi.json`".
- [ ] **Step 5: Run** `npm run gen:api; npm run verify` → xanh. Cố ý vi phạm: thêm một dòng vào `src/app/api/generated/types.gen.ts` → `npm run check:api` đỏ; hoàn tác.
- [ ] **Step 6: Commit** `feat(m7): kiểu API sinh từ openapi.json (@hey-api/openapi-ts), ApiClient trên HttpClient, kiểm lệch hợp đồng`

### Task 6: Decimal, định dạng vi-VN, locale `vi`

**Files:**
- Create: `src/app/shared/decimal/decimal.ts` (+ spec), `src/app/shared/format/{vi-format.ts,vnd.pipe.ts,quantity.pipe.ts,unit-price.pipe.ts,vi-date.pipe.ts,index.ts}` (+ spec), `src/app/core/config/locale.ts` (`provideViLocale()`: `registerLocaleData(localeVi)`, `LOCALE_ID` `'vi'`, `DEFAULT_CURRENCY_CODE` `'VND'`, `DATE_PIPE_DEFAULT_OPTIONS` `timezone: '+0700'`)

**Interfaces:**
- Produces: `type DecimalString = string` có JSDoc, không brand (JSON là chuỗi thường; chốt chặn là luật Task 4). `dec()`, `sum`, `multiply`, `roundHalfUp(value, scale)`, `compare`, `isValidDecimal`, `parseViDecimalInput('1.250.000,5')` → `'1250000.5' | null`; hàm trả số trả `DecimalString`; dùng `Decimal.clone({ precision: 40, rounding: ROUND_HALF_UP, toExpNeg: -40, toExpPos: 40 })`. `formatVnd`, `formatQuantity` (tối đa 4 số lẻ, bỏ 0 thừa), `formatUnitPrice` qua `Intl.NumberFormat('vi-VN')` nhận **chuỗi**. Pipe `vnd`, `quantity`, `unitPrice`, `viDate` (`'date'` → `dd/MM/yyyy`, `'datetime'` → `dd/MM/yyyy HH:mm`).

- [ ] **Step 1: Write the failing tests.** `formatVnd('1250000')` → `'1.250.000'`, `'-1250000'` → `'-1.250.000'`, `'12345678901234567890'` → `'12.345.678.901.234.567.890'`; `formatQuantity('12.5000')` → `'12,5'`, `'0.0001'` → `'0,0001'`, `'1.23456'` → `'1,2346'`; `roundHalfUp('2.5', 0)` → `'3'`, `'-2.5'` → `'-3'` (HALF_UP như Java); `sum(['0.1','0.2'])` → `'0.3'`; `parseViDecimalInput`: `'1.250.000,5'` → `'1250000.5'`, `'1,2,3'` và `'abc'` → `null`; `viDate` với `'2026-11-30T17:30:00Z'` → `'01/12/2026 00:30'`, `null` → `''`.
- [ ] **Step 2: Run** `npx ng test --watch=false --include="src/app/shared/**/*.spec.ts"` → đỏ.
- [ ] **Step 3: Implement.** `npm i --save-exact decimal.js@10.6.0`; chỉ `shared/decimal` import `decimal.js`. Xác nhận luật Task 4 không báo trong `shared/decimal` và báo khi feature tự gọi `parseFloat`.
- [ ] **Step 4: Run** Step 2 và `npm run verify` → xanh.
- [ ] **Step 5: Commit** `feat(m7): tiện ích decimal.js (HALF_UP), định dạng và pipe tiền/số lượng/ngày vi-VN, locale vi`

### Task 7: Cấu hình chạy, đăng nhập, phiên và quyền

**Files:**
- Create: `src/app/core/config/app-config.ts` (+ spec), `mep-web/public/config.json`, `src/app/core/auth/{auth.config.ts,auth.service.ts,auth-token.interceptor.ts,auth.guard.ts,core-api-url.ts}` (+ spec), `src/app/core/session/{session.store.ts,permission.guards.ts,index.ts}` (+ spec), `src/app/shared/permissions/{permissions.token.ts,can.directive.ts,index.ts}` (+ spec)
- Modify: `src/main.ts` (tải cấu hình rồi bootstrap; lỗi thì in thông báo tiếng Việt tĩnh vào `body`)

**Interfaces:**
- Produces: `AppConfig = { apiBaseUrl: string; oidc: { authority: string; clientId: string; scope: string } }`; `loadAppConfig(fetchFn = fetch)` gọi `/config.json` `cache: 'no-store'`, từ chối URL không tuyệt đối hoặc có `/` cuối, `scope` thiếu `openid` hoặc có `offline_access`; token `APP_CONFIG`.
- `isCoreApiUrl(url, apiBaseUrl)`: so `origin` sau `new URL(url, document.baseURI)` và `pathname` bắt đầu `/api/`.
- `buildOidcConfig(config)`: `responseType: 'code'`; `redirectUrl` = `postLogoutRedirectUri` = `${location.origin}/` (có `/` để khớp `/*` của realm); `silentRenew`, `useRefreshToken` = true; `renewTimeBeforeTokenExpiresInSeconds: 30`; `ignoreNonceAfterRefresh: true`; `autoUserInfo: false`; `secureRoutes: []` (dùng interceptor riêng).
- `AuthService`: `isAuthenticated: Signal<boolean>`; `init()` (`checkAuth`, sau callback về `returnUrl` lưu ở `sessionStorage` `mep.returnUrl`); `login(returnUrl?)`; `logout()` (`logoffAndRevokeTokens`). `authTokenInterceptor` chỉ gắn `Authorization: Bearer` khi `isCoreApiUrl`; `authGuard`.
- `SessionStore` (signalStore): `me`, `status`, `load()` gọi `/api/me`, `permissions: Signal<ReadonlySet<string>>`, `displayName`, `tenantId`, `can(code)`, `canAnyInModule(module)` (khớp tiền tố `<module>.`). `requirePermission(code)`, `requireModule(module)` là `canMatch`, thiếu quyền → `/khong-co-quyen`.
- `PERMISSIONS: InjectionToken<Signal<ReadonlySet<string>>>` (shared; core cấp bằng `SessionStore.permissions`); `*mepCan="'mã'"` có `else`.

- [ ] **Step 1: Write the failing tests.** `loadAppConfig`: thiếu field, URL tương đối, `/` cuối, `offline_access` → `Error` thông điệp tiếng Việt. Interceptor: `http://localhost:8180/api/me` có token; `http://localhost:8180.evil.test/api/me`, `https://evil.test/api/x`, `http://localhost:8280/realms/mep/protocol/openid-connect/token`, `http://localhost:8180/actuator/health` không. `authGuard` chưa đăng nhập → gọi `login('/sales')`, trả `false`. `SessionStore` từ `MeResponse` mẫu của `sales.a`: `can('sales.order:read')` đúng, `canAnyInModule('sales')` đúng, `canAnyInModule('sal')` sai, lỗi tải → `status = 'error'`. `*mepCan`: hiện/ẩn theo quyền, đổi signal thì cập nhật, nhánh `else`. `buildOidcConfig`: không `offline_access`, `redirectUrl` kết thúc `/`.
- [ ] **Step 2: Run** `npx ng test --watch=false --include="src/app/{core,shared}/**/*.spec.ts"` → đỏ.
- [ ] **Step 3: Implement.** `npm i --save-exact angular-auth-oidc-client@22.0.3 @ngrx/signals@22.0.1`. `public/config.json` mặc định dev: `http://localhost:8180`, `http://localhost:8280/realms/mep`, `mep-web`, `openid profile email`. Chưa nối vào `app.config.ts` (Task 13); test dùng provider riêng.
- [ ] **Step 4: Run** Step 2 và `npm run verify` → xanh.
- [ ] **Step 5: Commit** `feat(m7): cấu hình chạy config.json, đăng nhập Keycloak (code + PKCE), phiên /api/me, *mepCan và guard quyền`

### Task 8: Interceptor HTTP và chính sách lỗi theo mã

**Files:**
- Create: `src/app/core/http/{idempotency.ts,idempotency.interceptor.ts,retry.interceptor.ts,http-context.ts,index.ts}` (+ spec), `src/app/core/errors/{api-error.ts,problem.interceptor.ts,error-policy.ts,error-presenter.ts,form-errors.ts,index.ts}` (+ spec), `src/app/shared/notify/notifier.ts`, `mep-web/scripts/{check-error-codes.mjs,check-error-codes.test.mjs}`
- Modify: `package.json` (`check:error-codes`, nối vào `verify`)

**Interfaces:**
- Produces: `IDEMPOTENCY_KEY: HttpContextToken<string | null>`, `withIdempotencyKey(key, ctx?)`; `class IdempotentCommand<T> { constructor(send: (key: string) => Observable<T>); execute(): Observable<T> /* khóa mới */; retry(): Observable<T> /* cùng khóa; chưa execute thì ném */ }` (IN-PROGRESS → gửi lại cùng khóa tối đa 3 lần, cách 2 giây); `SKIP_RETRY`, `SILENT_ERRORS` (`HttpContextToken<boolean>`).
- `ApiError extends Error` (`status`, `code`, `title`, `detail`, `traceId`, `errors: FieldViolation[]`); mã frontend `MEP-WEB-NETWORK` (status 0), `MEP-WEB-UNEXPECTED` (thân không phải problem+json). `problemInterceptor` đổi lỗi thành `ApiError`; 401 từ lõi gọi `AuthService.login(url hiện tại)` một lần (gộp 401 đồng thời).
- `ERROR_POLICY: Record<string, ErrorPolicyKind>` đủ mọi `MEP-API-*`, `MEP-PLT-*` của ma-loi.md; loại: `field-errors`, `conflict-reload`, `relogin`, `forbidden`, `not-found`, `retry-same-key`, `programming-error`, `show-detail`, `busy-retry`, `document-state-reload`, `self-approval`, `numbering-unavailable`.
- `abstract class Notifier` (`error({title, detail, traceId, actions})`, `info(…)`, `confirmConflict({detail, traceId}): Observable<'reload' | 'cancel'>`); `ErrorPresenter.present(error, { reload?, retry? })`; `applyFieldErrors(form, error)` đặt `{ server: message }` theo đường `lines[0].quantity`, trả lỗi không khớp control nào.

- [ ] **Step 1: Write the failing tests.**
  - Idempotency: `POST` lõi có khóa → header đúng; `POST` lõi không khóa → lỗi trước khi gửi (`HttpTestingController` không thấy request); `POST` tới token endpoint Keycloak và `GET` không bị đụng. `IdempotentCommand`: hai `execute` → hai khóa khác; `retry` giữ khóa; IN-PROGRESS → ba lần cùng khóa (đồng hồ giả).
  - Retry: `GET` 503, 503, 200 → 3 request, độ trễ đúng; `POST` 503 → 1; `SKIP_RETRY` → 1; 4 lần lỗi → lỗi cuối.
  - Problem: problem+json → đủ trường; HTML 502 → `MEP-WEB-UNEXPECTED`, status 502; status 0 → `MEP-WEB-NETWORK`; hai 401 đồng thời → `login` đúng 1 lần.
  - Presenter (`Notifier` giả), mỗi loại một ca: `MEP-API-CONFLICT` → `confirmConflict` rồi `reload`; `MEP-API-INTERNAL` → `error` có `traceId`; `MEP-PLT-SELF-APPROVAL` → "cần người khác duyệt". `applyFieldErrors` với đường lồng.
  - `check-error-codes.test.mjs`: thiếu mã ở bảng TS → thoát 1; mã thừa không có trong ma-loi.md → 1; `MEP-WEB-*` được miễn.
- [ ] **Step 2: Run** `npx ng test --watch=false --include="src/app/core/{http,errors}/**/*.spec.ts"` và `node --test scripts` → đỏ.
- [ ] **Step 3: Implement.** `check-error-codes.mjs` đọc `../docs/api/ma-loi.md` (dòng bảng bắt đầu `` | `MEP- ``), trích khóa `'MEP-…'` của `error-policy.ts` bằng regex, báo lệch hai chiều.
- [ ] **Step 4: Run** Step 2 và `npm run verify` → xanh.
- [ ] **Step 5: Commit** `feat(m7): interceptor Idempotency-Key, thử lại GET có giãn cách, ProblemDetail thành ApiError, chính sách lỗi theo mã khớp ma-loi.md`

### Task 9: `UpdatesService` — một vòng hỏi 15 giây cho cả app

**Files:**
- Create: `src/app/core/updates/{updates.service.ts,updates.service.spec.ts,index.ts}`

**Interfaces:**
- Produces:
  ```ts
  @Injectable({ providedIn: 'root' }) class UpdatesService {
    static readonly INTERVAL_MS = 15_000;      // ADR 0007, không cấu hình được
    static readonly MAX_BACKOFF_MS = 300_000;
    static readonly MAX_FOLLOW_UPS = 10;
    readonly running: Signal<boolean>;
    readonly connectionLost: Signal<boolean>;  // ≥ 3 lần lỗi liền
    start(): void;
    stop(options?: { resetVersion?: boolean }): void;
    watch(topic: string, listener: { changed(ids: readonly string[]): void; reset(): void }): () => void;
  }
  ```
- Consumes: `ApiClient` (`UpdatesData`/`UpdatesResponses`), `DOCUMENT`, `SKIP_RETRY`, `SILENT_ERRORS`.
- Máy trạng thái:
  1. `start()`: đang chạy thì bỏ qua; ngược lại đặt `running`, tab hiện thì `pollNow()`, ẩn thì chờ.
  2. `pollNow()`: có request đang bay thì bỏ qua; hủy timer, `GET /api/updates` (có `since` thì truyền nguyên chuỗi `version`, lần đầu bỏ trống).
  3. Thành công: lỗi về 0, lưu `version` nguyên chuỗi; `reset` → mọi `listener.reset()`, ngược lại gom `changes` theo `topic` → `changed(ids)`; `hasMore` và chưa quá 10 lần → hỏi ngay, ngược lại hẹn 15 giây (chỉ khi tab hiện).
  4. Lỗi: 401 → `stop()`; khác → tăng lỗi, hẹn `min(15 s × 2^lỗi, 300 s)`.
  5. `visibilitychange`: sang ẩn hủy timer (request đang bay chạy tiếp nhưng không hẹn vòng mới); sang hiện khi `running` → `pollNow()` ngay.
  6. Listener ném lỗi không chặn listener khác hay vòng hỏi (`console.error`). `stop({ resetVersion: true })` khi đăng xuất.

- [ ] **Step 1: Write the failing tests** (`vi.useFakeTimers()`, `HttpTestingController`, ghi đè `document.visibilityState` bằng `Object.defineProperty` rồi phát `visibilitychange`): lần đầu không `since`; không request ở 14 999 ms, đúng một ở 15 000 ms có `since`; ẩn 5 phút → 0 request, hiện lại → 1 ngay; giãn cách 30/60/120/240/300/300 giây, thành công đưa về 15 giây; `reset=true` → `reset()` và lần sau dùng `version` mới; `hasMore` → hỏi ngay, dừng sau 10 lần; 401 → dừng; `start()` hai lần → mỗi chu kỳ một request; `watch` trả hàm hủy; `"9007199254740993"` đi qua nguyên vẹn; `connectionLost` bật sau 3 lỗi, tắt khi thành công; `stop({resetVersion:true})` → lần `start` sau không `since`.
- [ ] **Step 2: Run** `npx ng test --watch=false --include="src/app/core/updates/**/*.spec.ts"` → đỏ.
- [ ] **Step 3: Implement** đúng máy trạng thái trên.
- [ ] **Step 4: Run** Step 2 và `npm run verify` → xanh.
- [ ] **Step 5: Commit** `feat(m7): UpdatesService một vòng hỏi 15 giây, dừng khi ẩn tab, giãn cách khi lỗi, xử lý reset và hasMore`

### Task 10: SignalStore: `withPagedList`, `withDocument`

**Files:**
- Create: `src/app/core/state/{paging.ts,with-paged-list.ts,with-document.ts,index.ts}` (+ spec có store thử), `src/app/shared/document/{document-status.ts,approval-history.ts,index.ts}` (`DocumentStatus = 'DRAFT' | 'PENDING_APPROVAL' | 'APPROVED' | 'POSTED'`, nhãn Nháp, Chờ duyệt, Đã duyệt, Đã ghi sổ; `ApprovalHistoryEntry`)

**Interfaces:**
- Produces: `PageResult<T> = { items: T[]; page: number; size: number; totalItems: number; totalPages: number }`, `ListQuery<F> = { page; size; sort; filter: F }` (JSDoc "bản chép của `vn.mep.platform.kernel.PageResult`, quyết định 8").
- `withPagedList<T, F>(setup: () => PagedListConfig<T, F>)` (`setup` chạy trong injection context; config `load(q)`, `topic?`, `defaultSort?`, `defaultSize = 20`): state `items, page, size, sort, filter, totalItems, totalPages, loading, error: ApiError | null`; `load`, `setPage(page, size)` (size 1–200, ngoài khoảng ném lỗi: lõi không tự kẹp), `setSort('prop,asc')`, `setFilter(f)` (về trang 0), `reload`; `rxMethod` + `switchMap` (request mới hủy cũ); `UpdatesService.watch(topic)`: đổi/reset → `reload` gộp trong 300 ms, hủy ở `onDestroy`.
- `withDocument<T extends { id: string; status: DocumentStatus }>(setup)` (config `load(id) → {body, etag}`, `save(id, changes, ifMatch) → {body, etag}`, `transition(id, action: 'submit' | 'approve' | 'returnToDraft', ifMatch: string | null, key: string) → {body, etag}`, `topic?`): state `doc, etag, loading, saving, error, conflict`; computed `canEdit` (`DRAFT`), `isPosted`; `load(id)`, `save(changes)` (`If-Match` = `etag` nguyên chuỗi), `transition(action)` (mỗi lần một `IdempotentCommand` mới), `retryLast()` (giữ khóa). 409 `MEP-API-CONFLICT` → `conflict = true`, `ErrorPresenter.present` kèm `reload`; `MEP-PLT-DOCUMENT-INVALID-STATE` → tải lại; topic có id đang mở và không đang lưu → tải lại.

- [ ] **Step 1: Write the failing tests.** Danh sách: query đúng `page/size/sort` và lọc; request thứ hai hủy thứ nhất; ba sự kiện trong 300 ms → một `reload`; `reset` → `reload`; lỗi → `error`; `setPage(0, 201)` ném. Chứng từ: `load` lưu `etag`; `save` gửi `If-Match: "3"`; 409 → `conflict`, chọn "reload" thì tải lại; `transition` hai lần → hai khóa, `retryLast` → cùng khóa; INVALID-STATE → tải lại; sự kiện id khác → không tải lại.
- [ ] **Step 2: Run** `npx ng test --watch=false --include="src/app/core/state/**/*.spec.ts"` → đỏ.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** Step 2 và `npm run verify` → xanh.
- [ ] **Step 5: Commit** `feat(m7): SignalStore withPagedList (phân trang/sort/lọc, tải lại theo change feed) và withDocument (If-Match, chuyển trạng thái có Idempotency-Key)`

### Task 11: `mep-ui` (1): PrimeNG, theme, bản dịch, ô hiển thị, thông báo

**Files:**
- Create: `src/app/shared/ui/{index.ts,provide-mep-ui.ts,theme/mep-preset.ts,i18n/primeng-vi.ts,money/mep-money.ts,quantity/mep-quantity.ts,date/mep-date.ts,document-status/mep-document-status.ts,field-error/mep-field-error.ts,notify/mep-notifier.ts,notify/mep-notify-host.ts}` (+ spec mỗi thành phần)
- Modify: `src/styles.scss` (`primeicons`, thứ tự CSS layer), `package.json`

**Interfaces:**
- Produces: `provideMepUi()` = `providePrimeNG({ theme: { preset: MepPreset, options: { darkModeSelector: false, cssLayer: … } }, translation: PRIMENG_VI, ripple: false })` + `MessageService`, `ConfirmationService`, `{ provide: Notifier, useClass: MepNotifier }`.
- Component: `<mep-money [value]>` (căn phải, `tabular-nums`, âm có class `mep-negative`), `<mep-quantity [value]>`, `<mep-date [value] [mode]>`, `<mep-document-status [status]>` (severity DRAFT `secondary`, PENDING_APPROVAL `warn`, APPROVED `info`, POSTED `success`), `<mep-field-error [control]>` (lỗi `server` và validator thường dùng, tiếng Việt), `<mep-notify-host>` (toast + confirm dialog, đặt một lần trong shell). `MepNotifier` hiện `traceId` kèm nút chép.

- [ ] **Step 1: Write the failing tests.** `mep-money` hiện `1.250.000`, âm có `mep-negative`; nhãn và severity đúng cả bốn trạng thái; `mep-field-error` hiện thông điệp `server`; `PRIMENG_VI` có mọi khóa chuỗi cấp một của bản dịch mặc định PrimeNG 22 (lấy từ `TestBed.inject(PrimeNG).translation` khi chưa ghi đè), mảng tên ngày/tháng đúng độ dài; `MepNotifier.error` gọi `MessageService.add` có `traceId`; `confirmConflict` trả `'reload'` khi chấp nhận.
- [ ] **Step 2: Run** `npx ng test --watch=false --include="src/app/shared/ui/**/*.spec.ts"` → đỏ.
- [ ] **Step 3: Implement.** Kiểm peer rồi `npm i --save-exact primeng@22.1.6 @angular/cdk@22.3.0 @primeuix/themes@3.1.1 primeicons@8.0.2`. Chỉ `shared/ui/**` import PrimeNG (luật Task 4 xác nhận). Standalone, `OnPush`, `input()`/`output()` signal.
- [ ] **Step 4: Run** Step 2 và `npm run verify` → xanh.
- [ ] **Step 5: Commit** `feat(m7): mep-ui phần 1 — PrimeNG 22 preset Aura, bản dịch vi, ô tiền/số lượng/ngày, nhãn trạng thái chứng từ, lỗi field, thông báo`

### Task 12: `mep-ui` (2): bảng lazy, tra cứu từ xa, thanh thao tác vòng đời, lịch sử duyệt

**Files:**
- Create: `src/app/shared/ui/{table/mep-data-table.ts,lookup/mep-lookup.ts,lifecycle/mep-lifecycle-actions.ts,approval-history/mep-approval-history.ts,layout/mep-nav-menu.ts,layout/mep-breadcrumb.ts}` (+ spec); export qua `index.ts`

**Interfaces:**
- `<mep-data-table>` bọc `p-table` lazy: input `columns: MepColumn<T>[]` (`field`, `header`, `type: 'text' | 'money' | 'quantity' | 'date' | 'status'`, `sortable`), `rows`, `totalItems`, `page`, `size`, `sort`, `loading`; output `pageChange {page, size}` (`page = first / rows`), `sortChange: 'prop,asc' | 'prop,desc'`; `rowsPerPageOptions` `[20, 50, 100, 200]`; thông điệp rỗng tiếng Việt.
- `<mep-lookup>` bọc `p-autoComplete`, `ControlValueAccessor` giữ `id`: input `search: (term) => Observable<LookupOption[]>`, `minLength = 2`; debounce 300 ms, `forceSelection`, "Đang tìm…", "Không có kết quả".
- `<mep-lifecycle-actions>`: input `status`, `can: { edit, submit, approve, returnToDraft, delete, reverse }`, `isCreator`, `busy`; output cùng tên hành động. DRAFT: sửa, gửi duyệt, xóa; PENDING_APPROVAL: duyệt (ẩn khi là người lập, tooltip "Người lập không được tự duyệt"), trả về Nháp; APPROVED, POSTED: chỉ "Lập chứng từ đảo".
- `<mep-approval-history [entries]>` (`p-timeline`); `<mep-nav-menu [items]>`, `<mep-breadcrumb [items]>` dùng kiểu item riêng, không lộ `MenuItem` của PrimeNG.

- [ ] **Step 1: Write the failing tests.** `onLazyLoad {first: 40, rows: 20}` → `pageChange {page: 2, size: 20}`, sort giảm → `'code,desc'`; gõ 5 ký tự trong 300 ms → `search` 1 lần (đồng hồ giả), chọn mục → CVA ghi `id`; ma trận nút 4 trạng thái × `isCreator` × quyền; lịch sử hiện nhãn tiếng Việt; menu ẩn mục không có `routerLink`.
- [ ] **Step 2: Run** `npx ng test --watch=false --include="src/app/shared/ui/**/*.spec.ts"` → đỏ.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** Step 2 và `npm run verify` → xanh.
- [ ] **Step 5: Commit** `feat(m7): mep-ui phần 2 — bảng lazy phía server, tra cứu từ xa, thanh thao tác vòng đời, lịch sử duyệt, menu và breadcrumb`

### Task 13: Shell, 11 feature lazy, `/dev/showcase` chỉ bản dev

**Files:**
- Create: `src/app/app.modules.ts` (11 mục `code`, nhãn, icon, giai đoạn: platform "Quản trị hệ thống", masterdata "Danh mục", accounting "Kế toán", finance "Tài chính", sales "Bán hàng", purchasing "Mua hàng", inventory "Kho", manufacturing "Sản xuất", quality "Chất lượng", hr "Nhân sự", reporting "Báo cáo"); `src/app/features/<module>/{<module>.routes.ts,<module>-home.ts}` × 11 (giữ chỗ "Phân hệ … — chức năng làm từ GĐ n"); `src/app/core/bootstrap/app-bootstrap.ts` (`auth.init()` → đã đăng nhập thì `session.load()` rồi `updates.start()`; đăng xuất → `updates.stop({resetVersion:true})`); `src/app/core/layout/{shell.ts,menu.ts,breadcrumb.ts,home-page.ts,forbidden-page.ts,not-found-page.ts}`; `src/app/dev/{dev-routes.ts,dev-routes.prod.ts,showcase/showcase-page.ts}`; `mep-web/scripts/check-dist.mjs` (+ test)
- Modify: `src/app/app.config.ts` (`provideRouter(routes, withComponentInputBinding())`, `provideHttpClient(withInterceptors([problemInterceptor, retryInterceptor, idempotencyInterceptor, authTokenInterceptor]))`, `provideAuth`, `provideMepUi()`, `provideViLocale()`, `provideAppInitializer(() => inject(AppBootstrap).init())`, `PERMISSIONS`, `API_BASE_URL` từ `APP_CONFIG`), `src/app/app.routes.ts`, `angular.json` (`fileReplacements`, budget), `package.json` (`check:dist`; `verify` kết thúc bằng `build && check:dist`)

**Interfaces:**
- Route: `''` → `Shell` (`canActivate: [authGuard]`), con `''` → trang chủ, `<module>` → `loadChildren` lazy với `canMatch: [requireModule('<module>')]`, `data: { menu, breadcrumb }`; `khong-co-quyen`; `**` → 404; `...DEV_ROUTES` ngoài shell.
- `buildMenu(modules, session)` thuần. Shell: header có `data-testid="tenant"` (rút gọn, `title` đầy đủ), `data-testid="user-name"` (`displayName`), nút "Đăng xuất"; menu, breadcrumb; băng "Mất kết nối tới máy chủ…" khi `connectionLost`; `<mep-notify-host>`.
- Thứ tự interceptor: request đi `problem → retry → idempotency → auth`, lỗi quay ngược; mỗi lần thử lại chạy lại `auth` (token mới) và `idempotency` (cùng khóa).
- Showcase có gốc `data-mep-showcase`, trình bày mọi thành phần `mep-ui`: số tiền > 2^53, bốn trạng thái, bảng phân trang giả, tra cứu giả.

- [ ] **Step 1: Write the failing tests.** `buildMenu`: quyền `sales.a` → chỉ "Bán hàng", kế toán → "Kế toán", không quyền → rỗng; mọi mục `app.modules.ts` có route lazy và ngược lại; shell hiện tenant rút gọn và `displayName` từ `SessionStore` giả; chuỗi interceptor thật (`TestBed` với provider của `app.config`, `HttpTestingController`): `GET` 503, 503, 200 → 3 request đều có `Authorization`, `POST` có khóa → `Idempotency-Key` có mặt và 409 ra `ApiError`; bản test (dev) có `DEV_ROUTES` dài 1; `check-dist.test.mjs`: `dist` giả có `data-mep-showcase` → thoát 1.
- [ ] **Step 2: Run** `npx ng test --watch=false` và `node --test scripts` → đỏ.
- [ ] **Step 3: Implement.** Budget: build một lần, đọc initial (raw); `maximumWarning` ≥ số đo × 1,05, `maximumError` = bội 100 kB nhỏ nhất ≥ số đo × 1,2; ghi số đo vào báo cáo. Initial > 1,5 MB thì dừng tìm nguyên nhân (PrimeNG kéo vào ngoài shell, feature không lazy…).
- [ ] **Step 4: Run** `npm run verify` → xanh. Cố ý vi phạm (hoàn tác mỗi lần): (a) bỏ `fileReplacements` của `dev-routes` → `npm run check:dist` đỏ; (b) `maximumError` = `100kB` → `npm run build` đỏ. Thử tay (không bắt buộc, chỉ khi không có tiến trình nặng khác): `npm start`, mở `http://localhost:4200/dev/showcase`.
- [ ] **Step 5: Commit** `feat(m7): shell (menu theo quyền, header tenant và người dùng, breadcrumb), 11 feature lazy, /dev/showcase chỉ ở bản dev`

### Task 14: Playwright trên stack thật, job CI `web-e2e`

**Files:**
- Create: `mep-web/playwright.config.ts`, `mep-web/e2e/{shell.spec.ts,serve-dist.mjs,stack.sh,compose.e2e.yml}` (`stack.sh` LF, có quyền thực thi; `compose.e2e.yml` là lớp phủ cho `core-api`: `MEP_WEB_ORIGIN: http://localhost:4300`, `MEP_SECURITY_USER_CLIENTS: mep-web`)
- Modify: `package.json` (`e2e` = `playwright test`; `e2e:stack` = `bash e2e/stack.sh test`), `.github/workflows/ci.yml` (job `web-e2e`)

**Interfaces:**
- `stack.sh up|down|test`: project `mep-m7check` (dừng nếu tên là `mep`); `BASE=${MEP_E2E_PORT_BASE:-19000}`, export `POSTGRES_PORT=BASE+432`, `KEYCLOAK_PORT=BASE+280`, `MEP_API_PORT=BASE+180`, `MEP_API_MANAGEMENT_PORT=BASE+182`, `MEP_CORE_IMAGE=mep-core:m7check`. Kiểm JDK 21, Docker, cổng trống (cả 4300), có `dist/mep-web/browser/index.html` và JAR như `smoke.sh` (thiếu thì báo lệnh cần chạy). `docker build -f mep-core/Dockerfile -t "$MEP_CORE_IMAGE" .` (từ gốc repo); `docker compose -p mep-m7check -f docker-compose.yml -f mep-web/e2e/compose.e2e.yml --profile app up -d postgres keycloak core-api` (compose `core-api` sẵn `api,dev` nên có quyền mẫu; không chạy worker hay gateway). Chờ Keycloak healthy và readiness của api tới 180 giây; đặt `MEP_E2E_API_URL`, `MEP_E2E_OIDC_AUTHORITY` rồi `npx playwright test`; `trap` thu log khi lỗi rồi `down -v` **project này**, xóa ảnh trừ khi `MEP_E2E_KEEP_IMAGE=1`.
- `serve-dist.mjs`: `node:http` phục vụ `dist/mep-web/browser` ở 4300; đường không phải file → `index.html`; `/config.json` sinh từ biến môi trường; CSP `default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; connect-src 'self' <api> <keycloak>; img-src 'self' data:; font-src 'self' data:; frame-ancestors 'none'; base-uri 'self'; form-action 'self' <keycloak>`; cổng bận thì thoát lỗi.
- `playwright.config.ts`: chỉ chromium, `workers: 1`, `retries: 0`, timeout 120 giây, `trace: 'retain-on-failure'`, `webServer` = `node e2e/serve-dist.mjs` (`reuseExistingServer: false`), `baseURL` `http://localhost:4300`.

- [ ] **Step 1: Write the test** `e2e/shell.spec.ts`. Đếm request `/api/updates` và lỗi console (`Refused to` của CSP làm test đỏ). `page.clock.install()` trước `goto` (thời gian vẫn tự chạy); nếu đồng hồ giả làm hỏng OIDC (token bị coi hết hạn…) thì bỏ, chờ thật 16 giây và ghi lại. Các bước: (1) `goto('/')` → trang auth của Keycloak ở cổng thử, URL có `code_challenge_method=S256`; (2) điền `#username`/`#password` = `sales.a`, bấm `#kc-login`; (3) về `http://localhost:4300/`: `[data-testid=user-name]` = "Nhân viên bán hàng A", `[data-testid=tenant]` chứa `000a` và `title` = `0193a000-0000-7000-8000-00000000000a`; (4) `/api/me` 200 có `Authorization: Bearer`, không request nào tới Keycloak mang `Authorization`; (5) menu có "Bán hàng", không có "Kế toán"; (6) `/api/updates` đầu tiên không `since`, tiến 16 giây → request thứ hai có `since`; (7) ghi đè `visibilityState`/`hidden` = ẩn, phát `visibilitychange`, tiến 60 giây → số request không đổi; (8) trả về hiện → thêm đúng một request trong 2 giây; (9) bấm "Đăng xuất" → về trang đăng nhập Keycloak, không lỗi "Invalid redirect uri".
- [ ] **Step 2: Run to verify it fails** (thiếu `stack.sh`/`serve-dist.mjs`). Chuẩn bị, mỗi bước riêng không chồng nhau: `.\mvnw.cmd -B -pl mep-core -am package -DskipTests`; `npm run build`; `npx playwright install chromium` (một lần).
- [ ] **Step 3: Implement** ba file và job `web-e2e`: `needs: [static-and-unit, web]`, `timeout-minutes: 30`, setup-java 21, setup-node theo `.nvmrc`, `sh ./mvnw -B -ntp -pl mep-core -am package -DskipTests`, rồi trong `mep-web`: `npm ci`, `npx playwright install --with-deps chromium`, `npm run build`, `bash e2e/stack.sh test`; upload `mep-web/playwright-report`, `mep-web/e2e/.out` khi `failure()`. Kiểm bằng actionlint.
- [ ] **Step 4: Run** `cd mep-web; bash e2e/stack.sh test` → xanh; ghi thời gian chạy và RAM lớn nhất (`docker stats --no-stream` hoặc Task Manager). Sau đó `docker compose -p mep-m7check ps -a` rỗng.
- [ ] **Step 5: Commit** `feat(m7): Playwright trên stack thật (compose mep-m7check, CSP chặt) và job CI web-e2e`

### Task 15: Cổng M7, ADR 0018, tài liệu, đóng mốc

**Files:**
- Create: `docs/adr/0018-frontend-angular-mep-ui.md`
- Modify: `mep-web/README.md` (viết lại), `CLAUDE.md`, `.claude/CLAUDE.md`, `.claude/rules/frontend.md`, `.claude/rules/testing.md`, `docs/README.md`, `docs/phases/base/README.md`, `docs/ops/trien-khai.md`, `docs/superpowers/specs/2026-11-22-base-be-fe-design.md`

- [ ] **Step 1: Cổng frontend.** `cd mep-web; npm ci; npm run verify` → xanh. Ghi số test Vitest và `node --test`, thời gian, bundle initial và chunk lớn nhất.
- [ ] **Step 2: Cố ý vi phạm** (mỗi ca thấy đỏ đúng chỗ rồi `git checkout` file, cây sạch): (a) feature import `primeng/button` → `npm run lint` đỏ (`mep/layer-boundaries`); (b) feature import feature khác → đỏ; (c) `Number(x.amount)` trong feature → đỏ (`mep/no-number-coercion`); (d) sửa file trong `api/generated` → `npm run check:api` đỏ; (e) xóa một mã khỏi `error-policy.ts` → `npm run check:error-codes` đỏ; (f) bỏ `fileReplacements` → `npm run check:dist` đỏ; (g) bỏ trình nghe `visibilitychange` trong `UpdatesService` → Vitest đỏ. Ghi thông điệp đỏ từng ca.
- [ ] **Step 3: Cổng backend.** `.\mvnw.cmd -B clean verify` (Docker bật, chạy nền, log vào scratchpad, không chạy cùng tiến trình nặng khác) → xanh; ghi số test từng module.
- [ ] **Step 4: Cổng e2e.** Lần lượt `.\mvnw.cmd -B -pl mep-core -am package -DskipTests`; `npm run build`; `bash e2e/stack.sh test` → xanh; ghi thời gian.
- [ ] **Step 5: ADR 0018** theo `docs/adr/0000-template.md`: quyết định 1–15; bảng spike Task 5; phiên bản cài thật (từ `package-lock.json`) và lệch; thứ tự interceptor, máy trạng thái polling. Hệ quả: realm phải import lại; CORS chỉ bốn header; `crypto.randomUUID` cần ngữ cảnh an toàn (HTTPS/localhost). Xem lại khi: hey-api 1.0, TypeScript 7, cần BFF, `/api/me` có tên tenant (GĐ 0), endpoint danh sách/chứng từ đầu tiên (bỏ bản chép kiểu), PrimeNG major.
- [ ] **Step 6: Đồng bộ tài liệu** (câu cũ phải sửa):
  - `CLAUDE.md`: dòng `| \`mep-web/\` | Frontend Angular — chưa khởi tạo |` → mô tả thật; "Hiện trạng" thêm M7 (ADR 0018); bảng Lệnh thêm `npm ci`, `npm run verify`, `npm start`, `npm run gen:api` (sau khi đổi `openapi.json`, commit cùng), `bash e2e/stack.sh test`; mục Web/API: đổi API thì sinh lại client cùng commit (`check:api`); Bẫy: realm đổi ở M7 (máy dev xóa realm `mep` ở `http://localhost:8280`, `admin`/`admin`, rồi `docker compose restart keycloak`), CORS chỉ bốn header, Node 24, một tiến trình nặng mỗi lúc, `POST` từ giao diện đi qua `IdempotentCommand`.
  - `mep-web/README.md`: bỏ "(chưa khởi tạo)", "Sẽ khởi tạo khi backend GĐ 0 ổn định" và câu dòng 7 "sau có thể thay bằng Keycloak"; viết mới: stack, cấu trúc lớp, lệnh, `config.json`, auth, tiền, polling, lỗi, test, e2e, xử lý sự cố.
  - `.claude/rules/frontend.md`: thay đoạn đầu ("`mep-web` chưa khởi tạo… hỏi người dùng…") bằng quy tắc thật: ma trận lớp, PrimeNG chỉ trong `shared/ui`, `DecimalString` và luật ép số, `IdempotentCommand`, `withDocument`/`If-Match`, `UpdatesService.watch`, `ERROR_POLICY` khi thêm mã, bản chép `PageResult`/`DocumentStatus` và test kiểu khi có endpoint đầu tiên, test (`ng test`, `node --test`, `stack.sh`). `.claude/rules/testing.md`: dòng "Frontend (`mep-web`)" trỏ tới `frontend.md`.
  - `.claude/CLAUDE.md`: xóa điểm chưa chốt "Phiên bản Angular, thư viện UI"; thêm điểm chưa chốt "Tên tenant trên giao diện" (GĐ 0, `plt.tenant` và `/api/me`); thêm dòng lịch sử (hook `.claude/hooks/*` không đổi vì ESLint là chốt chặn; ghi rõ ở dòng này).
  - `docs/README.md`: thêm dòng ADR 0018 trước 0019, sửa câu "số 0018 để dành cho ADR frontend của M7" ở dòng 0019. `docs/ops/trien-khai.md`: mục "Giao diện (`mep-web`)": file tĩnh, `config.json` theo môi trường, cache (`index.html`/`config.json` `no-cache`, file có hash `immutable`), CSP như `serve-dist.mjs`, `MEP_WEB_ORIGIN`, realm production (redirect, post logout, web origins tên miền thật, không `offline_access`), `mep.security.user-clients=mep-web`.
  - `docs/phases/base/README.md`: `[x] M7` kèm tóm tắt và ADR 0018; trạng thái "Đang làm — M8 (M1–M7 xong)"; dòng Nhật ký: số test, bundle, e2e, bảy lần cố ý vi phạm, việc chuyển M8 (IT 406/415/413 và `/error`; việc nhỏ khi review) và GĐ 0 (tên tenant, test kiểu khi có endpoint danh sách/chứng từ đầu tiên, `StringSchema` khi có DTO tiền).
  - Spec M7: ghi lệch có chủ ý (bộ sinh client, `sessionStorage`, `*mepCan` đọc token `PERMISSIONS`, header hiện mã tenant).
- [ ] **Step 7: Commit** theo phần: `docs(m7): ADR 0018 frontend`, `docs(m7): đồng bộ CLAUDE.md, rules, README mep-web`, `docs(m7): nhật ký và checklist base M7`. Không đánh dấu `[x]` trước khi Step 1–4 qua. Memory `project-base-m1-viec-de-sau` do controller cập nhật.
