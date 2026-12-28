# ADR 0028: Dữ liệu chủ `md`: duyệt khách hàng và nhà cung cấp, bảng thêm, cây tổ chức, kiểm đơn vị khi giao vai trò

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-10
- **Liên quan:** [mục 3](../spec/03-du-lieu-chu.md), [mục 5](../spec/05-phan-he.md), [mục 10](../spec/10-phan-quyen.md), [mục 11](../spec/11-so-du-dau-ky.md), [ADR 0008](0008-tach-bang-khach-hang-nha-cung-cap.md), [ADR 0017](0017-co-che-nghiep-vu-dung-chung.md), [ADR 0020](0020-nguoi-dung-vai-tro-quyen-va-pham-vi-du-lieu.md)

## Bối cảnh

GĐ 0 phải có dữ liệu chủ của schema `md`: tổ chức, khách hàng, nhà cung cấp, liên kết bù trừ, mặt hàng, đơn vị tính, kho, vị trí. Cài đặt gặp ba chỗ đặc tả chưa chốt hoặc chưa khớp nhau:

- Mục 3 nói dữ liệu chủ "có quy trình duyệt khi tạo mới" nhưng chỉ mô tả cụ thể việc duyệt ở liên kết bù trừ.
- Mục 5 liệt kê tám bảng `md`, không có bảng đơn vị tính (mặt hàng và quy đổi phải trỏ tới thứ gì đó) và không có bảng tài khoản ngân hàng, trong khi mục 3 nói khách hàng và nhà cung cấp đều có tài khoản ngân hàng và mục 10.1 đòi quyền nhạy cảm riêng `masterdata.supplier-bank-account:update`.
- [ADR 0020](0020-nguoi-dung-vai-tro-quyen-va-pham-vi-du-lieu.md) ghi giới hạn: lúc giao vai trò chưa kiểm `org_unit_id` có thật, vì `platform` không được phụ thuộc `masterdata`.

## Quyết định

**1. Duyệt chỉ ở nơi gian lận có đường vào tiền.**

- Khách hàng và nhà cung cấp tạo mới ở `DRAFT`, người **khác người tạo** duyệt (`masterdata.customer:approve`, `masterdata.supplier:approve`) thì thành `ACTIVE`; chưa `ACTIVE` thì không dùng được ở chứng từ. Chặn cứng tự duyệt, không có ngoại lệ của Giám đốc (khác chứng từ: đây là danh mục, không phải quyết định giá trị). Không dùng khung `DocumentEntity` (nó dành cho chứng từ có số, hạn lưu trữ, ghi sổ); trạng thái là cột `status` (`DRAFT`, `ACTIVE`, `INACTIVE`) và việc kiểm người duyệt nằm ở service.
- Liên kết bù trừ có duyệt đúng như mục 3: `PENDING` → `ACTIVE` bởi người giữ `masterdata.customer-supplier-link:approve`, khác người đề nghị.
- Tổ chức, đơn vị tính, kho, vị trí, mặt hàng tạo và sửa thẳng (`ACTIVE`/`INACTIVE`), chỉ ghi nhật ký `@AuditTrail`. Danh mục này sai thì sửa được và không có tiền đi theo trực tiếp; thêm vòng duyệt chỉ làm chậm việc nhập danh mục đầu kỳ (mục 11).
- Không xóa cứng dữ liệu chủ: ngừng dùng là `INACTIVE` (mục 12). Bản ghi `INACTIVE` vẫn đọc được và chứng từ cũ vẫn trỏ tới nó; chứng từ mới không chọn được.

**2. Thêm ba bảng ngoài mục 5:** `md.uom`, `md.supplier_bank_account`, `md.customer_bank_account`. Hai bảng ngân hàng tách theo tinh thần ADR 0008: sửa tài khoản nhà cung cấp đòi quyền nhạy cảm riêng và có `updated_at` làm mốc cho quy tắc "đổi trong 7 ngày thì thanh toán phải duyệt thêm một cấp" (mục 10.3, GĐ 1). Sửa mục 5 (md và docx) và `docs/thuat-ngu.md` cho khớp.

**3. Cây tổ chức `md.org_unit`.** Một bảng có `parent_id` (khóa ngoại ghép `(tenant_id, parent_id)` trong cùng schema). Loại: `LEGAL_ENTITY` (gốc, không cha), `BRANCH`, `FACTORY`, `WORKSHOP`, `DEPARTMENT`, `COST_CENTER`; mỗi loại chỉ nằm dưới một số loại cha nhất định (service kiểm). Không có chu trình; mọi thay đổi cấu trúc cây lấy khóa advisory theo tenant. Mã đơn vị duy nhất trong tenant và không đổi sau khi tạo (chứng từ và nhập danh mục tham chiếu theo mã).

**4. Kho thuộc một đơn vị tổ chức** (`warehouse.org_unit_id`). Phạm vi "thủ kho A chỉ thấy kho A" của chứng từ kho (GĐ 2) tính theo đơn vị: lần giao vai trò ở một đơn vị phủ cả các đơn vị con của nó. Muốn thu hẹp tới từng kho thì doanh nghiệp tạo một đơn vị (`DEPARTMENT`) cho kho đó. Danh mục (xem kho, vị trí, mặt hàng…) đọc được với quyền `:read`, không lọc theo phạm vi đơn vị; phạm vi chỉ lọc chứng từ và số liệu nhạy cảm.

**5. Kiểm đơn vị khi giao vai trò: đảo phụ thuộc.** `platform.kernel` khai interface `OrgUnitDirectory` (`existsActive(orgUnitId)`, dưới `TenantContext`), `masterdata` cài đặt; `AccessService.assignRole` gọi nó và từ chối `MEP-PLT-ORG-UNIT-NOT-FOUND` (422) khi đơn vị không có trong tenant hoặc đã `INACTIVE`. `platform` vẫn không phụ thuộc `masterdata` (Spring nối bean lúc chạy, không có import).

**6. Nhóm hạch toán của mặt hàng** là một giá trị của tập cố định trong code (`RAW_MATERIAL`, `SEMI_FINISHED`, `FINISHED_GOODS`, `MERCHANDISE`, `TOOLS`, `SERVICE`), có `check` ở cột; mặc định suy từ loại mặt hàng và sửa được. `masterdata` chỉ lưu nhãn; việc nhóm nào ra tài khoản nào (152/153/155/156) là của `acc.posting_rule` ở GĐ 1, nên `md` không phụ thuộc `accounting` và đổi cách hạch toán không phải sửa dữ liệu chủ.

**7. Quyền.** `masterdata.<chức năng>:read|create|update` cho từng bảng; thêm `:approve` ở `customer`, `supplier`, `customer-supplier-link`; `masterdata.supplier-bank-account:update` đã có trong danh mục (nhạy cảm), thêm `:read` cùng cờ nhạy cảm (số tài khoản là dữ liệu cần che). Vai trò mẫu nhận quyền theo mục 10.2 ở từng lát cài đặt.

## Hệ quả

- Khách hàng, nhà cung cấp ở `DRAFT` không dùng được cho chứng từ: module bán, mua kiểm `ACTIVE` qua `MasterDataApi` (GĐ 2).
- Doanh nghiệp một người (không có người thứ hai để duyệt) không duyệt được khách hàng, nhà cung cấp: phải có ít nhất hai người dùng, hoặc người thứ hai là Giám đốc. Chấp nhận có chủ ý; ngoại lệ tách nhiệm không áp cho danh mục.
- Nhập danh mục hàng loạt ở `plt.import_batch` (mục 11) ghi khách hàng, nhà cung cấp ở `DRAFT`, cần duyệt cả lô.
- Test của `platform` giao vai trò theo đơn vị phải tạo đơn vị thật trước.
- **Khóa dòng thay cho "kiểm rồi ghi" giữa các bảng (review 2026-12-10):** khóa advisory theo bảng không chặn được hai bảng kiểm nhau (đơn vị với kho, kho với vị trí), nên bên cha khóa dòng `FOR UPDATE` trước khi đếm con (`OrgUnitRepository.findForUpdate`, `WarehouseRepository.findForUpdate`) và bên con khóa dòng cha `FOR SHARE` tới hết transaction khi đặt mình vào (`OrgUnitDirectory.existsActive`, `WarehouseRepository.findForShare`). Cùng lý do, vị trí đang dùng phải thuộc kho đang dùng cả khi bật lại một khu.
- **Mã không phân biệt hoa thường:** chỉ mục duy nhất theo `lower(code)` ở cả bốn bảng; vị trí cha cùng kho do khóa ngoại ghép `(tenant_id, warehouse_id, parent_id)` bảo đảm ở database.
- **Quyền ghi vị trí của Thủ kho không lọc theo phạm vi đơn vị:** danh mục chỉ lọc ở chứng từ (mục 4). Thủ kho kho A hiện sửa được vị trí của kho B; chưa có tồn nên chưa gây hại. Chốt ở GĐ 2, khi vị trí có tồn: hoặc chỉ Quản trị doanh nghiệp ghi vị trí, hoặc lọc ghi theo đơn vị của kho.
- **Vai trò đã giao ở một đơn vị rồi đơn vị ngừng dùng:** `plt.user_role` giữ nguyên (masterdata không đọc được `plt`); người giữ vẫn có quyền ở đơn vị đó và các đơn vị con. Chưa chặn ngừng dùng đơn vị có người đang giữ vai trò; nếu cần thì `platform` khai thêm một interface ở `kernel` cho `masterdata` hỏi.
- Quyền `masterdata.*` thêm ở migration của schema `plt` (`V202612101410`), không trong thư mục `md`: `plt.permission` thuộc `plt` ("chỉ chạm schema của thư mục mình").
- Xem lại khi có tenant cần phạm vi theo từng kho mà không muốn tạo đơn vị riêng, hoặc khi cây tổ chức lớn đến mức phủ phạm vi phải tính bằng bảng đóng (closure) (ADR 0020).

## Cập nhật 2026-12-10 (lát 2: khách hàng và nhà cung cấp)

Cài đặt phần duyệt của quyết định 1, ở `vn.mep.masterdata.internal.partner` (migration `V202612101500`, quyền ở `V202612101510` của `plt`).

- **Vòng đời dùng chung ở một lớp.** `Partner` (`@MappedSuperclass`) giữ mã, tên, mã số thuế, địa chỉ, điều khoản thanh toán và ba chuyển trạng thái `approve`, `deactivate`, `reactivate`; `Customer` thêm hạn mức công nợ (VND scale 0), `Supplier` thêm đánh giá 1–5. Hai bảng vẫn riêng (ADR 0008). `PUT` chỉ sửa dữ liệu, không đổi trạng thái; đổi trạng thái là `POST /{id}/approve|deactivate|reactivate`, cả ba bắt buộc `If-Match` (người duyệt duyệt đúng bản mình đã xem), khóa dòng `FOR UPDATE` trước khi kiểm trạng thái. `GET ?status=DRAFT` là hàng chờ duyệt.
- **Người duyệt khác người tạo và khác mọi người đã sửa khi còn nháp** (`created_by`, `updated_by` và cột `draft_editors`): chặn người thứ hai sửa bản nháp rồi tự duyệt, kể cả khi người tạo sửa thêm một lần sau đó (review 2026-12-10: chỉ so với người sửa cuối thì kịch bản X tạo, Y sửa, X sửa lại, Y duyệt lọt qua). Cùng tinh thần mức `FULL` của ADR 0022; ràng buộc `*_approver_not_editor_ck` giữ phần của database. `MEP-MD-SELF-APPROVAL` (403), không có ngoại lệ của Giám đốc. Database giữ thêm phần của nó: `approved_by <> created_by` và `status = 'DRAFT'` khi và chỉ khi chưa có người duyệt.
- **Dùng lại không duyệt lại.** `INACTIVE` → `ACTIVE` giữ nguyên `approved_by`; bản ghi `DRAFT` không ngừng dùng được (`MEP-MD-INVALID-STATE`, 409), vì chưa từng dùng.
- **Mã số thuế duy nhất trong tenant, theo từng bảng** (chỉ mục duy nhất một phần, đã bỏ khoảng trắng): chặn tạo trùng khách hàng; khách hàng và nhà cung cấp cùng mã số thuế vẫn hợp lệ (một công ty vừa mua vừa bán), và là cơ sở gợi ý liên kết bù trừ ở lát sau. `MEP-MD-TAX-CODE-TAKEN` (409).
- **Quyền và vai trò mẫu:** `masterdata.customer|supplier:read|create|update|approve`. Nhân viên bán hàng tạo và sửa khách hàng; Trưởng phòng kinh doanh duyệt khách hàng; Nhân viên mua hàng tạo và sửa nhà cung cấp; Kế toán trưởng và Giám đốc duyệt cả hai (chưa có vai trò mẫu trưởng phòng mua, nên Kế toán trưởng là người duyệt nhà cung cấp, khác người lập theo mục 10.3); Kế toán viên chỉ đọc.
- **Chưa làm (có chủ ý):** bảng giá của khách hàng (làm cùng bảng giá, GĐ 2); kiểm công nợ mở hoặc đơn đang xử lý khi ngừng dùng (GĐ 2); liên hệ (người, điện thoại, email); tài khoản ngân hàng và liên kết bù trừ (lát kế tiếp).
- **Điểm cần chốt trước GĐ 2:** sửa hạn mức công nợ của khách hàng đã `ACTIVE` hiện chỉ cần `masterdata.customer:update`, không duyệt lại, trong khi hạn mức là con số bán hàng dùng để cho nợ. Nhật ký thay đổi (`@AuditTrail`) ghi lại ai đổi từ bao nhiêu sang bao nhiêu nhưng không chặn. Hướng: tách `masterdata.customer-credit-limit:update` thành quyền riêng (có thể nhạy cảm) hoặc đưa mọi đổi hạn mức qua luồng duyệt, khi module bán hàng bắt đầu đọc hạn mức.

**Bổ sung sau review (2026-12-10):**

- **Báo giao diện:** mọi hàm ghi của khách hàng và nhà cung cấp gọi `PlatformApi.notifyChange("md.customer" | "md.supplier", id)` cùng transaction, để hàng chờ duyệt (`?status=DRAFT`) cập nhật qua polling (ADR 0007, 0017). Lát 1 (tổ chức, đơn vị tính, kho, vị trí) chưa gọi: làm ở lần dọn tiếp theo của `md`.
- **Khoảng giá trị kiểm ở service**, không chỉ ở DTO (`PartnerFields`): điều khoản thanh toán 0–365 và đánh giá 1–5, vì nhập danh mục hàng loạt gọi thẳng service và cột `smallint` cắt im lặng số quá lớn.
- **View trả `createdBy` và `updatedBy`** để giao diện ẩn nút duyệt với người đã tạo hoặc sửa.
- **Điểm mở, chờ người dùng chốt:** (1) bản nháp lập sai không có đường hủy (`deactivate` từ chối `DRAFT`, `mep_app` không xóa): mã nhập nhầm chiếm chỗ và nằm mãi trong hàng chờ; hướng: cho `DRAFT → INACTIVE` không cần duyệt (hủy hoặc từ chối) và nới `*_approval_ck`. (2) Bản ghi đã `ACTIVE` sửa được mọi trường, kể cả tên và mã số thuế (danh tính), không duyệt lại, mở rộng của điểm hạn mức công nợ ở trên; đặc tả mục 3 chỉ nói "duyệt khi tạo mới". (3) `DefaultRoleProvisioner` không cập nhật vai trò đã tạo, nên quyền `customer:update` cấp cho Nhân viên bán hàng hôm nay ở lại mọi tenant đã khởi tạo kể cả khi sau này tách quyền hạn mức: nên chốt tách quyền trước khi có tenant thật.

## Cập nhật 2026-12-10 (lát 2b: chốt ba điểm mở của lát 2)

Người dùng chốt ba điểm mở ở mục "Bổ sung sau review" của lát 2 (migration `V202612101600` ở `md`, `V202612101610` ở `plt`):

- **Hủy bản nháp.** Bản nháp lập sai (hoặc người duyệt không đồng ý) được hủy: `POST /{id}/cancel`, quyền `masterdata.customer|supplier:cancel`, `DRAFT` sang `CANCELLED` (cuối đường: không duyệt, sửa, ngừng dùng, dùng lại hay hủy lần hai). Bản đã duyệt không hủy được, chỉ ngừng dùng. Bản đã hủy **nhả mã và mã số thuế**: hai chỉ mục duy nhất bỏ qua `status = 'CANCELLED'`, nên lập lại đúng bản ghi với cùng mã được. `CANCELLED` giống `DRAFT` ở chỗ chưa từng có người duyệt: ràng buộc `*_approval_ck` đổi thành "có dấu duyệt khi và chỉ khi `ACTIVE` hoặc `INACTIVE`". Không xóa cứng: bản đã hủy vẫn đọc được, `@AuditTrail` ghi ai hủy; `GET ?status=CANCELLED`.
- **Tên và mã số thuế khóa sau khi duyệt.** Chỉ bản `DRAFT` đổi được hai trường này; từ `ACTIVE` trở đi (kể cả `INACTIVE`) đổi tên hoặc mã số thuế là `409 MEP-MD-FIELD-LOCKED` (đổi hai trường này là thành một công ty khác: ngừng dùng bản cũ và lập bản mới). Vì không sửa được nên **không cần duyệt lại**. Địa chỉ, điều khoản thanh toán (và đánh giá nhà cung cấp) vẫn sửa được ở mọi trạng thái, không đưa về chờ duyệt. Kiểm khóa chạy trước kiểm trùng mã số thuế để lỗi đúng nguyên nhân.
- **Hạn mức công nợ là chức năng riêng.** Quyền `masterdata.customer-credit-limit:update` (không nhạy cảm), endpoint `PUT /api/customers/{id}/credit-limit` (`If-Match`, thân `{"creditLimit": "…"}`); `POST` và `PUT` khách hàng thường **không còn nhận** `creditLimit` (field lạ là 400), tạo mới thì hạn mức là 0. Đặt được khi khách hàng còn `DRAFT` hoặc `ACTIVE`, không duyệt lại (người giữ quyền này vốn là người có thẩm quyền về hạn mức); `INACTIVE` và `CANCELLED` là `MEP-MD-INVALID-STATE`. Nhật ký thay đổi ghi ai đổi từ bao nhiêu sang bao nhiêu. Vai trò mẫu: Trưởng phòng kinh doanh, Kế toán trưởng, Giám đốc. Cách hiểu này là của người triển khai (yêu cầu nói "không sửa hạn mức" và "tách quyền hạn mức"): hạn mức không sửa qua `PUT` thường, chỉ qua quyền riêng; nếu muốn khóa hẳn sau khi duyệt thì chỉ cần cho endpoint từ chối `ACTIVE`.
- **Vai trò đã tạo:** `DefaultRoleProvisioner` vẫn không cập nhật vai trò đã có, nên ba quyền mới chỉ vào tenant khởi tạo sau lát này; tenant cũ do Quản trị doanh nghiệp giao tay. Chưa có tenant thật nên chấp nhận.

## Cập nhật 2026-12-10 (phạm vi đơn vị của việc ghi vị trí)

Thủ kho không ghi vị trí của kho khác. Quyền đã mang phạm vi (`PermissionGrant.orgUnitId`, `plt.user_role.org_unit_id`), nhưng trước đây `hasAuthority` bỏ qua nó. `OrgScope.requireWriteScope` (`masterdata.internal.org`) kiểm ở `LocationService.create` và `update`: quyền giao toàn tenant ghi mọi kho; quyền giao ở đơn vị X chỉ ghi kho có `org_unit_id` là X hoặc đơn vị con của X (đi từ đơn vị của kho lên gốc cây); ngoài phạm vi là `403 MEP-API-FORBIDDEN`. Kiểm ở service nên cả sửa theo id cũng bị chặn. Đọc vẫn không lọc theo phạm vi (như đã chốt ở lát 1). Không có người dùng đăng nhập (job của worker, client dịch vụ) thì không lọc.

Mức chi tiết là **đơn vị tổ chức chứa kho**, không phải từng kho: kho gắn vào một đơn vị (nhà máy, phân xưởng…) nên hai kho cùng một đơn vị là cùng phạm vi. Muốn tách đến từng kho thì cho mỗi kho một đơn vị riêng (ví dụ cấp `DEPARTMENT` dưới nhà máy) hoặc làm thêm bảng giao kho; chưa có yêu cầu nên giữ mức này. Chỉ làm cho vị trí; kho, khách hàng… chưa lọc theo phạm vi (quyền ghi kho vốn không nằm trong vai trò thủ kho).

## Cập nhật 2026-12-10 (lát 3: mặt hàng và quy đổi đơn vị tính)

Migration `V202612101700` (md) và `V202612101710` (plt, sáu quyền); gói `masterdata.internal.item`; `/api/items`, `/api/items/{id}/uom-conversions`.

- **Mặt hàng `md.item`** tạo và sửa thẳng (không duyệt, như đã chốt ở mục 2), `@AuditTrail`, `notifyChange("md.item")`, không xóa. Loại (`ItemType`: NVL, bán thành phẩm, sản phẩm, hàng hóa, CCDC, dịch vụ), **nhóm hạch toán** (`AccountingGroup`, nhãn; mặc định suy từ loại, chọn lúc tạo hoặc sửa sau), đơn vị tính cơ sở, cách theo dõi (`NONE`/`LOT`/`SERIAL`), có hạn dùng và số ngày hạn dùng mặc định.
- **Không đổi sau khi tạo** (người dùng đã xác nhận 2026-12-10): mã, loại, đơn vị cơ sở, cách theo dõi và "có hạn dùng". Đổi các trường này khi đã có tồn kho hay chứng từ làm sai số liệu cũ; sai thì ngừng dùng và lập mặt hàng mới. Sửa được: tên, nhóm hạch toán, số ngày hạn dùng, trạng thái. Field đó trong thân `PUT` là 400.
- **Ràng buộc** (ở service và `check` của database): dịch vụ không theo dõi lô/seri và không hạn dùng; có hạn dùng thì phải theo dõi theo lô; số ngày hạn dùng chỉ khi có hạn dùng (`MEP-MD-ITEM-INVALID`, 422).
- **Đơn vị tính:** mặt hàng và quy đổi chọn đơn vị đang dùng, giữ `FOR SHARE` trên dòng đơn vị tới hết transaction; `UomService.update` khóa dòng `FOR UPDATE` rồi mới đếm, nên ngừng dùng đơn vị còn mặt hàng hoặc quy đổi đang dùng là `409 MEP-MD-IN-USE` mà không lọt race. Bật lại mặt hàng thì đơn vị cơ sở phải còn dùng được.
- **Quy đổi `md.uom_conversion`:** 1 đơn vị quy đổi = `factor` đơn vị cơ sở (`numeric(19,6)`, dương, tối đa 13 chữ số nguyên và 6 chữ số lẻ; JSON dạng chuỗi; không phải số lượng nên không theo scale 4). Đơn vị quy đổi khác đơn vị cơ sở; mỗi cặp (mặt hàng, đơn vị) tối đa một dòng **đang dùng** (chỉ mục duy nhất một phần). **Hệ số không sửa**: đổi hệ số là ngừng dùng dòng cũ và thêm dòng mới, nên lịch sử quy đổi còn nguyên; `PUT` chỉ đổi trạng thái (`If-Match`). Mã lỗi `MEP-MD-CONVERSION-INVALID` (422); trùng dòng đang dùng là `MEP-MD-CODE-TAKEN`.
- **Nhóm hạch toán và loại:** nhóm `SERVICE` chỉ dành cho loại `SERVICE` và ngược lại (`check` `item_service_group_ck` và `422 MEP-MD-ITEM-INVALID`), để hàng tồn kho không bị ghi nhầm vào tài khoản dịch vụ. **Điểm mở cho GĐ 1–2:** đổi nhóm của mặt hàng đã có tồn kho thì số dư nằm ở tài khoản cũ nhưng lần xuất sau ghi tài khoản mới; cần bút toán chuyển hoặc chặn đổi khi đã có tồn, có thể kèm quyền riêng như hạn mức công nợ. Hiện ai giữ `masterdata.item:update` cũng đổi được nhóm, vì chưa có tồn kho.
- **Quyền:** `masterdata.item:read|create|update`, `masterdata.uom-conversion:read|create|update` (không nhạy cảm). Vai trò mẫu: Quản trị doanh nghiệp đủ quyền (đặc tả mục 3 ghi "Kho" làm chủ mặt hàng, nhưng vai trò Thủ kho mẫu chỉ đọc vì không sửa được đơn giá hay tồn; người dùng cho thủ kho thêm quyền nếu muốn); Nhân viên bán hàng, Nhân viên mua hàng, Thủ kho, Quản đốc, Kế toán viên và Kế toán trưởng chỉ đọc. Giá vốn, giá mua của mặt hàng không nằm ở đây (thuộc `inventory`/`purchasing`).
- **Còn lại của mục "Dữ liệu chủ":** hai bảng tài khoản ngân hàng và `customer_supplier_link`; `notifyChange` cho lát 1 (đơn vị tổ chức, đơn vị tính, kho, vị trí).

## Cập nhật 2026-12-15 (liên kết bù trừ khách hàng – nhà cung cấp)

Việc chuyển từ GĐ 0 sang việc 3 của GĐ 1 (công nợ mở và bù trừ ACC-NET, [ADR 0008](0008-tach-bang-khach-hang-nha-cung-cap.md)). Migration `V202612151000` (md) và `V202612151010` (plt, năm quyền); gói `masterdata.internal.partner`; `/api/customer-supplier-links`.

- **Làm rõ mục 3** (không đổi ý của đặc tả): ngoài ba trạng thái chờ duyệt, hiệu lực, ngừng có thêm `CANCELLED` cho đề nghị lập sai hay không được duyệt (như khách hàng, nhà cung cấp); "hai ràng buộc `UNIQUE`" cài bằng hai chỉ mục duy nhất **một phần** trên liên kết `PENDING`/`ACTIVE`, để liên kết đã ngừng hay đã hủy vẫn giữ làm lịch sử (không xóa cứng, mục 12) mà một bên vẫn nối lại được.
- **Bảng `md.customer_supplier_link`** theo mục 3 (`customer_id`, `supplier_id`, `tax_code`, `status`, `approved_by`, `effective_from`), thêm `note` (ghi chú của người đề nghị, ví dụ số biên bản thỏa thuận). Khóa ngoại ghép về `md.customer` và `md.supplier` (cùng schema). `@AuditTrail`, `notifyChange("md.customer_supplier_link")`, không xóa.
- **Chỉ nối hai mặt của cùng một công ty:** khách hàng và nhà cung cấp đang dùng (`ACTIVE`) và cùng **mã số thuế gốc** (10 chữ số đầu, nên chi nhánh `0101234567-001` nối được với trụ sở `0101234567`); thiếu mã số thuế hay khác gốc là `422 MEP-MD-LINK-TAX-CODE-MISMATCH`, bên chưa duyệt hay đã ngừng là `422 MEP-MD-REFERENCE-INACTIVE`. Lý do: bù trừ giữa hai pháp nhân khác nhau cần thỏa thuận ba bên, không phải việc của liên kết này. Cột `tax_code` lưu mã gốc chung.
- **Vòng đời** `PENDING → ACTIVE → INACTIVE`, hoặc `PENDING → CANCELLED`. Người duyệt (`masterdata.customer-supplier-link:approve`) khác người đề nghị (`MEP-MD-SELF-APPROVAL`; `check` ở database); lúc duyệt kiểm lại hai bên còn đang dùng và cùng mã số thuế gốc. `INACTIVE` là cuối đường: nối lại là đề nghị mới và duyệt lại (không có `reactivate`, khác khách hàng và nhà cung cấp), vì quyết định bù trừ phải có người duyệt mỗi lần. Khách hàng, nhà cung cấp, mã số thuế và ngày hiệu lực không sửa được: lập sai thì hủy hoặc ngừng rồi lập lại.
- **Mỗi bên tối đa một liên kết mở** (`PENDING` hoặc `ACTIVE`): hai chỉ mục duy nhất một phần, và service kiểm trước dưới khóa advisory `md.customer_supplier_link` (`409 MEP-MD-LINK-EXISTS`). Đề nghị và duyệt khóa dòng khách hàng, nhà cung cấp (`FOR UPDATE`), nên không ai ngừng dùng chúng giữa chừng.
- **Gợi ý** `GET /api/customer-supplier-links/suggestions`: cặp khách hàng – nhà cung cấp đang dùng, cùng mã số thuế gốc, chưa bên nào có liên kết mở; thứ tự cố định theo mã số thuế rồi mã. Gợi ý không tự tạo liên kết (mục 3: "kế toán duyệt mới có hiệu lực").
- **`effective_from`**: chứng từ bù trừ (ACC-NET, việc 3 lát 3) chỉ lập được cho ngày từ đây trở đi.
- **Quyền:** `masterdata.customer-supplier-link:read|create|approve|update|cancel` (không nhạy cảm). Vai trò mẫu: Kế toán viên `read`, `create`, `cancel`; Kế toán trưởng `read`, `approve`, `update` (ngừng), `cancel`. Tenant đã có phải giao tay (`DefaultRoleProvisioner` không cập nhật vai trò đã tạo).
- **Ngừng dùng khách hàng hay nhà cung cấp** không tự ngừng liên kết; chứng từ bù trừ kiểm lại cả liên kết lẫn hai bên.

## Cập nhật 2026-12-26 (sửa thông tin đối tác đã duyệt)

Tên và mã số thuế của khách hàng, nhà cung cấp đã duyệt đổi được bằng đề nghị có người khác duyệt và đăng nhập hai lớp ([ADR 0069](0069-huy-thay-the-hoa-don-ban-va-tra-tien-khach.md)). Sửa thẳng vẫn bị chặn. Còn liên kết bù trừ mở thì không đổi được 10 số đầu của mã số thuế.

## Cập nhật 2026-12-28 (địa chỉ, điện thoại của pháp nhân và chi nhánh)

Migration `V202701281000` (md); thiết kế [C1 lát 2](../phases/giao-dien/thiet-ke-c1-lat-2.md), TK-231 và TK-232.

- `md.org_unit` thêm `address` (tối đa 500 ký tự) và `phone` (tối đa 50), không bắt buộc. Chỉ pháp nhân và chi nhánh khai được (`400 MEP-API-VALIDATION`, và `check` của database); đơn vị khác không in trên sổ hay chứng từ.
- Hóa đơn điện tử gửi địa chỉ của **pháp nhân**, kể cả khi chi nhánh lập hóa đơn, vì mã số thuế gửi đi là của pháp nhân **[CM]**: đối chiếu khi chi nhánh có mã số thuế riêng.
- Sổ kế toán lập cho cả doanh nghiệp nên in địa chỉ khi có **đúng một** pháp nhân đang hoạt động (`MasterDataApi.onlyLegalEntity`). Chưa khai, hoặc có nhiều pháp nhân, thì giữ dòng chấm để điền tay.
