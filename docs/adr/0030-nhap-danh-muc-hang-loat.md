# ADR 0030: Nhập danh mục hàng loạt qua vùng tạm `plt.import_batch`

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-11
- **Liên quan:** [ADR 0014](0014-quy-uoc-rest-api.md), [ADR 0020](0020-nguoi-dung-vai-tro-quyen-va-pham-vi-du-lieu.md), [ADR 0024](0024-tai-khoan-nguoi-dung-hang-doi-yeu-cau.md), [ADR 0028](0028-du-lieu-chu-md.md), đặc tả [mục 11](../spec/11-so-du-dau-ky.md)

## Bối cảnh

Mục 11 đặc tả mô tả quy trình nhập 5 bước cho dữ liệu đầu kỳ (số dư, công nợ mở, tồn theo lô, thẻ TSCĐ…): mẫu Excel, vùng tạm `plt.import_batch`, đối chiếu, ghi chính thức, khóa. Phần cần cho GĐ 0 là **danh mục** (khách hàng, nhà cung cấp, mặt hàng, kho; "nhân viên" của mục 11.1 dời sang GĐ 4 cùng module `hr`): chưa có sổ cái nên chưa có số dư để đối chiếu, nhưng cơ chế (mẫu, vùng tạm, tệp lỗi theo dòng, chống nạp trùng, hủy) dùng chung cho các loại dữ liệu đầu kỳ ở GĐ 1–4. Hai ràng buộc cần chốt:

- `POST /api/**` của người dùng bắt buộc `Idempotency-Key` và `IdempotencyFilter` đọc cả thân vào bộ nhớ, tối đa 1 MiB (ADR 0014); tệp Excel của doanh nghiệp vài nghìn dòng vượt mức đó. Cùng nội dung tệp gửi hai lần thì đã có cách chống: mã băm nội dung (mục 11.3).
- `platform` không phụ thuộc module nào, mà ghi khách hàng, mặt hàng, kho là việc của `masterdata` (có quy tắc duyệt, mã duy nhất, kiểm đơn vị tính…).

## Quyết định

**1. Vùng tạm.** `plt.import_batch` (một dòng mỗi lô: loại, tên và định dạng tệp, SHA-256 thân tệp, trạng thái `STAGED` → `COMMITTED` | `CANCELLED`, số dòng, số dòng lỗi) và `plt.import_row` (mỗi dòng của tệp một bản ghi `jsonb` cùng lỗi của dòng). Hai bảng có RLS đủ bộ. **Dòng của vùng tạm chỉ tồn tại khi lô còn `STAGED`:** ghi hoặc hủy xong thì xóa (dữ liệu khách hàng và nhà cung cấp không nằm lại ở bảng tạm; lô giữ số đếm và mã băm). Mã băm duy nhất theo (tenant, loại) cho lô `STAGED` hoặc `COMMITTED` (chỉ mục duy nhất từng phần): nạp lại cùng tệp bị từ chối `MEP-PLT-IMPORT-DUPLICATE-FILE`; hủy lô thì nạp lại được.

**2. Cổng cắm `ImportTarget` ở `platform.kernel`.** Mỗi loại danh mục là một bean cài `ImportTarget` (`kind`, `columns`, `validate(rows)`, `commit(rows)`); `platform` chỉ giữ lô, đọc tệp, mẫu, tệp lỗi và API, không biết loại nào có. `masterdata` cài bốn bean (`internal.importing`): `CUSTOMER`, `SUPPLIER`, `ITEM`, `WAREHOUSE`. Cùng mẫu với `OrgUnitDirectory` (ADR 0028): chiều phụ thuộc vẫn là `masterdata` → `platform`. Đơn vị tính, đơn vị tổ chức, vị trí **không** nhập hàng loạt (tạo tay, số lượng ít; kho và mặt hàng tham chiếu chúng bằng mã).

**3. Ghi chính thức đi qua service của module.** `commit` gọi `CustomerService.create`, `SupplierService.create`, `ItemService.create`, `WarehouseService.create`: mọi quy tắc của việc tạo tay vẫn áp dụng (mã duy nhất, kiểm đơn vị tính, người dùng, `@AuditTrail`, `notifyChange`). Khách hàng và nhà cung cấp vào ở **`DRAFT`** và vẫn cần người **khác** duyệt từng bản ghi (ADR 0028: nhập hàng loạt không phải đường vòng quanh duyệt); mặt hàng và kho tạo thẳng như tạo tay. Mẫu không có hạn mức công nợ (quyền riêng) và không có tài khoản ngân hàng (GĐ 1). `validate` và `commit` chạy dưới transaction và tenant của `platform`, và mỗi bean tự mang `@PreAuthorize` quyền tạo của loại: người chỉ có quyền nhập mà không có `masterdata.customer:create` không nhập được khách hàng.

**4. Luồng và API** (`vn.mep.platform.internal.importing`, controller `@Profile("api")`):

- `GET /api/import-kinds` (loại và cột), `GET /api/import-templates/{kind}?format=xlsx|csv` (mẫu: trang "Nhập" chỉ có tiêu đề, trang "Hướng dẫn" nêu cột bắt buộc, mô tả, ví dụ).
- `POST /api/import-batches?kind=…&fileName=…` nhận tệp thô (`text/csv` UTF-8 hoặc `.xlsx`), không `multipart`. **Đường duy nhất được miễn `Idempotency-Key`** (so khớp đúng đường dẫn, không phải đường con): chống gửi trùng bằng mã băm; trần cỡ tệp `mep.imports.max-bytes` (10 MiB) do controller chặn trước khi đọc (`Content-Length` rồi giới hạn đọc; quyền nhập và quyền tạo của loại kiểm **trước** khi đọc thân qua `ImportTarget.authorize()`, để người không có quyền không làm máy chủ đệm 10 MiB), mỗi ô tối đa 1000 ký tự, 413 `MEP-API-PAYLOAD-TOO-LARGE`. Lỗi của **từng dòng không làm hỏng việc nạp**: lô được tạo (`201`) kèm `errorRows`; chỉ lỗi cấu trúc cả tệp (không đọc được, sai tiêu đề, cột lạ, quá `mep.imports.max-rows`=2000 dòng) mới bị từ chối `MEP-PLT-IMPORT-FILE-INVALID`.
- `GET /api/import-batches`, `GET /api/import-batches/{id}` (kèm `ETag`), `GET /api/import-batches/{id}/errors` (CSV UTF-8 có BOM: mỗi lỗi một dòng gồm số dòng, cột, thông điệp rồi các ô gốc; ô bắt đầu bằng `=`, `+`, `-`, `@` được thêm dấu nháy đơn để Excel không chạy thành công thức).
- `POST …/{id}/commit` và `…/cancel` (`If-Match` và `Idempotency-Key` như mọi `POST` khác). **Chỉ người đã tải tệp lên mới ghi được** lô (403 `MEP-API-FORBIDDEN` với người khác): khách hàng và nhà cung cấp nhập vào `DRAFT` mang `created_by` là người ghi, và việc duyệt từ chối người tạo, nên nếu người khác ghi thì người soạn tệp tự duyệt được dữ liệu mình soạn. `commit` **kiểm lại toàn bộ dòng** (dữ liệu có thể đổi từ lúc nạp), còn lỗi thì `409 MEP-PLT-IMPORT-HAS-ERRORS` (nêu tối đa 20 lỗi đầu; không đổi gì) và người dùng hủy lô, sửa tệp rồi nạp lại; hết lỗi thì ghi cả lô trong một transaction (một dòng hỏng là hủy cả lô).
- Quyền `platform.import-batch:read|create|post|cancel` (không nhạy cảm; dữ liệu nhạy cảm vẫn do quyền tạo của từng loại giữ), trong vai trò mẫu Quản trị doanh nghiệp (vai trò mẫu này không giữ `masterdata.customer:create` và `masterdata.supplier:create`: muốn nhập khách hàng và nhà cung cấp thì giao thêm vai trò có quyền đó). `kind` ở database chỉ kiểm dạng (chữ hoa, số, gạch dưới), nên thêm loại không cần migration; `mep_app` không có `delete` trên `plt.import_batch`. Tải lên lấy khóa advisory theo tenant trước khi đếm lô mở và tra mã băm, nên hai lần tải cùng tệp song song ra một lô và một `DUPLICATE-FILE` (đường này không có `Idempotency-Key`). `GET …/errors` cần thêm quyền tạo của loại vì tệp lỗi mang nguyên các ô gốc (tên, mã số thuế, địa chỉ). Mỗi doanh nghiệp tối đa `mep.imports.max-open-batches` (20) lô `STAGED` (`MEP-PLT-IMPORT-TOO-MANY-OPEN`). Mã lỗi `MEP-PLT-IMPORT-*` (`ImportErrorCode`).

**5. Đọc tệp.** CSV theo RFC 4180 (UTF-8, có hoặc không BOM, ô trong nháy kép có thể chứa dấu phẩy và xuống dòng); .xlsx đọc trang tính **đầu tiên** bằng `fastexcel-reader`. Tiêu đề không phân biệt hoa thường, phải có đủ cột bắt buộc và không có cột lạ; dòng trống bị bỏ; số dòng báo lỗi là số dòng thật của tệp. Tệp `.xlsx` là gói zip: kiểm trước bằng cách giải nén thật có chặn (tối đa 1000 phần tử, 64 MiB giải nén) để chống zip bomb; thông điệp lỗi của thư viện không đưa ra ngoài. Ô số của Excel đọc thành số thường: mã số thuế và mã có số 0 đầu phải để cột ở dạng văn bản (số 0 gõ như số đã mất từ Excel, không khôi phục được).

## Hệ quả

- **Chưa làm:** giao diện nhập (mẫu, tải lên, xem lỗi, ghi) ở `mep-web`; các loại dữ liệu đầu kỳ của mục 11.1 (số dư, công nợ mở, tồn theo lô, TSCĐ) và bước đối chiếu và khóa (3 và 5 của mục 11.2): thêm cùng chức năng cần chúng ở GĐ 1–4, mỗi loại là một `ImportTarget` nữa; chế độ chạy thử trên tenant thử nghiệm (mục 11.3) là việc vận hành, không có mã riêng.
- Thân tệp được đọc hết vào bộ nhớ (tối đa 10 MiB, cộng bản `.xlsx` được ghi tạm một lần để kiểm zip) trong một request: đủ cho 2000 dòng; tệp lớn hơn cần cách tải lên khác và ADR mới.
- Nạp và ghi chạy **đồng bộ** trong request (không handler bất đồng bộ: ADR 0014). Ghi 2000 dòng khách hàng gọi `create` từng dòng (khóa advisory, kiểm trùng): chấp nhận được ở cỡ này; nếu đo thấy chậm thì chia lô hoặc dùng job, không đổi hợp đồng API.
- Lô `COMMITTED` giữ lại mãi (hàng đã ghi, mã băm chặn nạp trùng); lô `CANCELLED` không còn dòng. Chưa có job dọn lô cũ: số lượng nhỏ (một dòng mỗi lần nhập).
- Lô `STAGED` bị bỏ dở giữ dữ liệu ở vùng tạm vô hạn: cần job dọn sau N ngày (làm khi có giao diện nhập). Ghi 2000 dòng giữ khóa advisory của `md.<bảng>` suốt transaction nên người khác tạo tay cùng loại trong lúc đó chờ (503 `MEP-API-BUSY` sau 5 giây): chưa đo.
- Nhập vào là tạo mới: tệp không sửa được bản ghi đã có (mã trùng là lỗi dòng). Cập nhật hàng loạt nếu cần là chức năng khác.

## Cập nhật 2026-12-28 (ai nhập được gì, xem được gì)

Thiết kế [C1 lát 2](../phases/giao-dien/thiet-ke-c1-lat-2.md), TK-224 đến TK-227. Không có migration.

- **Vai trò mẫu:** vai trò nào tạo được ít nhất một loại dữ liệu có mẫu nhập thì có đủ bốn quyền `platform.import-batch:*` (quản trị doanh nghiệp, bán hàng, mua hàng, thủ kho, quản đốc, bảo trì, nhân sự, kế toán viên). Trước đó chỉ quản trị doanh nghiệp có, mà vai trò này không tạo được khách hàng, nhà cung cấp hay số dư đầu kỳ. Từng loại tệp vẫn đòi quyền tạo riêng.
- **Chỉ thấy loại mình tạo được:** `GET /api/import-kinds`, danh sách, chi tiết, lỗi và việc hủy đều lọc theo `ImportTarget.authorize()`; lô của loại khác là 404, để tên tệp lương, nhân sự không lộ sang bộ phận khác. Loại cần đăng nhập hai lớp vẫn hiện trong danh sách, còn nội dung dòng thì đòi hai lớp.
- **Hủy hộ:** người khác cùng quyền tạo hủy được lô bỏ dở; ghi chính thức vẫn chỉ người đã tải tệp lên.
- `GET /api/import-batches/{id}/issues` trả từng lỗi (dòng, cột, giá trị trong tệp, câu giải thích) có phân trang, cùng nội dung với tệp CSV. `MEP-PLT-IMPORT-DUPLICATE-FILE` mang mã lô cũ ở `errors[]` (`existingBatchId`) để giao diện mở đúng lô đó.
- Trần lô chưa ghi vẫn tính chung cả doanh nghiệp, nên người gặp `MEP-PLT-IMPORT-TOO-MANY-OPEN` có thể không thấy lô của bộ phận khác; câu lỗi nói rõ điều này.
