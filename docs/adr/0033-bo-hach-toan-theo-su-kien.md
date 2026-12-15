# ADR 0033: Bộ hạch toán theo sự kiện: quy tắc có cấu trúc, hàng đợi lỗi của kế toán, cổng đặt "Đã ghi sổ"

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-14
- **Liên quan:** [mục 4.5](../spec/04-quy-trinh.md), [mục 6](../spec/06-hach-toan.md), [mục 9](../spec/09-kien-truc.md), ADR 0002, ADR 0003, ADR 0017, ADR 0031, ADR 0032

## Bối cảnh

Việc 2 của GĐ 1 là bộ hạch toán ở core-worker: đọc outbox, áp `acc.posting_rule`, kiểm Nợ = Có, hàng đợi sự kiện lỗi cho kế toán (ADR 0003). Sổ cái và cửa ghi `GeneralLedger.post` đã có (ADR 0032). Bốn chỗ chưa có lời giải:

1. **Ai đặt `POSTED` cho chứng từ nghiệp vụ** (điểm chưa chốt từ M5). Bút toán do `accounting` ghi, chứng từ thuộc module nghiệp vụ. `accounting` không được sửa dữ liệu nghiệp vụ; module nghiệp vụ không được phụ thuộc `accounting` (vòng phụ thuộc, ADR 0003).
2. **Hàng đợi lỗi.** Mục 6: "sự kiện lỗi nằm lại trong hàng đợi để kế toán xử lý, không chặn nghiệp vụ". Đường thử lại của outbox (ADR 0017) thử 10 lần rồi đặt `FAILED`, không có công cụ đặt lại, và người của tenant không xem được.
3. **Cú pháp `acc.posting_rule`.** Mục 6 chỉ có ví dụ `${customer.receivableAccount}`; skill `mep-posting` để việc chốt cho GĐ 1.
4. **Thêm handler cho loại sự kiện đã có** (điểm chưa chốt từ M6, ADR 0017 phần Hệ quả). Lúc triển khai cuốn chiếu, worker bản cũ chỉ biết handler của nó, nên có thể đặt `DONE` cho sự kiện trước khi handler mới chạy lần nào.

## Quyết định

Người dùng chốt bốn điểm ngày 2026-12-14, cả bốn theo khuyến nghị.

### 1. Cổng `DocumentPostingTarget` ở `platform.kernel`

- Module nghiệp vụ cài `vn.mep.platform.kernel.DocumentPostingTarget` cho từng loại chứng từ của mình: `documentType()` (trùng `DocumentEntity.documentType()`) và `markPosted(documentId)`. Cài đặt khóa chứng từ, rồi gọi `DocumentLifecycle.markPosted`; chứng từ đã `POSTED` thì không làm gì. Chạy được dưới danh tính của handler, không đòi quyền.
- Bộ hạch toán gọi cổng này **trong cùng transaction** ghi bút toán. Chứng từ và sổ cái cùng đổi hoặc cùng không. Không có cài đặt cho `documentType` thì bỏ qua, vì có sự kiện không gắn chứng từ có vòng đời.
- Chiều phụ thuộc giữ nguyên: module nghiệp vụ → `platform`, `accounting` → `platform`. Cùng mẫu với `OrgUnitDirectory` và `ImportTarget`. Hai cài đặt cùng một `documentType` thì lõi không khởi động.
- Sự kiện mang được bút toán cài `vn.mep.platform.kernel.PostableEvent`: `documentType`, `documentId`, `docNo`, `docDate` (ngày chứng từ, quyết định kỳ), `orgUnitId` (đơn vị của bút toán). Bộ hạch toán đọc các trường này trong JSON của sự kiện.
- Một chứng từ phát hai sự kiện hạch toán (ví dụ bảng lương: HR-PAY và HR-INS): bút toán đầu tiên đặt `POSTED`, bút toán sau vẫn ghi bình thường. Module nào cần "chỉ `POSTED` khi đủ" thì tự xử lý trong cài đặt của mình.

### 2. Hàng đợi `acc.posting_event` của kế toán

- Mỗi sự kiện mà bộ hạch toán nhận được thành đúng một dòng `acc.posting_event`, duy nhất theo `(tenant_id, event_id)`. Dòng chép lại nội dung sự kiện: outbox dọn sự kiện `DONE` sau hạn lưu, còn kế toán cần nội dung đó để hạch toán lại.
- Trạng thái: `POSTED` (có `journal_entry_id`), `ERROR` (có `error_code`, `error_detail`), `IGNORED` (có lý do). Không có `PENDING`: dòng được tạo và xử lý trong cùng transaction của handler. `POSTED` và `IGNORED` là cuối, trigger `acc.guard_posting_event_status()` (`MEP08`) chặn đổi tiếp. `mep_app` không có `delete`.
- **Lỗi nghiệp vụ không làm hỏng outbox.** Handler ghi dòng `ERROR` và kết thúc thành công; outbox đặt `DONE`. Lỗi nghiệp vụ là: thiếu quy tắc, trường của sự kiện thiếu hoặc sai, Nợ ≠ Có, tài khoản không hạch toán được, đối tượng hoặc đơn vị không dùng được, kỳ không mở. Phần kiểm chỉ đọc và **không ném lỗi qua proxy transaction**: `GeneralLedger.problemsOf` chạy đúng các bước kiểm của `GeneralLedger.post` rồi trả lỗi (nếu có) thay vì ném, và `FiscalPeriodService.openPeriod` trả lý do thay vì ném. Một `BusinessException` đi qua proxy `@Transactional` sẽ đánh dấu cả transaction phải rollback, còn savepoint (`PROPAGATION_NESTED`) không dùng được vì `JpaTransactionManager` của dự án không hỗ trợ (`ChangeFeedIT.nestedTransactionsAreNotSupported`). Phần ghi (`GeneralLedger.post`, cổng `markPosted`, đổi trạng thái dòng) chạy sau khi kiểm đã qua. Lỗi ở phần ghi là lỗi kỹ thuật: ném ra, outbox thử lại như cũ.
- Kế toán xử lý ở `/api/posting-events`:
  - `GET` lọc theo trạng thái và mã sự kiện (quyền `accounting.posting-event:read`);
  - `POST /{id}/retry` sau khi đã sửa quy tắc, mở tài khoản hay mở lại kỳ (`accounting.posting-event:post`, `If-Match`). Kết quả là `POSTED` hoặc `ERROR` với lý do mới; lỗi nghiệp vụ khi hạch toán lại vẫn trả 200 kèm trạng thái;
  - `POST /{id}/ignore` kèm lý do 10–500 ký tự (`accounting.posting-event:cancel`, nhạy cảm, MFA). Bỏ qua nghĩa là nghiệp vụ không bao giờ vào sổ, và chứng từ nguồn ở lại `APPROVED`.
- **Khóa kỳ chờ bộ hạch toán.** Bean `PeriodCloseCheck` của bộ hạch toán chặn khóa kỳ trong hai trường hợp:
  - còn dòng `ERROR` có `doc_date` trong kỳ, hoặc dòng `ERROR` chưa đọc được ngày;
  - outbox của tenant còn sự kiện `PENDING`/`FAILED` thuộc loại mà bộ hạch toán nghe nhưng handler kế toán chưa xử lý. Đếm qua `PlatformApi.unhandledEventCount`, không tính theo ngày: ngày nằm trong nội dung mà `platform` không hiểu, và sự kiện chờ thường xong trong vài giây.

### 3. Quy tắc có cấu trúc, không có ngôn ngữ biểu thức

- `acc.posting_rule`: theo tenant, mã sự kiện (`SAL-INV`, `FIN-RCV`…), `effective_from`, `ACTIVE`/`INACTIVE`, diễn giải. Duy nhất theo `(tenant, mã sự kiện, effective_from)`. Bộ hạch toán chọn quy tắc `ACTIVE` có `effective_from` lớn nhất không sau ngày chứng từ. Vì vậy ngừng dùng quy tắc mới nhất thì sự kiện từ ngày đó trở đi rơi về quy tắc `ACTIVE` cũ hơn (nếu có), không thành lỗi: muốn chặn hạch toán thì ngừng dùng cả quy tắc cũ. Đổi tài khoản từ một ngày là thêm quy tắc mới; sửa quy tắc đang dùng áp cho lần hạch toán sau (kể cả hạch toán lại). Bút toán đã ghi không đổi; `acc.posting_event.posting_rule_id` giữ quy tắc đã dùng.
- `acc.posting_rule_line`: bên (`DEBIT`/`CREDIT`) và tài khoản. Tài khoản là **một trong hai**: số hiệu cố định (`account_code`, của danh mục hoặc tài khoản chi tiết), hoặc **đường dẫn trường** chứa số hiệu (`account_field`). Thêm vào đó:
  - đường dẫn trường số tiền (`amount_field`);
  - tùy chọn lặp theo một danh sách (`foreach_field`, ví dụ `lines`; khi đó đường dẫn bắt đầu bằng `line.` đọc trong phần tử);
  - tùy chọn đối tượng công nợ (`partner_type` cố định `CUSTOMER`/`SUPPLIER` + `partner_field`) và đơn vị chịu chi phí (`org_unit_field`).
- Đường dẫn trường là các tên ghép bằng dấu chấm (`^[a-zA-Z][a-zA-Z0-9]*(\.[a-zA-Z][a-zA-Z0-9]*){0,3}$`). Không có phép tính, hàm hay lệnh tra cứu, nên không có rủi ro tiêm mã. Ví dụ `${customer.receivableAccount}` của mục 6 làm được khi module nguồn đưa sẵn số hiệu vào sự kiện. Tra tài khoản theo dữ liệu chủ (nhóm hạch toán của mặt hàng…) thêm sau thành một loại nguồn tài khoản mới, kèm cập nhật ADR này.
- Số tiền: chuỗi hoặc số nguyên trong JSON, VND nguyên không âm. Số thực (dễ mất chính xác), số lẻ hay số âm là lỗi `MEP-ACC-POSTING-FIELD-INVALID`. Dòng có số tiền 0 bị bỏ (ví dụ thuế 0%), không thành dòng sổ.
- Quy tắc mặc định theo TT99 của từng mã sự kiện nạp cùng loại sự kiện đầu tiên dùng nó (FIN-RCV, FIN-PAY ở việc thu chi của GĐ 1). Hiện chưa có quy tắc mặc định nào.
- API `/api/posting-rules`, quyền `accounting.posting-rule:read|create|update` (`create` và `update` cần đăng nhập hai lớp, ADR 0023: quy tắc quyết định tài khoản của mọi bút toán tự động); sửa thay cả bộ dòng (`If-Match`), ngừng dùng và dùng lại. Ghi `@AuditTrail`. Lúc lưu kiểm: ít nhất một dòng Nợ và một dòng Có, đường dẫn đúng dạng, `line.` chỉ dùng khi có `foreach_field`, và số hiệu cố định có trong danh mục hoặc là tài khoản chi tiết của tenant. Tài khoản hạch toán được hay không kiểm lúc hạch toán, theo ngày chứng từ.
- Handler: mỗi loại sự kiện một bean kế thừa `PostingEventHandler` (tên `accounting-posting-<mã sự kiện viết thường>`, quyền `accounting.posting-event:post`). Bean nằm ở `accounting`, cạnh khai báo phụ thuộc `<module> :: events`; không gắn profile, để `api` cũng thấy danh sách khi khóa kỳ.

### 4. Thêm handler cho loại sự kiện đã có: quy tắc vận hành

- Bản phát hành nào **thêm handler cho loại sự kiện đã có** thì dừng hết worker bản cũ **trước** khi thay node api. Script `infra/staging/rolling-deploy.sh` có `STOP_WORKERS_FIRST=1` cho trường hợp này. Trong lúc không có worker, sự kiện nằm `PENDING` và chạy khi worker mới lên. Quy trình ghi ở `docs/ops/trien-khai.md`.
- Handler kế toán của GĐ 1 đi cùng loại sự kiện mới phát hành cùng đợt (FIN-RCV, FIN-PAY), nên chưa gặp trường hợp này. Quy tắc áp từ lần đầu có handler mới cho loại cũ.
- Công cụ đặt lại sự kiện `FAILED` cho đội vận hành:
  - `GET /api/operator/outbox-events` liệt kê sự kiện `FAILED` của mọi tenant: id, tenant, loại, số lần thử, thời điểm. Không có nội dung, không có lỗi gốc;
  - `POST /api/operator/outbox-events/{id}/retry` đưa sự kiện về `PENDING` với `attempts = 0`.

  Cả hai qua hàm `SECURITY DEFINER` (`plt.list_failed_outbox_events`, `plt.retry_failed_outbox_event`), quyền `operator.outbox-event:read|update` của client dịch vụ. Hai quyền này nằm ngoài `plt.permission`, và thân service gọi `Operators.requireOperator()`.

## Hệ quả

- `accounting` vẫn không sửa dữ liệu nghiệp vụ: nó gọi cổng do module nghiệp vụ cài, module đó quyết định. Chứng từ `POSTED` khi và chỉ khi có bút toán (trừ trường hợp hai sự kiện ở trên), nên `POSTED` dùng làm điều kiện "đã vào sổ" ở báo cáo và lưu trữ được.
- Lỗi cấu hình của kế toán không làm outbox `FAILED` và không cần bên vận hành. Kế toán tự thấy và tự xử lý trong tenant của mình. Outbox `FAILED` chỉ còn cho lỗi kỹ thuật.
- Phần kiểm của `GeneralLedger.post` và của `problemsOf` là một hàm, nên kiểm trước và kiểm lúc ghi không lệch nhau. Giữa hai lần, kỳ được khóa dòng `FOR SHARE` và cây tài khoản giữ khóa advisory chia sẻ, nên kỳ không bị khóa và tài khoản không bị ngừng dùng chen giữa. Nếu `post` vẫn ném lỗi nghiệp vụ (trường hợp không lường trước) thì transaction rollback và outbox thử lại; sau `max-attempts` lần sự kiện thành `FAILED`, bên vận hành đặt lại bằng công cụ ở mục 4.
- Quy tắc không có biểu thức nên kém linh hoạt hơn mục 6: phép tính (ví dụ tổng có thuế) do module nguồn tính sẵn và đưa vào sự kiện. Cần tra cứu thì thêm loại nguồn tài khoản có tên rõ, không mở ngôn ngữ biểu thức.
- Bút toán đảo của bút toán từ sự kiện (hàng bán bị trả lại, hủy hóa đơn) do sự kiện riêng của module nguồn sinh (SAL-RET…), không đảo trực tiếp từ hàng đợi.
- Tenant đã có phải được giao tay các quyền mới (`accounting.posting-rule:*`, `accounting.posting-event:*`); vai trò mẫu của tenant mới đã có sẵn.
- Xem lại khi: cần tra tài khoản theo dữ liệu chủ (thêm loại nguồn tài khoản); hoặc số tenant hay số sự kiện làm việc dừng worker lúc triển khai không chấp nhận được (khi đó chuyển sang lưu tập handler mong đợi theo loại sự kiện, kèm trigger chặn `DONE` sớm).
