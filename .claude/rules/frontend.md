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

- Gọi qua `ApiClient` (`api/api-client.ts`) với kiểu sinh ở `api/generated` (không sửa tay; đổi `docs/api/openapi.json` thì `npm run gen:api` cùng commit). Không viết tay kiểu API; hai kiểu tổng quát `PageResult`/`ListQuery` (`core/state/paging.ts`) và `DocumentStatus` (`shared/document`) được `core/state/contract.spec.ts` so với kiểu sinh ra. Tên kiểu của **thao tác** (`List66Data`…) do bộ sinh đánh số lại mỗi khi thêm API: đừng dùng, viết `api.get<OperationData, { 200: CustomerView }>({ url: '/api/customers/{id}', path })`. Địa chỉ viết thành chuỗi nguyên ở `url:`, `check:api` đối chiếu với `openapi.json`.
- **`POST` luôn qua `IdempotentCommand`** (`core/http/idempotency.ts`): một command cho mỗi thao tác, `execute()` mỗi lần bấm (khóa mới), `retry()` khi người dùng bấm "Thử lại" (cùng khóa), tắt nút khi `pending()`. Không tự đặt header `Idempotency-Key`; không thêm thử lại tự động cho thao tác ghi.
- Dữ liệu chủ qua `withRecord`, chứng từ qua `withDocument` (bọc `withRecord`) (`If-Match` bằng `etag` của lần đọc, 409 → hộp thoại tải lại, không tự ghi đè). Danh sách qua `withPagedList` (`size` 1–200, không tự kẹp). Store cấp ở route hay component, không `providedIn: 'root'`.
- Không thêm header tự đặt vào request tới lõi: CORS chỉ cho `Authorization`, `Content-Type`, `Idempotency-Key`, `If-Match`.
- Không đọc, ghi, log token; không thêm `Authorization` bằng tay (`authTokenInterceptor` chỉ gắn cho `<apiBaseUrl>/api/…`). Không đổi thứ tự `MEP_HTTP_INTERCEPTORS` (`problem → retry → idempotency → auth`) khi chưa sửa ADR.

## Màn hình

Mẫu dữ liệu chủ: `features/masterdata/suppliers/` trên nền `partners/` (có bước duyệt), `features/masterdata/uoms/` (tạo và sửa thẳng). Mẫu chứng từ: `features/sales/orders/`.

- **Trang mới:** một mục ở `pages` của phân hệ (`app.modules.ts`) và route con có `requirePermission` cùng mã quyền. Trang gom việc của nhiều phân hệ (Cài đặt) khai nhiều mã, có một mã là mở được. Phân hệ đã đủ trang thì đặt `complete: true`: người không mở được trang nào không thấy phân hệ đó ở menu. Nút và thẻ ẩn theo quyền; việc không làm được vì luật (người lập tự duyệt) thì thay nút bằng một câu nói lý do.
- **Danh sách:** `mep-filter-bar` (lõi không tìm theo chữ thì `[searchable]="false"`) + `mep-data-table` với `rowLink`, `filtered`, `error`; khai `url` ở `withPagedList` để bộ lọc, trang, thứ tự nằm trên địa chỉ trang. `readFilter` bỏ giá trị lạ.
- **Danh sách chứng từ:** `mep-document-list` lo ô tìm, khoảng ngày (mặc định `recentRange()`), trạng thái và thông báo trống; trang chỉ khai cột và bộ lọc riêng (mẫu `orders-page.ts`, `moves-page.ts`).
- **Danh mục không có bước duyệt:** danh sách dùng `mep-master-list`, trang thêm mới và chi tiết là một lớp con của `MasterRecordPage` trong khung `mep-record-frame`. Nền nằm ở `@core/records` (trang, `MASTER_LIST_URL`), `@ui` (hai khung) và `@shared/records` (mẫu mã, trạng thái, `optionsOf`, `isKeyOf`), nên phân hệ nào cũng dùng được (mẫu ngoài dữ liệu chủ: `features/finance/cash`). Nền đã lo `If-Match`, lỗi vào đúng ô, hỏi trước khi bỏ thay đổi, ngừng dùng và lý do lõi từ chối; lớp con chỉ khai kho, form và cách đổi qua lại giữa form và bản ghi. Ô của form dùng `[formControl]`, không dùng `formControlName`, vì form nằm ở khung.
- **Khách hàng, nhà cung cấp:** phần chung ở `features/masterdata/partners` (`PartnerPage`, `mep-partner-frame`, form, thẻ đổi tên, thẻ tài khoản ngân hàng), đọc loại đối tác từ token `PARTNER`. Sửa một bên là sửa cả hai; thẻ riêng của một bên đặt bên trong khung (mẫu `customer-page.ts`).
- **Hỏi rồi mới làm trên một bản ghi đang mở** (duyệt, ngừng dùng): `askThen` (`@shared/notify/ask-then`), không tự gọi `Notifier.ask` rồi gửi; bản ghi đổi trong lúc hộp thoại còn mở thì nó không gửi. Lý do lõi từ chối hiện bằng `mep-problem-note`.
- **Dữ liệu dạng cây:** `allRows` (`@core/state`, tải mọi trang, tối đa 2.000 dòng) và `mep-master-tree`. Đang lọc thì hiện danh sách phẳng kèm đường dẫn; kết quả lọc luôn hỏi lõi, không lọc trên các dòng đã tải.
- **Nhập từ tệp** (`features/imports`): dùng chung cho mọi loại tệp của lõi, không làm trang nhập riêng. Loại mới thêm một dòng ở `import-kinds.ts` (nhóm, quyền, lời nhắc, nơi xem kết quả; `scripts/import-kinds.test.mjs` đỏ khi thiếu hoặc sai quyền); trang danh sách có nút nhập bằng `importKind` của `mep-master-list`. Tệp gửi bằng `ApiClient.upload`: đường tải tệp là `POST` duy nhất không có `Idempotency-Key`, `idempotencyInterceptor` miễn đúng một đường đó. Tệp CSV người dùng (`POST /api/account-requests/import`) không thuộc khung này và vẫn cần khóa: truyền `withIdempotencyKey` vào `upload`.
- **Danh sách con** (quy đổi, mã vạch, tỷ giá, vai trò của một người): ghi qua `RowCommands` (`@core/state`). Mã lỗi mà màn hình tự giải thích bên cạnh form thì đưa vào `shownHere` của `add`, để không hiện thêm thông báo chung (mẫu: xung đột tách nhiệm ở `user-roles-tab.ts`).
- **Quản trị** (`features/platform`): lõi không phát change feed cho người dùng, vai trò, yêu cầu tài khoản, nên ghi xong phải tự gọi `reload()`. Sau khi đổi quyền luôn nhắc `EFFECT_NOTE` (có hiệu lực trong khoảng một phút). Khóa, mở lại tài khoản là yêu cầu gửi đội vận hành, không phải `PUT` hồ sơ. Việc cần Giám đốc cho phép ngoại lệ thì gửi bằng `mep-director-link`: địa chỉ mang sẵn lựa chọn, trang mở ra tự điền form. Quyền hiện bằng câu mô tả của lõi; chức năng không có quyền xem riêng thì khai ở `READ_ELSEWHERE` (`roles/permissions.ts`). Đổi luồng duyệt có hiệu lực cả với chứng từ đang chờ: luôn nhắc `FLOW_EFFECT_NOTE` và hỏi lại cảnh báo của lõi (`FlowCatalog.load`), không tự tính khoảng hở ở giao diện. Cài đặt mới là một khối ở `settings/settings-page.ts` dùng `SettingStore`.
- **Tìm trên dữ liệu đã tải đủ** (danh mục quyền): `matchesText` (`@shared/text`), cùng cách bỏ dấu với lõi. Danh sách có phân trang vẫn hỏi lõi.
- **Form:** mỗi ô nằm trong `mep-field` (nhãn, lời nhắc, lỗi, `aria-*` tự gắn). Ô số và ô ngày gõ sai thì form có lỗi và giá trị là `null`, không giữ số cũ. Lỗi của lõi vào ô bằng `showFormErrors`, đưa con trỏ tới ô sai bằng `focusFirstError` (`@core/forms`). `FormGroup.controls` đặt tên trùng trường của lõi.
- **Mở form sửa thì gọi `store.beginEdit()`, đóng thì `endEdit()`.** Giữa hai lần đó change feed không đổi `etag`; quên gọi thì bản mới của người khác tới giữa chừng và lần lưu ghi đè họ mà không có 409.
- **Thay đổi chưa lưu:** trang cấp `UnsavedChanges`, để ở thuộc tính `unsaved`, route có `canDeactivate: [unsavedChangesGuard]`; mỗi form gọi `track`. Đổi thẻ thì tự hỏi `confirmDiscard()`. Lưu xong gọi `markAsPristine()` trước khi chuyển trang.
- **Hỏi trước khi làm** bằng `Notifier.ask` (kèm ô ý kiến khi cần), không dùng `window.confirm`.
- **Màn hình sửa cần hai lớp:** `await MfaGate.ensure(quyền)` trước khi mở form; `false` thì thôi. Không tự gửi lại việc sau khi xác thực.
- **Tên từ id:** `mep-ref` (hoặc cột `ref` của bảng), không tự gọi `/api/labels`. Chứng từ khác thì dùng `mep-document-link`: có số, và có liên kết khi màn hình của loại đó đã làm và người xem mở được. Trong code thì `LabelStore.find` (một lần) hoặc `request` rồi `label`; hỏi cùng lúc thì gộp thành một request, và chứng từ chưa có số thì lần sau hỏi lại.
- **Dòng hàng:** `mep-line-grid` trên `FormArray`. Điền sẵn ô khác (đơn giá) thì chỉ điền ô `pristine`. Đổ chứng từ đã lưu vào form thì `reset` phần đầu trước, thêm dòng sau; làm ngược lại thì ô mặt hàng phát thay đổi và giá đã lưu bị tra lại. Cột `kind: 'ref'` hiện tên từ id, cột tên không đặt `width` thì rộng ít nhất 12rem (bảng cuộn ngang khi thiếu chỗ), `when(line)` cho ô chỉ có ở một số dòng (lô, hạn dùng), `warning(line)` là câu nhắc không chặn lưu, `kind: 'progress'` là thanh tiến độ kèm số; danh sách dòng do chứng từ nguồn quyết định thì `canAdd = false`, phải giữ đủ mọi dòng thì thêm `canRemove = false`. Người dùng chọn trong một danh sách có sẵn (các lần nhận hàng của hóa đơn mua) thì có cột `kind: 'check'`: ô của dòng không chọn phải `disable` để khỏi bị kiểm, chỉ gửi dòng được chọn, và ghi đè `fieldOf` để lỗi `lines[k]` của lõi về đúng dòng trên màn hình. Ô mặt hàng gắn với ô đơn vị tính bằng `ItemUnitsStore.follow`; bảng có thể dài hàng trăm dòng (bảng giá) thì truyền `later = true` và gọi `load` khi người dùng tới dòng đó, nếu không mở form là gửi hàng trăm request.
- **Trang chứng từ:** cấp `DocumentDesk` (`core/approvals`) ở component của trang và gọi `open` một lần. Nó tải trạng thái duyệt (`GET /api/documents/{loại}/{id}/approval`) và lịch sử, hỏi rồi trình, duyệt, trả về, xóa nháp, và không gửi khi chứng từ đã đổi giữa lúc hỏi và lúc bấm. Nút theo `approval` của lõi: trang không tự suy ra ai duyệt được. `mep-lifecycle-actions` hiện nút, `mep-approval-note` hiện một câu "đang chờ ai" hoặc "vì sao chưa duyệt được" (chữ ở `shared/document/approval-text.ts`). Loại có cách gọi riêng thì đổi chữ nút bằng `labels` (phiếu kho: "Xác nhận") và nói rõ hậu quả trong câu hỏi bằng `approveQuestion`, `returnHint` của `DocumentDesk`.
- **Nền của trang và form chứng từ** (mẫu `features/purchasing/orders`): trang kế thừa `DocumentPage` (`core/approvals`: tải theo `:id`, mở và đóng form, lưu nháp, `approvalCan`, `openDesk`) và dựng bằng `mep-document-frame` (tiêu đề, nút, câu chờ duyệt, lịch sử); nút riêng đặt trong `<ng-container actions>`. Form kế thừa `LinesForm` (có dòng hàng) hoặc `EntryForm` (`core/forms`): chỉ khai `form`, `lines`, `isBlank`, rồi phát nội dung khi `complete()` trả `true`. Khối `@if` có nhiều phần tử gốc không vào được chỗ riêng (`status`, `actions`) của đầu trang: tách mỗi khối một phần tử, và nhìn trên trình duyệt vì test không thấy lỗi này.
- **Dữ liệu đi kèm** của bản ghi đang mở (các lần nhận hàng, chứng từ liên quan) tải bằng `relatedData` (`core/state`): tự tải lại khi bản ghi hay chủ đề liên quan đổi, có `failed` để mời thử lại. Không dùng `rxResource` trong trang. Chuỗi chứng từ hiện bằng `mep-related-documents`; loại không có quyền xem thì `canOpen = false`, chỉ hiện số.
- **Phần chung của chứng từ có hàng** ở `@core/documents`: cột mặt hàng, đơn vị tính, số lượng (`itemColumns`, `SHOWN_ITEM_COLUMNS`), dòng chỉ xem (`shownLines`, `noLine`), chứng từ liên quan (`relatedDocuments`, `stockMovesOf`), `isUuid` để đọc id trên địa chỉ. Phần chung của bán hàng (dòng có giá và chiết khấu, dòng cộng) ở `features/sales/common`. Đặt ở `core` vì `shared` không được import `@ui`.
- **Dòng có nhiều ô** (dịch vụ, tài sản của hóa đơn mua) thì mỗi dòng một `fieldset.mep-form-block` chứa lưới ô, không nhét vào `mep-line-grid`: từ khoảng sáu ô nhập trở lên là chữ trong ô bị cắt.
- **Phiếu đảo:** khai thao tác `reverse` ở `transition` của kho (trả về phiếu đảo vừa lập, không gửi `If-Match`) rồi gọi `askReversal` (`core/approvals`): hỏi lý do, lập phiếu đảo ghi ngày hôm nay, sang trang phiếu đảo. Phiếu đảo không có nút "Sửa"; hai chứng từ dẫn sang nhau bằng `mep-document-link`.
- **Hóa đơn điện tử** (hóa đơn bán, hàng trả lại): tình trạng chỉ suy ra ở `issueState` (`features/sales/common/einvoice.ts`), hiện bằng `mep-einvoice-note`, nút Gửi lại, Hủy, Tải XML bằng `mep-einvoice-actions`. Bị từ chối (`REJECTED`) mới có nút Hủy; chưa gửi tới nơi (`UNDELIVERED`) chỉ gửi lại, và câu hỏi của hai trường hợp khác nhau (`reissueQuestion`). Đã duyệt chưa phải là xong: câu trên trang phải nói đang chờ phát hành hay chờ ghi sổ.
- **Hóa đơn thay thế** có form riêng (`ReplacementForm`): cột đang sai cạnh cột sửa thành, chưa khác gì thì báo ngay trên form. Không mở bằng form thường.
- **Báo trước một luật của lõi** (lệch giá thì thêm cấp duyệt: `purchasing/invoices/price-variance.ts`): viết thành hàm thuần, cùng thứ tự làm tròn với lõi, dùng `divide`, `multiply`, `subtract`, `sum` của `@shared/decimal`; có test bằng số. Lõi vẫn là nơi quyết, nên thiếu dữ liệu thì bỏ lời báo, không chặn lưu.
- **Ô tài khoản kế toán:** `Lookups.accounts('627', '641', …)` và `resolveAccount`; giá trị của ô là số hiệu, không phải id.
- **Thân riêng của một lần chuyển trạng thái** (nhà cung cấp được chọn khi đóng yêu cầu báo giá) đi ở `data` của `transition`; ý kiến và lý do vẫn ở `comment`.
- **Người xem không thấy giá** thì không mở form có giá: số lõi trả là `null`, lưu lại là ghi đè giá đã có.
- **Phiếu kho** (`features/inventory/moves`): phiếu lập từ đơn dựng từ `source-draft`, không tự tính phần còn lại. Lô và ô gộp thành một ô chọn, điền theo `pick-suggestions`; chọn khác thì nhắc, không chặn. Phòng mua, phòng bán không có `masterdata.location:read` nên ô cất hàng của họ chỉ để xem. Lập tay được phiếu chuyển kho và xuất dùng chung (`?moveType=OVERHEAD`: mỗi dòng một tài khoản và bộ phận, dòng qua 242 có khối lịch phân bổ); phiếu của xưởng chỉ xem và duyệt được.
- **Bảng quá dài để vẽ một lượt** (kiểm kê tới 5.000 dòng, `features/inventory/counts/count-form.ts`): mỗi trang 100 dòng là một `FormArray` riêng nằm trong form, chuyển trang bằng `mep-line-pager`, `numbers` của lưới giữ đúng số thứ tự, và vẫn lưu một lần. Angular xóa lỗi gắn tay (`setErrors`) khi vẽ một ô, nên phải sang trang có lỗi, vẽ xong (`afterNextRender`) rồi mới gắn lỗi của lõi. Câu nhắc cho cả dòng đi qua `rowNote`, hiện được cả khi chỉ xem. Lõi đánh lại id dòng sau mỗi lần lưu, nên so trước với sau theo nội dung của dòng.
- **Quét mã:** `mep-scan-box` (`features/inventory/common`) lo ô quét, tra `/api/scan`, hỏi khi khớp nhiều nơi, báo bằng chữ và âm thanh;
  trang chỉ cài `take(match)` trả `accepted` hoặc `refused`. Mỗi lần quét là một đơn vị tính của mã, đổi đơn vị bằng `convert`: đổi ra số
  lẻ quá 4 chữ số thì từ chối, không làm tròn. Luật nhận mặt hàng phải dùng chung cho chọn tay, dán và quét (`refuseItem`).
- **Dán từ Excel:** `mep-paste-lines` với cột lấy ở `paste-columns.ts` (`@core/documents`) và `LinesForm.addPasted`. Phép đọc nằm ở
  `pasted-rows.ts`, số chỉ đọc bằng `parsePastedDecimal` với dấu thập phân đã biết; không đoán dấu.
- **Bản in:** `mep-download-button` với `printout(client, loại, id)` (`@core/documents`). Địa chỉ gọi lõi viết đủ chữ, không ghép chuỗi: `check:api`
  đối chiếu từng địa chỉ với `openapi.json`.
- **Tiền** (`features/finance`): phiếu thu, phiếu chi với một đối tác kế thừa `DebtForm` và cấp `DebtLines`: danh sách khoản còn nợ do lõi trả, đã trừ phần phiếu
  khác đang giữ; giao diện không tự tính số còn nợ. Số tiền đi theo tổng các khoản cho tới khi người dùng gõ. Phiếu không có ô đơn vị: đơn vị là
  của quỹ, đọc ở `CashAccounts` (quỹ không có trong `/api/labels`). Dòng `OPEN_ITEM` hiện theo `openItem`, không theo id. Chi quá số dư quỹ chỉ nhắc
  bằng `mep-balance-note`, không chặn. Mỗi loại phiếu chi một form, chọn ở `payment-entry.ts`. Ô chọn có giá trị chưa có trong danh sách (đang tải,
  ngoài phạm vi) phải thêm một dòng chữ cho nó, không để hiện id.
- **Sao kê và lệnh chuyển tiền** (`features/finance/bank`, `features/finance/transfers`): việc người xem không làm được thì ẩn nút và hiện lý do lõi trả
  (`…BlockedReason`), giao diện không tự xét ai đã duyệt, ai đã xuất. Xuất tệp là hai bước: `POST` ghi nhận lần xuất, rồi `GET` tải tệp; lưu tệp bằng
  `saveFile` (`@shared/files`). Sửa một dòng sao kê thì đọc lại dòng đó để lấy `ETag` rồi mới gửi (`BankStatements.change`). Tệp bảng tính người dùng chọn kiểm ở
  `refuseSheet` (`@shared/files`). Form nhận điền sẵn từ địa chỉ thì kiểm từng tham số, giá trị lạ coi như không có (`receipt-new-page.ts`).
- **Số liệu tính trên cả doanh nghiệp** (sổ cái, công nợ, hạch toán lỗi, quy tắc, số dư đầu kỳ, báo cáo): trang khai `wholeTenant: true` ở `MepModulePage` và route
  dùng `requirePermissionEverywhere`; hỏi bằng code thì `session.canEverywhere(mã)`. `session.can` chỉ đúng cho chứng từ thuộc một đơn vị.
- **Kế toán** (`features/accounting`): khối "Bút toán" của một chứng từ là `mep-document-entries` với `DocumentDesk.entries` (tự tải khi chứng từ đã ghi sổ và người xem đọc
  được sổ cái ở toàn doanh nghiệp). Khớp công nợ và bù trừ dùng chung `OpenItemChoice` (`common/open-item-choice.ts`). Bộ lọc đổi thì ghi lên địa chỉ qua `changeFilter`
  (`common/filters.ts`). Tên của mã sự kiện ở `common/names.ts`; `scripts/event-names.test.mjs` đỏ khi lõi có mã mới mà bảng này chưa có.
- **Thẻ tài sản và thẻ chi phí 242** (`features/accounting/cards`): hai loại cùng khuôn nên dùng chung trang, form và kho; phần khác nhau chỉ ở `CardMeta` (token `CARD`, cấp ở
  route) và `CardApi` (đổi tên trường của lõi về tên chung). Trang danh sách của một mục hiện các danh sách anh em bằng `mep-card-tabs`. Ghi giảm (`disposals`) dùng cho cả hai loại;
  số tiền của dòng luôn do lõi tính, form chỉ chọn thẻ.
- **Lý do lõi từ chối ở lại trên trang:** `store.error()` của `withRecord`, `withDocument` còn đó khi change feed tải lại đúng phiên bản đang xem, và mất khi bản ghi đã đổi. Trang chứng từ
  có thể bị từ chối lúc trình, duyệt vì nhiều lý do thì hiện `mep-problem-note` lúc xem, đừng chỉ dựa vào thông báo nổi.
- **Lưới dòng:** cột `lookup` cần nguồn gợi ý khác nhau theo dòng thì khai `forLine`; bảng quá nhiều cột thì bật `keepWidths` để cuộn ngang thay vì ép cột.
  Thay cả bộ dòng của một `FormArray` thì phải phát sự kiện một lần (`updateValueAndValidity()`, không `emitEvent: false`): lưới vẽ lại theo sự kiện, im lặng thì còn dòng cũ.
  Trang chi tiết quay về một thẻ của danh sách thì truyền `backQuery` cho `mep-page-header`.
- **e2e cần sổ sách trống hoặc đăng nhập hai lớp** thì dựng doanh nghiệp riêng bằng `createOwnCompany` (`e2e/own-company.ts`): mọi người có OTP, `stepUp` bấm
  nút cần hai lớp (không làm gì khi stack tắt hai lớp, tức là mặc định; `MEP_E2E_MFA=true` thì bật), `importCsv` nhập tệp đầu kỳ.
- **Bản ghi chưa khai bao giờ** (`settings/item-setting.store.ts`): `GET` trả 404 thì mở form trống với `ETag` `"0"`; lỗi khác vẫn báo như thường.
- **Loại chứng từ:** tên gọi và đường dẫn của mỗi loại ở `shared/document/work-types.ts`; `scripts/work-types.test.mjs` đỏ khi lõi có loại mới mà bảng này chưa có, kể cả loại luồng ngoại lệ (`*_FLOW_TYPE`). Làm xong màn hình của một loại thì thêm đường dẫn ở đây, trang chủ và hàng chờ tự mở được.
- **Số việc chờ duyệt** lấy từ `InboxCount`, danh sách ở trang chủ và hàng chờ tải lại qua `UpdatesService.watchAny`; không tự hỏi vòng.
- **Ô chọn danh mục** (khách hàng, mặt hàng, kho…) dùng nguồn có sẵn ở `Lookups` (`shared/lookups`). Ngày hôm nay lấy `vietnamToday()` (`shared/dates`), không dùng múi giờ của máy.
- **Ghi `POST` ngoài kho dữ liệu** (đề nghị, việc phụ): mẫu `ChangeDecider`, khóa giữ nguyên khi "Thử lại".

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
- Nút PrimeNG có `icon` phải kèm `ariaLabel`: PrimeNG không ẩn ký tự biểu tượng với trình đọc màn hình.
- Test màn hình chạy route, kho, form và `mep-ui` thật trên `HttpTestingController`, chỉ giả phiên và `Notifier`: dùng khung `Screen` (`core/testing/screen.ts`, mẫu `orders.spec.ts`) và `pageOf`, `select`, `pick` (`core/testing/forms.ts`), `approval`, `linkTo`, `itemUnits` (`core/testing/documents.ts`).
- e2e của một màn hình dùng người và vai trò thật do `e2e/company.ts` dựng, không dùng người có quyền cấu hình sẵn của profile `dev`: nhờ vậy thiếu quyền ở vai trò mẫu là đỏ. Bài kiểm đổi cấu hình chung (luồng duyệt, cài đặt, người quản trị) thì đăng ký doanh nghiệp riêng bằng `e2e/operator.ts`, không sửa doanh nghiệp A mà các bài khác đang dùng.
- e2e: `bash e2e/stack.sh test` (project compose `mep-m7check`; không bao giờ chạm project `mep`). Mỗi lúc một tiến trình nặng.
