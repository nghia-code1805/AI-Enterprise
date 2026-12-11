---
paths:
  - "mep-web/**"
---

# Frontend mep-web (Angular)

Quyết định và lý do: [ADR 0018](../../docs/adr/0018-frontend-angular-mep-ui.md). Lệnh và cách chạy: [mep-web/README.md](../../mep-web/README.md). Rào chắn thật là `npm run verify` (ESLint, `check:*`, Vitest, build); hook trong `.claude/hooks/` không soát `mep-web`.

## Lớp và import

- Lớp theo thư mục `src/app/`: `api`, `core`, `shared`, `shared/ui` (= `mep-ui`), `features/<module>`, `dev`, gốc (`app*.ts`). Luật `mep/layer-boundaries` chặn import sai ma trận (ADR 0018, quyết định 1): feature không import feature khác; `shared` không import `core`; `core` không import feature.
- **PrimeNG (`primeng*`, `@primeuix/*`) chỉ trong `shared/ui/**`**, kể cả `core` cũng không. Thành phần mới bọc PrimeNG đặt trong `shared/ui`, export ở `index.ts`, không để kiểu PrimeNG nào lọt qua (`index.spec.ts` ghim danh sách export).
- Hai cổng của `mep-ui`: feature và `dev` dùng `@ui`; gốc ứng dụng và `core` chỉ dùng giá trị từ `@ui/shell` (`provideMepUi`, `MepNotifyHost`, `MepNavMenu`, `MepBreadcrumb`), với `@ui` chỉ `import type`. Import giá trị từ barrel `@ui` ở gói đầu kéo cả PrimeNG vào (0,9 → 1,5 MB). Không import sâu `shared/ui/...` từ ngoài.
- Feature mới: thư mục `features/<module>/`, route lazy ở `app.routes.ts` có `canMatch: requireModule`, mục trong `MODULE_CATALOG` (`app.modules.ts`), có test.

## Tiền và số

- Tiền, số lượng, đơn giá, `version` của change feed là chuỗi (`DecimalString`). Cấm `Number(…)`, `parseFloat`, `parseInt`, `+x`, `.map(Number)`: luật `mep/no-number-coercion` và `restrict-plus-operands` chặn. Luật là **dây báo cho ép số tường minh, không phải bằng chứng** (`-x`, `x * 1`, `Math.round(x)` lọt qua): tự soát khi review.
- Tính toán và làm tròn chỉ qua `shared/decimal` (`sum`, `multiply`, `roundHalfUp`, `compare`, `parseViDecimalInput`); chỉ nó import `decimal.js`. Hiển thị bằng pipe `vnd`/`quantity`/`unitPrice`/`viDate` hoặc `mep-money`/`mep-quantity`/`mep-date`. Số liệu chốt luôn do lõi trả về.

## Gọi lõi

- Gọi qua `ApiClient` (`api/api-client.ts`) với kiểu sinh ở `api/generated` (không sửa tay; đổi `docs/api/openapi.json` thì `npm run gen:api` cùng commit). Không viết tay kiểu API, trừ ba bản chép có hạn: `PageResult`/`ListQuery` (`core/state/paging.ts`), `DocumentStatus` (`shared/document`), `ApprovalHistoryEntry`. **Endpoint danh sách hay chứng từ đầu tiên** phải thêm test kiểu khẳng định kiểu sinh ra gán được cho bản chép (hoặc bỏ bản chép).
- **`POST` luôn qua `IdempotentCommand`** (`core/http/idempotency.ts`): một command cho mỗi thao tác, `execute()` mỗi lần bấm (khóa mới), `retry()` khi người dùng bấm "Thử lại" (cùng khóa), tắt nút khi `pending()`. Không tự đặt header `Idempotency-Key`; không thêm thử lại tự động cho thao tác ghi.
- Sửa chứng từ qua `withDocument` (`If-Match` bằng `etag` của lần đọc, 409 → hộp thoại tải lại, không tự ghi đè). Danh sách qua `withPagedList` (`size` 1–200, không tự kẹp). Store cấp ở route hay component, không `providedIn: 'root'`.
- Không thêm header tự đặt vào request tới lõi: CORS chỉ cho `Authorization`, `Content-Type`, `Idempotency-Key`, `If-Match`.
- Không đọc, ghi, log token; không thêm `Authorization` bằng tay (`authTokenInterceptor` chỉ gắn cho `<apiBaseUrl>/api/…`). Không đổi thứ tự `MEP_HTTP_INTERCEPTORS` (`problem → retry → idempotency → auth`) khi chưa sửa ADR.

## Polling và lỗi

- Cập nhật màn hình qua `UpdatesService.watch(topic, listener)` (trả hàm hủy; gọi khi component hay store bị hủy). Listener xử lý cả `changed(ids)` lẫn `reset()` (tải lại toàn bộ). Không tự mở vòng hỏi, `setInterval` hay WebSocket/SSE (ADR 0007): một vòng 15 giây cho cả ứng dụng, đã có backoff, dừng khi tab ẩn, theo `hasMore`.
- Lỗi rẽ nhánh theo `code`, không theo `detail`. Mã mới ở [docs/api/ma-loi.md](../../docs/api/ma-loi.md) thì thêm dòng ở `ERROR_POLICY` (`core/errors/error-policy.ts`) cùng lúc (`npm run check:error-codes`). Mã chỉ của giao diện dùng tiền tố `MEP-WEB-`. Mã `MEP-PLT-MFA-REQUIRED` có kind `step-up`: `problem.interceptor` không làm mới token mà `ErrorPresenter` mời "Xác thực" và `AuthService.stepUp` đăng nhập lại với `acr_values`/`max_age` của lõi (chỉ nhận khi đúng mẫu); không tự gửi lại thao tác ghi. Hiện lỗi qua `ErrorPresenter` (luôn kèm `traceId`), lỗi field qua `applyFieldErrors`; không `innerHTML` với văn bản của máy chủ.

## Quyền, route, chứng từ

- Ẩn/khóa theo quyền bằng `*mepCan="'<module>.<chức năng>:<hành động>'"` hoặc guard `requirePermission`/`requireModule`; lõi vẫn kiểm cuối cùng.
- Route không dùng query `code`, `state`, `session_state`, `iss`, `error`, `error_description` (tham số callback của Keycloak).
- Chứng từ theo vòng đời Nháp → Chờ duyệt → Đã duyệt → Đã ghi sổ (`mep-document-status`, `mep-lifecycle-actions`); đã ghi sổ thì không sửa, xóa, chỉ "Lập chứng từ đảo".
- Giao diện tiếng Việt; build bằng npm, phát hành file tĩnh. Trang chỉ dành cho dev đặt trong `dev/` (production thay bằng mảng rỗng, `check:dist` kiểm).

## Test

- Vitest: `npx ng test --watch=false` (spec cạnh file); một nhóm: `--include=src/app/<đường>/**/*.spec.ts`. Công cụ (luật ESLint, `scripts/check-*.mjs`): `npm run test:tools` (`node --test`).
- Luật ESLint mới hay sửa: thêm ca hợp lệ và không hợp lệ ở `eslint/*.test.mjs`.
- e2e: `bash e2e/stack.sh test` (project compose `mep-m7check`; không bao giờ chạm project `mep`). Mỗi lúc một tiến trình nặng.
