# ADR 0027: Tham số pháp lý `plt.legal_param`: chỉ bên vận hành ghi, tra theo ngày nghiệp vụ

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-10
- **Liên quan:** [ADR 0006](0006-tham-so-phap-ly-co-ngay-hieu-luc.md), [ADR 0016](0016-ham-security-definer-da-tenant.md), [ADR 0020](0020-nguoi-dung-vai-tro-quyen-va-pham-vi-du-lieu.md), [ADR 0021](0021-so-tenant-plt-tenant.md), [ADR 0023](0023-bat-buoc-mfa-theo-quyen.md), [mục 8](../spec/08-nhan-su-luong.md), [mục 10.1](../spec/10-phan-quyen.md), [mục 14](../spec/14-phap-ly.md)

## Bối cảnh

[ADR 0006](0006-tham-so-phap-ly-co-ngay-hieu-luc.md) chốt lưu tham số pháp lý ở `plt.legal_param`, đổi luật là thêm dòng, tra theo ngày nghiệp vụ. Khi cài đặt phải chốt thêm những điều ADR 0006 chưa nói:

- **Bảng dùng chung mọi tenant** (luật là của nhà nước), nhưng danh mục quyền ([ADR 0020](0020-nguoi-dung-vai-tro-quyen-va-pham-vi-du-lieu.md)) đã có `platform.legal-param:update` (nhạy cảm) để vai trò của tenant giữ. Một vai trò của doanh nghiệp A giữ quyền đó sẽ đổi được thuế suất và tỷ lệ bảo hiểm của **mọi** doanh nghiệp khác: cùng loại lỗ hổng mà [ADR 0021](0021-so-tenant-plt-tenant.md) đã chặn cho việc tạo tenant.
- "Đổi luật thì thêm dòng, không sửa dòng cũ" mâu thuẫn với `effective_to` nếu thêm dòng mới phải đóng hạn dòng cũ (một `update`).
- Một dòng nhập sai (gõ nhầm 10,5 thành 105) không được phép nằm vĩnh viễn trong bảng không sửa được.
- Biểu thuế TNCN có năm bậc, mỗi bậc hai số; đơn vị của giá trị (phần trăm, đồng, số lần) phải rõ để khỏi trộn.

## Quyết định

**1. Chỉ bên vận hành SaaS ghi.** Người dùng của tenant chỉ đọc (`platform.legal-param:read`). Thêm dòng qua `POST /api/operator/legal-params` cho client dịch vụ có `operator.legal-param:create` (khai ở `mep.security.service-clients`, ngoài `plt.permission`, như `operator.tenant:*` ở ADR 0021), và thân `LegalParamService.add` còn đòi principal là `ServiceClient` (`Operators.requireOperator()`, dùng chung với `TenantOperatorService`). Quyền `platform.legal-param:update` **bị gỡ khỏi danh mục** (migration xóa cả dòng giao quyền đó nếu vai trò nào đã giữ); `PermissionCatalogIT` ghim lại.

**2. Ghi qua hàm `SECURITY DEFINER`, không ghi trực tiếp.** `mep_app` chỉ có `select`. Hàm `plt.add_legal_param` (chủ `mep_cross_tenant`, ADR 0016) từ chối khi `app.tenant_id` đã đặt: một request của người dùng tenant, dù bị chiếm, không ghi được.

**3. Bảng chỉ thêm dòng, kể cả với chủ bảng.** Trigger `plt.append_only()` (`MEP03`) chặn sửa, xóa, `truncate`. `effective_to` chỉ dùng khi luật **hết hiệu lực mà không có mức thay thế**, không phải để đóng dòng cũ.

**4. Quy tắc tra.** Trong các dòng của cùng (khóa, vùng) có `effective_from` không quá ngày tra, chọn `effective_from` lớn nhất, hòa thì `seq` lớn nhất (cột identity); dòng đó dùng được nếu chưa quá `effective_to`. Chọn dòng mới nhất **trước** rồi mới xét hạn: nếu lọc hạn trước, dòng cũ chưa có hạn sẽ "sống lại" sau khi dòng thay nó hết hạn. Không có dòng thì ném `MEP-PLT-LEGAL-PARAM-NOT-FOUND` (422), không trả mặc định: tính thuế hay lương bằng con số đoán là sai thầm lặng.

**5. Sửa dòng nhập sai là thêm dòng cùng (khóa, vùng, `effective_from`)**; dòng ghi sau (`seq` lớn hơn) thay dòng ghi trước. Cả hai còn ở lịch sử (`GET /api/legal-params/history`) kèm người thêm và lúc thêm. Hệ quả: tra lại một kỳ đã qua có thể ra số khác sau khi sửa; chứng từ cần ra đúng số cũ (phiếu lương) lưu bản chụp giá trị đã dùng, như ADR 0006 đã nêu.

**6. Kiểu dữ liệu.** `value numeric(19,6)` không âm, kèm `unit`: `PERCENT` (8 nghĩa là 8%, đưa thẳng vào `Amounts.vndPercentOf`), `VND`, `MULTIPLE` (số lần), từ đợt bổ sung lát 5 thêm `YEARS` (số năm), từ GĐ 4 thêm `HOURS` (giờ) và `DAYS` (ngày). Một khóa giữ một đơn vị qua mọi dòng (dịch vụ kiểm, `MEP-PLT-LEGAL-PARAM-UNIT-MISMATCH` 409). `region` (I–IV cho lương tối thiểu) rỗng nghĩa là không phân vùng; vùng rỗng và vùng vắng là một. Biểu thuế là các khóa `pit.bracket.<N>.floor` và `pit.bracket.<N>.rate`: bậc N áp cho phần thu nhập tính thuế vượt `floor` của bậc N. `source_doc` bắt buộc.

**7. API cho module khác:** `PlatformApi.legalParam(khóa, vùng, ngày nghiệp vụ)` trả `LegalParamValue` (giá trị, đơn vị, hiệu lực, căn cứ), không kiểm quyền (luật công khai, người gọi là code của lõi), chạy trong hay ngoài transaction. Không có cache: một lần tra là một truy vấn có index; thêm cache ngắn khi tính lương hàng loạt cho thấy cần.

**8. Dữ liệu nạp sẵn** theo bảng mục 8 (30 dòng, hiệu lực từ 2026-01-01; hệ số tăng ca từ 2021-01-01, ngày Bộ luật Lao động 2019 có hiệu lực), nạp bằng migration với `actor = 'migration'`. Khóa: `si.pension_survivor.{employee,employer}`, `si.sickness_maternity.employer`, `si.work_accident.{employer,employer_reduced}`, `hi.{employee,employer}`, `ui.{employee,employer}`, `union_fee.employer`, `si.wage_cap.multiple`, `min_wage.monthly` (vùng I–IV), `pit.deduction.{self,dependent}`, `pit.bracket.{1..5}.{floor,rate}`, `overtime.{weekday,weekly_rest,holiday}`. Test `LegalParamIT.specExampleOfTwentyMillionIsReproducedFromTheStoredParameters` tái hiện ví dụ lương 20 triệu của mục 8 hoàn toàn từ các dòng này.

Phương án đã loại:

- **Giữ `platform.legal-param:update` cho tenant** (đúng chữ của mục 10.1): một tài khoản quản trị bị chiếm hoặc nhầm tay ở một doanh nghiệp làm sai thuế và lương của tất cả.
- **Bản ghi đè theo tenant** (bảng chung do bên vận hành nạp cộng bản đè có RLS): luật là của nhà nước, không phải của doanh nghiệp; tra cứu phức tạp hơn và lệch ADR 0006.
- **Đóng hạn dòng cũ bằng `update effective_to`:** phá tính chỉ-thêm-dòng; thay bằng quy tắc "dòng có ngày hiệu lực mới nhất thắng".
- **Khóa duy nhất `(khóa, vùng, effective_from)`:** gõ nhầm một dòng là không sửa được; thay bằng dòng ghi sau thắng.

## Hệ quả

- Tenant không tự cập nhật được khi luật đổi: bên vận hành (`mep-ops`) phải thêm dòng trước ngày hiệu lực. Chưa có giao diện vận hành, chỉ API.
- Đặc tả mục 10.1 còn nói "sửa tham số pháp lý" là quyền nhạy cảm của vai trò: cần sửa thành "chỉ bên vận hành thêm dòng" ở cả Markdown và docx (việc chờ người dùng duyệt đoạn sửa, theo quy ước sửa docx). [ADR 0023](0023-bat-buoc-mfa-theo-quyen.md) bỏ dòng "Sửa tham số pháp lý" khỏi bảng quyền đòi đăng nhập hai lớp, vì người thêm là client dịch vụ (không có đăng nhập tương tác).
- Chưa nạp (mục 8 không cho số, làm khi cần): **mức tham chiếu** để tính trần lương đóng bảo hiểm (mới có số lần, 20), và **thuế suất GTGT** (mục 3 nêu 0/5/8/10%, làm ở GĐ 1). Tính trần bảo hiểm ở GĐ 4 phải thêm mức tham chiếu trước, nếu không `legalParam` ném `MEP-PLT-LEGAL-PARAM-NOT-FOUND`.
- Gửi lại một lần thêm đã thành công thêm một dòng giống hệt (client dịch vụ không có `Idempotency-Key`, ADR 0014): vô hại với kết quả tra, chỉ dài lịch sử.
- Đối chiếu từng con số với văn bản gốc trước khi dùng thật vẫn là việc của người triển khai (mục 14); `source_doc` ghi căn cứ theo mục 8.
- Số liệu tra không đi qua `plt.audit_log` (không phải thực thể JPA); dấu vết là chính các dòng chỉ-thêm (`actor`, `created_at`).
- **Ngoại lệ một lần trong migration `V202612101100`:** để gỡ quyền `platform.legal-param:update` khỏi mọi vai trò đã giữ nó, migration cấp tạm `select, delete` trên `plt.role_permission` và `select` trên `plt.permission` cho `mep_cross_tenant`, `set role` sang role đó (bỏ qua RLS, vì `role_permission` có `tenant_id`), xóa các dòng giao quyền theo khóa của bảng quyền global, `reset role`, thu lại quyền đã cấp, rồi xóa dòng quyền. Cùng một khối, rollback thì trả lại tất cả. Đây không phải mẫu để chép: quy ước thường là role đó chỉ làm chủ hàm `SECURITY DEFINER`. Dòng giao quyền bị gỡ không để lại dấu vết ở `plt.audit_log` (SQL thuần); ở database test không có dòng nào bị xóa, nên nhánh có dữ liệu chưa được thử tự động.
- Hàm `plt.add_legal_param` là hàm ghi thứ hai (sau hàm ghi sổ tenant, ADR 0021) của `SECURITY DEFINER`; `docs/db/quy-uoc.md` và `rules/flyway-migrations.md` ghi nó là ngoại lệ. Kiểm đơn vị (`unitOf` rồi ghi) không khóa: hai lần thêm đồng thời với đơn vị khác nhau cho khóa mới có thể cùng lọt. Chấp nhận vì chỉ bên vận hành ghi, ít khi đồng thời.
- Giá trị `VND` phải là số nguyên (cả dịch vụ lẫn ràng buộc `legal_param_vnd_whole_ck`), theo quy ước tiền VND scale 0.
- Một khóa gõ nhầm không bao giờ biến khỏi `/api/legal-params`: bảng chỉ thêm dòng, không xóa được. Giảm thuế tạm thời (kiểu GTGT 8%) nhập là dòng mới có `effective_from` rồi dòng trả về mức cũ; `effective_to` chỉ dùng khi luật hết hiệu lực mà không có mức thay.
