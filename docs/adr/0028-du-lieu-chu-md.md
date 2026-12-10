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
