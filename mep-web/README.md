# mep-web

Giao diện web của MEP: một ứng dụng Angular, build riêng bằng npm, phát hành dạng file tĩnh qua CDN ([mục 9.2](../docs/spec/09-kien-truc.md)). Quyết định và lý do: [ADR 0018](../docs/adr/0018-frontend-angular-mep-ui.md). Quy tắc khi viết code: [`.claude/rules/frontend.md`](../.claude/rules/frontend.md).

## Stack

Angular 22.3 (standalone, zoneless, strict, SCSS), TypeScript 6.0, NgRx SignalStore, PrimeNG 22 (chỉ dùng qua `mep-ui`), `angular-auth-oidc-client` (Keycloak, code + PKCE), `decimal.js`, kiểu API sinh bằng `@hey-api/openapi-ts`. Test: Vitest (`ng test`, jsdom), `node --test` cho công cụ, Playwright cho e2e. Node 24 (`.nvmrc`, `engines`), npm 11; mọi gói ghim đúng bản (`.npmrc` `save-exact=true`, `engine-strict=true`).

## Cấu trúc

```text
src/app/
├── api/          kiểu sinh từ docs/api/openapi.json (generated/, không sửa tay) + ApiClient viết tay
├── core/         cấu hình chạy, auth, chuỗi HTTP, lỗi, polling, phiên và quyền, state (withPagedList, withRecord, withDocument), forms (thay đổi chưa lưu), shell
├── shared/       decimal (chỗ duy nhất tính tiền), định dạng vi-VN, *mepCan, kiểu chứng từ, forms (validator), labels (tên từ id), hợp đồng Notifier
│   └── ui/       mep-ui: lớp duy nhất import PrimeNG; cổng @ui (index.ts) và @ui/shell (shell.ts)
├── features/     12 phân hệ, nạp lazy (features/<module>/)
└── dev/          /dev/showcase, chỉ có ở bản dev
```

Ma trận import giữa các lớp do luật ESLint `mep/layer-boundaries` kiểm (bảng đầy đủ ở ADR 0018, quyết định 1): feature không import feature khác; PrimeNG chỉ trong `shared/ui`; feature dùng `@ui`, gốc ứng dụng và `core` dùng `@ui/shell` (với `@ui` chỉ `import type`).

## Lệnh

Chạy trong `mep-web/`. Máy dev ít RAM: mỗi lúc chỉ chạy một lệnh nặng (`ng build`, `ng test`, Maven, stack Docker).

| Việc | Lệnh |
|---|---|
| Cài gói đúng theo `package-lock.json` | `npm ci` |
| Chạy dev (`http://localhost:4200`, cần lõi và Keycloak, xem bên dưới) | `npm start` |
| Toàn bộ kiểm tra như CI (định dạng, lint, `check:api`, `check:error-codes`, test, build production, `check:dist`) | `npm run verify` |
| Định dạng code | `npm run format` |
| Lint | `npm run lint` |
| Test ứng dụng (Vitest) và công cụ (`node --test`) | `npm test` |
| Chỉ một nhóm spec | `npx ng test --watch=false --include=src/app/core/updates/**/*.spec.ts` |
| Build production (`dist/mep-web/browser`) | `npm run build` |
| Sinh lại kiểu API sau khi `docs/api/openapi.json` đổi (commit cùng thay đổi API) | `npm run gen:api` |
| e2e trên stack thật (project compose `mep-m7check`) | `npm run e2e:stack` (= `bash e2e/stack.sh test`) |

## Chạy ở máy dev

1. Ở gốc repo: `docker compose up -d` (PostgreSQL 55432, Keycloak 8280), rồi chạy lõi với người dùng mẫu: `java -jar mep-core/target/mep-core-0.1.0-SNAPSHOT.jar --spring.profiles.active=api,dev` (cổng 8180). Quyền của người dùng mẫu chỉ có ở profile `dev` (`application-dev.yml`); thiếu `dev` thì đăng nhập được nhưng menu trống.
2. Ở `mep-web/`: `npm ci` (lần đầu), rồi `npm start`.
3. Mở `http://localhost:4200`, đăng nhập bằng người dùng mẫu (`sales.a`/`sales.a`, `admin.a`/`admin.a`…, danh sách ở `CLAUDE.md` gốc). Trang showcase các thành phần `mep-ui`: `http://localhost:4200/dev/showcase` (không cần đăng nhập, không có ở bản production).

Realm `mep` đổi ở M7 (client `mep-web` có thêm origin 4300, `post.logout.redirect.uris` chỉ 4200/4300, scope mặc định tường minh, bỏ `offline_access`). Keycloak chỉ import realm khi chưa có: máy dev đã chạy Keycloak trước M7 phải xóa realm `mep` ở `http://localhost:8280` (quản trị `admin`/`admin`) rồi `docker compose restart keycloak`, để realm dev khớp file và test.

## Cấu hình chạy (`config.json`)

Lúc khởi động, `main.ts` tải `/config.json` trước khi dựng ứng dụng. Một bản build dùng cho mọi môi trường; mỗi môi trường đặt file này cạnh `index.html`:

```json
{
  "apiBaseUrl": "http://localhost:8180",
  "oidc": { "authority": "http://localhost:8280/realms/mep", "clientId": "mep-web", "scope": "openid profile email" },
  "primeLicenseKey": "<tùy chọn, xem mục Khóa PrimeNG cục bộ>"
}
```

- `apiBaseUrl` chỉ là origin của lõi (không đường dẫn, không `/` cuối); `authority` là issuer của realm, khớp `MEP_OIDC_ISSUER` của lõi.
- `scope` phải có `openid` và không được có `offline_access` (cấu hình bị từ chối).
- File sai hay không tải được thì trang hiện thông báo tĩnh "Không tải được cấu hình chạy…" và không khởi động.
- `public/config.json` đã commit là cấu hình của máy dev. Đừng sửa nó để đặt khóa; dùng `public/config.local.json` (mục dưới).

Cấu hình production (cache, CSP, realm thật): [docs/ops/trien-khai.md](../docs/ops/trien-khai.md), mục "Giao diện (`mep-web`)".

## Đăng nhập

- Client công khai `mep-web` của realm `mep`: authorization code + PKCE `S256`, không direct grant, không `offline_access`. Access token sống 300 giây; thư viện làm mới bằng refresh token xoay vòng 30 giây trước hạn.
- Token nằm ở `sessionStorage` của tab (lý do và cái giá: ADR 0018, quyết định 3). Đóng tab là mất phiên; nhân đôi tab thì hai tab dùng chung refresh token và một tab có thể bị đăng xuất.
- `Authorization` chỉ gắn cho request tới `<apiBaseUrl>/api/…`; không bao giờ gửi tới Keycloak hay host khác.
- Lõi trả 401: làm mới token một lần (chung cho mọi 401 đồng thời), gửi lại request một lần; vẫn 401 thì chuyển sang Keycloak đăng nhập lại.
- Đăng nhập lỗi, hoặc tự chuyển sang Keycloak hai lần trong 30 giây mà chưa đăng nhập được, thì về trang `/dang-nhap-loi` (nút "Thử đăng nhập lại"), không lặp vòng Keycloak.
- Route của ứng dụng không dùng query `code`, `state`, `session_state`, `iss`, `error`, `error_description` (tham số callback của Keycloak).

## Viết một màn hình

Có hai mẫu đầy đủ, và một nền cho danh mục tạo, sửa thẳng (`MasterRecordPage` ở `core/records`, khung `mep-record-frame`, `mep-master-list` ở `@ui`; mẫu ngắn nhất là `features/masterdata/uoms/`): dữ liệu chủ ở `features/masterdata/customers/` và `partners/` (danh sách, thêm mới, chi tiết có thẻ, đề nghị chờ duyệt, tài khoản ngân hàng) và chứng từ ở `features/sales/orders/` (danh sách theo ngày, form có dòng hàng, trình, duyệt, trả về, đóng). Quy tắc ở [`.claude/rules/frontend.md`](../.claude/rules/frontend.md), mục "Màn hình".

1. Thêm trang vào `pages` của phân hệ ở `app.modules.ts` (menu tự hiện theo quyền) và route con có `requirePermission`.
2. Kho dữ liệu: `withPagedList` cho danh sách (khai `url` để bộ lọc nằm trên địa chỉ trang), `withRecord` cho dữ liệu chủ, `withDocument` cho chứng từ. Cấp ở `providers` của component trang.
3. Form: `mep-field` bao ngoài mỗi ô; ô nhập là `mep-text-input`, `mep-decimal-input`, `mep-date-input`, `mep-select`, `mep-lookup`; dòng hàng là `mep-line-grid`. Nguồn của ô chọn danh mục ở `Lookups` (`shared/lookups`).
4. Chứng từ: cấp `DocumentDesk` (`core/approvals`) ở trang, nó lo trạng thái duyệt, lịch sử và các hộp thoại. Thêm đường dẫn của loại ở `shared/document/work-types.ts` để mở được từ trang chủ và hàng chờ duyệt.

## Tiền và số

- Tiền, số lượng, đơn giá là **chuỗi** trong JSON và trong code (`DecimalString`). Không `Number(…)`, `parseFloat`, `+x`: luật `mep/no-number-coercion` chặn những dạng tường minh (là dây báo, không phải bằng chứng; ADR 0018).
- Chỉ `shared/decimal` import `decimal.js` và làm tròn (`HALF_UP`, như ADR 0015 của lõi). Hiển thị: pipe `vnd`, `quantity`, `unitPrice`, `viDate` hoặc thành phần `mep-money`/`mep-quantity`/`mep-date`; VND không số lẻ, số lượng và đơn giá tối đa 4 số lẻ, dấu chấm nhóm nghìn, dấu phẩy thập phân.
- Số liệu chốt luôn do lõi trả về; giao diện chỉ tính để hiển thị tạm (`sum`, `multiply`).

## Ghi dữ liệu, polling và lỗi

- **`POST`**: luôn qua `IdempotentCommand` (`execute()` sinh `Idempotency-Key` mới cho mỗi lần bấm, `retry()` gửi lại đúng khóa). `POST` thiếu khóa bị chặn trước khi gửi. Chỉ `GET`/`HEAD` tự thử lại khi mất mạng hay 502/503/504.
- **Sửa có `ETag`**: `withDocument` giữ `etag` của lần đọc và gửi `If-Match`; 409 `MEP-API-CONFLICT` hiện hộp thoại "Tải lại / Giữ bản đang sửa", không tự ghi đè. "Thử lại" của `save` gửi đúng `If-Match` của lần bấm (không đọc lại `etag` của kho), nên nếu người khác đã lưu giữa chừng thì ra 409 chứ không ghi đè; chỉ `load(cùng id)` và `reload()` đứng yên khi đang lưu hay chuyển trạng thái (`load(id khác)` vẫn chuyển sang chứng từ khác).
- **Polling**: một `UpdatesService` cho cả ứng dụng hỏi `GET /api/updates` mỗi 15 giây, ngừng khi tab ẩn, hỏi ngay khi hiện lại, lỗi thì giãn dần tới 5 phút (băng "Mất kết nối…" từ lần lỗi thứ 3); thân 200 sai dạng tính là lỗi (cùng backoff, giữ `version` cũ); hiện lại tab khi đang giãn cách chỉ hẹn phần còn lại của giãn cách. Store đăng ký bằng `UpdatesService.watch(topic, listener)`; `reset` thì tải lại toàn bộ.
- **Lỗi**: rẽ nhánh theo `code` của `ProblemDetail` (`ERROR_POLICY` ở `core/errors/error-policy.ts`, theo cột "Giao diện nên" của [docs/api/ma-loi.md](../docs/api/ma-loi.md)), không theo `detail`. Thông báo luôn kèm `traceId` và nút chép. Lỗi theo field gắn vào form bằng `applyFieldErrors`. Thêm mã ở `ma-loi.md` thì thêm dòng ở `ERROR_POLICY` (`npm run check:error-codes`).

## Kiểm thử

- `npm test`: Vitest cho code ứng dụng (spec cạnh file, `*.spec.ts`), rồi `node --test` cho luật ESLint và script `scripts/check-*.mjs`.
- `npm run verify` là cổng của CI (job `web`). Ba kiểm tra riêng của dự án: `check:api` (kiểu sinh khớp `openapi.json` từng byte), `check:error-codes` (`ERROR_POLICY` khớp `ma-loi.md` hai chiều), `check:dist` (bản production không có showcase hay `config.local.json`).
- Ngân sách bundle ở `angular.json` (cấu hình `production`): gói đầu cảnh báo 965 kB, lỗi 1100 kB (đo 2026-12-28: 921 kB).

## e2e

`e2e/shell.spec.ts` kiểm đăng nhập, menu, polling; `e2e/customers.spec.ts` kiểm màn hình khách hàng với hai người dùng thật; `e2e/masterdata.spec.ts` kiểm danh mục, nhập từ tệp và liên kết bù trừ bằng vai trò mẫu thật; `e2e/inventory.spec.ts` đi từ đơn mua tới phiếu nhập, từ đơn bán tới phiếu xuất và phiếu đảo; `e2e/purchasing.spec.ts` đi cả luồng mua: đề nghị mua, hỏi giá hai nơi, đơn mua, thủ kho trả về rồi xác nhận, hóa đơn lệch giá cần hai cấp duyệt, trả hàng, giảm công nợ (cần core-worker để ghi sổ); `e2e/sales.spec.ts` đi từ khách hàng mới tới đơn bán có số; `e2e/selling.spec.ts` đi luồng bán từ bảng giá, báo giá, đơn bán, phiếu xuất tới hóa đơn được phát hành (gateway) và ghi sổ, rồi khách trả một phần: hóa đơn điều chỉnh và phiếu nhập hàng về (cần core-worker và gateway); `e2e/warehouse.spec.ts` đi luồng kho nội bộ: chuyển kho và xuất dùng chung bằng máy quét, kiểm kê có dòng thừa, dòng thiếu qua hai cấp duyệt, dán 20 dòng từ Excel, tải năm bản in; `e2e/money.spec.ts` đi luồng tiền ở một doanh nghiệp riêng có số dư đầu kỳ (`e2e/own-company.ts`, mọi người có OTP; stack thử tắt hai lớp, `MEP_E2E_MFA=true` lúc dựng stack thì bật lại và chỉ chạy bài này): thu tiền mặt đóng một phần hóa đơn cũ, chi cho nhà cung cấp qua hai người duyệt, xuất tệp chuyển tiền, nạp sao kê, tự khớp, lập phiếu thu từ giao dịch, bỏ qua dòng phí; `e2e/books.spec.ts` đi luồng sổ sách, cũng ở một doanh nghiệp riêng: nhập số dư đầu kỳ từ ba tệp tới khi đối chiếu khớp, ghi tăng tài sản, phiếu kế toán, một phiếu thu không vào sổ vì quy tắc đang ngừng rồi chạy lại, khớp tay, bù trừ, ghi giảm (cần core-worker); `e2e/admin.spec.ts` kiểm quản trị (tài khoản, vai trò, ngoại lệ, luồng duyệt, khóa) ở một doanh nghiệp mới đăng ký, `e2e/operator.ts` đóng vai đội vận hành, mất 4–5 phút vì phải chờ core-worker và quyền có hiệu lực. Hai bộ danh mục và đơn bán dựng người dùng mới bằng `e2e/company.ts`: tạo tài khoản ở Keycloak, `admin.a` đăng nhập hai lớp rồi giao vai trò mẫu ở từng chi nhánh, nên không dựa vào quyền cấu hình sẵn của bản dev.

`bash e2e/stack.sh test` (hay `npm run e2e:stack`) dựng project compose riêng `mep-m7check` (PostgreSQL, Keycloak, `core-api`, `core-worker` và `integration-gateway` từ ảnh Docker dựng bằng JAR; cổng gốc 19000: Keycloak 19280, api 19180, worker 19181, gateway 19190). `core-worker` tạo vai trò mẫu của doanh nghiệp, mất tới một phút sau khi lên. Script phục vụ bản build production ở `http://localhost:4300` bằng `e2e/serve-dist.mjs` với CSP thật, chạy Playwright rồi luôn dọn project đó. Không bao giờ chạm project `mep` (dữ liệu dev).

- Gateway chạy với nhà cung cấp hóa đơn giả lập: hóa đơn duyệt xong được phát hành trong khoảng một phút, số hóa đơn không có giá trị thật.
- Điều kiện: JAR của lõi và của gateway (ở gốc repo `./mvnw -B package -DskipTests`, JDK 21), `npm run build`, Docker đang chạy, `npx playwright install chromium`.
- `bash e2e/stack.sh up` chỉ dựng để chạy `npx playwright test` nhiều lần; xong thì `bash e2e/stack.sh down`.
- Biến tùy chọn: `MEP_E2E_PORT_BASE` (đổi cổng gốc), `MEP_E2E_WAIT_SECONDS`, `MEP_E2E_KEEP_IMAGE`, `MEP_E2E_PRIME_LICENSE_KEY` (khóa PrimeUI, chỉ qua môi trường). **Cảnh báo:** khóa đi vào `/config.json` do `serve-dist.mjs` phục vụ, nên có khóa thì `playwright.config.ts` tắt vết (`trace: 'off'`) để thân phản hồi không vào báo cáo; không đặt biến này làm secret của CI và không tải báo cáo e2e lên nơi công khai khi dùng khóa.
- Log khi lỗi ở `e2e/.out/` (CI tải lên thành artifact). Stack dùng tới ~2,2 GiB RAM trong VM Docker.

## CSP và CSS quan trọng

Bản production được phục vụ với `script-src 'self'` (e2e dùng đúng chính sách này, xem `e2e/serve-dist.mjs`). Vì vậy `angular.json` đặt `optimization.styles.inlineCritical: false` ở cấu hình `production`: mặc định, bộ tối ưu (beasties) chèn CSS quan trọng vào `index.html` kèm một script nội tuyến đổi `media="print"` của stylesheet chính thành `all`; CSP chặn script đó nên CSS chính không bao giờ được áp và console báo vi phạm. Đừng bật lại `inlineCritical` nếu chưa đổi CSP (ví dụ thêm băm sha256 của script). Chính sách đầy đủ và lý do: [ADR 0018](../docs/adr/0018-frontend-angular-mep-ui.md), mục "CSP và CSS quan trọng".

## Khóa PrimeNG cục bộ

PrimeNG 22 theo giấy phép PrimeUI và cần khóa (Community hoặc Commercial; điều kiện ở ADR 0018, mục "Giấy phép PrimeNG"). Không có khóa thì ứng dụng vẫn chạy nhưng PrimeNG ghi cảnh báo `[PrimeUI]` ở console và hiện biểu ngữ "Invalid PrimeUI License" ở góc màn hình.

- **Máy dev:** tạo `public/config.local.json` (file này bị `.gitignore` và `.prettierignore`, không bao giờ commit):

  ```json
  { "primeLicenseKey": "<khóa của bạn>" }
  ```

  Lúc khởi động giao diện đọc thêm `/config.local.json` (tùy chọn: không có file, 404 hay trả về trang HTML đều bỏ qua). File này **chỉ** được đặt `primeLicenseKey`; `apiBaseUrl`, `oidc` và mọi trường khác trong đó bị bỏ qua. Khóa trong file cục bộ thắng khóa trong `config.json`.
- **Production và các môi trường triển khai:** không dùng `config.local.json`; đặt `primeLicenseKey` vào `config.json` của môi trường (cấu hình chạy theo môi trường, không build lại).
- Đừng sửa `public/config.json` đã commit để đặt khóa: file được theo dõi nên dễ bị commit nhầm.

## Gỡ rối

| Hiện tượng | Nguyên nhân thường gặp |
|---|---|
| `npm ci` báo `EBADENGINE` | Không phải Node 24: dùng bản trong `.nvmrc` |
| Trình duyệt báo lỗi CORS khi gọi lõi | Lõi chưa chạy, hoặc `MEP_WEB_ORIGIN` của lõi khác `http://localhost:4200`; hoặc request mang header ngoài bốn header lõi cho phép (`Authorization`, `Content-Type`, `Idempotency-Key`, `If-Match`) |
| Đăng nhập xong nhưng menu trống, mọi phân hệ về `/khong-co-quyen` | Lõi chạy thiếu profile `dev` (người dùng mẫu không có quyền), hoặc người dùng không có quyền của phân hệ đó |
| Về `/dang-nhap-loi` | Callback đăng nhập lỗi hoặc bị chặn vì nghi vòng lặp (trang chỉ có thông báo tĩnh). Kiểm Keycloak đang chạy, đồng hồ máy, `oidc` của `config.json`, realm `mep` đúng bản trong repo (xóa realm rồi `docker compose restart keycloak`); chi tiết ở tab Network của trình duyệt |
| Biểu ngữ đỏ "Invalid PrimeUI License" | Chưa có khóa: tạo `public/config.local.json` |
| `POST` lỗi trước khi gửi ở host khác `localhost` qua HTTP | `crypto.randomUUID` cần HTTPS hoặc `localhost` |
| `check:api` đỏ | `openapi.json` đổi mà chưa sinh lại: `npm run gen:api` rồi commit thư mục `src/app/api/generated`; hoặc code gọi một `url: '/api/…'` không có trong hợp đồng |
| `check:error-codes` đỏ | `ma-loi.md` và `ERROR_POLICY` lệch nhau: thêm hay bỏ mã ở cả hai nơi |
| `check:dist` đỏ | Bản production có showcase (thiếu `fileReplacements` của `dev-routes.ts`) hoặc `config.local.json` |
| Build báo vượt ngân sách | Thường do `core` hay gốc ứng dụng import giá trị từ barrel `@ui` (kéo cả PrimeNG vào gói đầu): dùng `@ui/shell` |
| `ng build`/`ng test` chết vì thiếu bộ nhớ | Đang chạy song song Maven hay stack Docker: chạy lần lượt |
