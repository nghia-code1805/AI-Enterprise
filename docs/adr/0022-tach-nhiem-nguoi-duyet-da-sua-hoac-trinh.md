# ADR 0022: Tách nhiệm khi người duyệt đã sửa hoặc trình chứng từ, luồng duyệt theo hạn mức

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-09
- **Liên quan:** [mục 10.3 và 10.4](../spec/10-phan-quyen.md), [ADR 0017](0017-co-che-nghiep-vu-dung-chung.md) (khung chứng từ, mục Giới hạn), [ADR 0020](0020-nguoi-dung-vai-tro-quyen-va-pham-vi-du-lieu.md) (cặp tách nhiệm, ngoại lệ của Giám đốc), [ADR 0023](0023-bat-buoc-mfa-theo-quyen.md)

## Bối cảnh

Khung chứng từ của M5 chỉ chặn người duyệt trùng `createdBy`. Hở có thật: người duyệt B trả chứng từ của A đang chờ duyệt về Nháp, sửa số tiền hoặc dòng, tự trình lại rồi tự duyệt; B không trùng `createdBy` nên qua được. So thêm với `updatedBy` không vá hết, vì sửa dòng con tăng `version` của gốc bằng SQL trực tiếp mà không đặt `updated_by`.

Cần một lịch sử "ai đã làm gì với chứng từ này" đủ để quyết định ai không được duyệt. Việc này đi cùng luồng duyệt thật (`plt.approval_flow`) vì cả hai cần ghi lại từng lần trình, trả về và duyệt.

**Đã kiểm `plt.audit_log` trước khi quyết định** (theo yêu cầu của người chốt):

- Ghi **đồng bộ cùng transaction** với thay đổi, trước khi commit (listener của Hibernate): rollback thì không có dòng, ghi lỗi thì commit thất bại. Điều kiện này đạt.
- Dòng audit của **dòng con không mang id chứng từ cha**: `entity_id` là id của chính dòng con, `changes` chỉ có thuộc tính đổi, và index là `(tenant_id, entity_type, entity_id, occurred_at)`. Muốn biết "ai đã sửa dòng của chứng từ X" phải biết trước id từng dòng và quét theo loại thực thể. Điều kiện này **không đạt**.
- Sửa bằng SQL thuần, `JdbcClient` hay JPQL hàng loạt không để lại dấu vết (giới hạn đã nêu ở ADR 0017).

Vì vậy ghi hành động SỬA vào **bảng lịch sử riêng** theo từng chứng từ, không đọc `audit_log`.

## Quyết định

**1. Mức tách nhiệm là cờ khai báo trên từng loại chứng từ, không phải danh sách cứng.** `DocumentEntity.separationLevel()` trả `SeparationLevel` (mặc định `FULL`, thực thể ghi đè khi cần mức thấp hơn):

| Mức | Người duyệt không được là |
|---|---|
| `CREATOR` | Người lập (đúng như M5) |
| `WORKFLOW` | Người lập, người từng **trình** hoặc **trả về Nháp** chứng từ này |
| `FULL` | Như `WORKFLOW` và người từng **sửa** chứng từ hay dòng của nó |

Mặc định `FULL` để chứng từ mới an toàn từ đầu; chứng từ không liên quan tiền, kho, sổ sách (ví dụ chứng từ chỉ để theo dõi) tự hạ xuống. Mức được ghi trong `DocumentRef` để luồng duyệt không phụ thuộc kiểu chứng từ của module nào. Cùng một người cũng không được duyệt **hai cấp** của cùng một chứng từ (mọi mức trừ `CREATOR`).

**2. Lịch sử hành động: bảng `plt.document_event` chỉ thêm dòng.** Cột: `id`, `tenant_id`, `document_type`, `document_id`, `action` (`EDIT | SUBMIT | RETURN | APPROVE`), `level_no` (với `APPROVE`), `actor_id`, `occurred_at` (theo `Clock`), `comment`. Index `(tenant_id, document_type, document_id, occurred_at)`. Hai lớp chặn sửa như `audit_log` (quyền và trigger `plt.append_only()`).

- `SUBMIT`, `RETURN`, `APPROVE` do `DefaultDocumentLifecycle` ghi, cùng transaction với việc đổi trạng thái.
- `EDIT` do listener Hibernate ghi: thực thể kế thừa `DocumentEntity` đổi khi đang Nháp, và mọi thực thể dòng con khai `DocumentLine` (giao diện đánh dấu, trả `documentType()` và `documentId()` của chứng từ cha) được thêm, sửa hoặc xóa. Mỗi (chứng từ, người, transaction) một dòng `EDIT`. Dùng listener (không phải lời gọi tường minh) để module nghiệp vụ không thể quên.
- Giới hạn đã biết, cùng loại với `@AuditTrail`: thay đổi bằng SQL thuần hay JPQL hàng loạt không vào lịch sử. Chứng từ đã ghi sổ không sửa được nên giới hạn chỉ chạm Nháp.

**3. Luồng duyệt cấu hình được, thay `SingleStepApprovalFlowResolver`.** Hai bảng theo tenant (RLS đủ bộ):

- `plt.approval_flow`: `doc_type`, `name`, khoảng giá trị `[min_amount, max_amount)` (VND scale 0, có thể trống), `priority`, `active`. Luồng áp dụng là luồng `active` có `priority` cao nhất mà giá trị chứng từ nằm trong khoảng. Ngưỡng là tham số của từng doanh nghiệp, không viết cứng (mục 10.4).
- `plt.approval_flow_level`: `flow_id`, `level_no`, `role_id`. Người duyệt cấp `n` phải đang giữ vai trò đó (qua `user_role`, phạm vi đơn vị của chứng từ).

`DocumentRef` thêm `amount` (chứng từ khai `approvalAmount()`, mặc định không có giá trị thì chỉ khớp luồng không giới hạn khoản). Không có luồng nào khớp: dùng luồng mặc định một cấp như M5 (không ai bị kẹt vì chưa cấu hình). Cấu hình luồng và hạn mức là quyền nhạy cảm cần MFA ([ADR 0023](0023-bat-buoc-mfa-theo-quyen.md)): `platform.approval-flow:read|create|update`.

**4. Ngoại lệ của Giám đốc.** Doanh nghiệp ít người có thể không có người thứ hai. Cơ chế theo ADR 0020 nhưng khác ở chỗ **mặc định tắt**:

- Tenant tự bật bằng cài đặt `separation.director-exception.enabled` ở bảng `plt.tenant_setting(tenant_id, key, value)` (bảng theo tenant mới, RLS đủ bộ). Đổi cài đặt cần quyền `platform.tenant-setting:update` (nhạy cảm, MFA) và ghi `audit_log`.
- Chỉ vai trò Giám đốc dùng được: quyền `platform.separation-exception:approve` (nhạy cảm, MFA), không có trong vai trò mẫu nào khác.
- Bắt buộc lý do (`exception.reason`, 10–500 ký tự). Thiếu lý do hoặc cài đặt đang tắt thì vẫn bị từ chối `MEP-PLT-SEPARATION-VIOLATION`.
- Khi dùng, `DocumentLifecycle.approve(document, comment, exceptionReason)` (từ [ADR 0026](0026-y-kien-cua-nguoi-duyet.md); trước đó là `approve(document, exception)`) ghi một dòng `plt.separation_exception` (chỉ thêm: chứng từ, người duyệt, các hành động xung đột, lý do, thời điểm). Chứng từ vì vậy **được đánh dấu** bằng chính dòng đó và dòng `APPROVE` của `document_event` mang cờ `separation_exception = true` (từ ADR 0026; ban đầu là `comment = 'SEPARATION_EXCEPTION'`).
- **Luôn lên báo cáo hậu kiểm:** `GET /api/separation-exceptions` (phân trang, lọc theo kỳ, loại chứng từ, người duyệt; quyền `platform.separation-exception:read`). Không có cách nào duyệt bằng ngoại lệ mà không lên báo cáo.
- Ngoại lệ chỉ bỏ ràng buộc "đã sửa hoặc trình"; **không** bỏ ràng buộc người lập không tự duyệt (`SELF_APPROVAL`) và không bỏ cặp tách nhiệm của mục 10.3 (ADR 0020 xử lý riêng lúc giao vai trò).

**5. Mã lỗi.** `MEP-PLT-SEPARATION-VIOLATION` (403): người duyệt đã sửa, trình hoặc trả về chứng từ này, hoặc đã duyệt một cấp khác của nó; `errors[]` liệt kê hành động xung đột. `MEP-PLT-APPROVER-NOT-ELIGIBLE` (403): người duyệt không giữ vai trò của cấp hiện tại. Thêm hai dòng ở `docs/api/ma-loi.md` và `ERROR_POLICY`.

## Hệ quả

- Hở "người duyệt tự sửa rồi tự duyệt" đóng ở mọi mức trừ `CREATOR`. Điểm chưa chốt tương ứng của `.claude/CLAUDE.md` được xóa.
- Mỗi chứng từ Nháp thêm tối đa một dòng `EDIT` mỗi người mỗi transaction; chứng từ sửa nhiều lần tăng dòng nhưng chỉ chứng từ đang Nháp ghi `EDIT`.
- Module nghiệp vụ phải khai `DocumentLine` cho thực thể dòng con của mình (ngoài việc nạp gốc bằng `PESSIMISTIC_FORCE_INCREMENT`); quy tắc kiến trúc mới kiểm thực thể có `@ManyToOne` tới `DocumentEntity` mà không khai `DocumentLine` là vi phạm.
- Doanh nghiệp tự bật ngoại lệ chịu rủi ro đó; hệ thống chỉ bảo đảm nó có lý do, có người chịu trách nhiệm và luôn lên báo cáo.
- Chưa làm: duyệt thay (ủy quyền khi vắng), luồng song song (nhiều người cùng cấp), điều kiện theo biểu thức ngoài khoảng giá trị. Xem lại khi có nhu cầu thật.

## Cập nhật 2026-12-09 (cài đặt)

Các quyết định lúc cài đặt, không đổi quyết định ở trên:

- **`plt.document_event` thay `plt.approval_step`** của đặc tả mục 5 và 10.4: một bảng lịch sử chỉ thêm dòng cho cả sửa, trình, trả về và duyệt đủ cho việc kiểm tách nhiệm và để dựng lại ai đã làm gì. Đặc tả (md và docx) còn nói `approval_step` và "ý kiến của người duyệt"; chưa sửa, và hiện chưa có chỗ nhận ý kiến (cột `comment` chỉ mang dấu `SEPARATION_EXCEPTION`). *Cập nhật 2026-12-09: mục 10.4 của đặc tả (md và docx) đã sửa sang `approval_flow`, `approval_flow_level`, `document_event`; câu "ý kiến" được giữ vì là yêu cầu nghiệp vụ, nên việc nhận ý kiến thành mục riêng của checklist GĐ 0. Ghi chú ở mục 5 chỉ có trong bản Markdown, docx không có.* *Cập nhật 2026-12-10: ý kiến đã làm, xem [ADR 0026](0026-y-kien-cua-nguoi-duyet.md); dấu `SEPARATION_EXCEPTION` trong cột `comment` đổi thành cột `separation_exception`.*
- **Khóa dòng chứng từ khi trình, trả về và duyệt** (`SELECT … FOR UPDATE` trước khi đọc lịch sử): duyệt một cấp giữa chừng không sửa cột nào của chứng từ nên khóa lạc quan không chặn được hai lần duyệt đồng thời (hai người cùng giữ vai trò cấp 1, hoặc một người bấm hai lần). `ETag` chỉ đổi khi chứng từ đổi cột (trạng thái ở lần duyệt cuối), không đổi sau mỗi cấp; giao diện cập nhật bằng change feed.
- **Ngoại lệ của Giám đốc không bỏ được xung đột "đã duyệt một cấp khác"**, chỉ bỏ "đã sửa, trình, trả về". Một người không bao giờ duyệt hai cấp của cùng một chứng từ.
- **Luồng được chọn lại ở mỗi lần duyệt** (chưa ghim lúc trình). Nếu luồng đổi giữa chừng và chứng từ đã vượt số cấp của luồng mới, người chốt vẫn phải giữ vai trò của cấp cuối của luồng hiện hành. Ghim luồng lúc trình là việc sau nếu cần.
- **`DocumentLine` khai mã loại và id chứng từ cha bằng chuỗi/UUID do module tự trả**; quy tắc `DOCUMENT_LINES_DECLARE_DOCUMENT_LINE` chỉ bắt dòng con có `@ManyToOne`/`@OneToOne` tới chứng từ mà quên khai, chưa kiểm giá trị trả về khớp chứng từ cha (module phải có test như `DocumentSeparationIT`).
- **Lần ghi đầu của một cài đặt tenant không cần `If-Match`** (chưa có dòng nên không có phiên bản); đổi lần sau thì cần (428 khi thiếu).

## Cập nhật 2026-12-28: danh sách loại luồng và cảnh báo cấu hình (giao diện C1 lát 3)

- **Loại luồng** suy ra từ các lớp chứng từ (`ApprovalFlowTypes`): mã loại, quyền duyệt, có giá trị để chia ngưỡng không, có bắt buộc phải có luồng không. Lớp có luồng ngoại lệ khai ở `DocumentEntity.exceptionFlowTypes()`; lớp không có giá trị thì **không ghi đè** `approvalAmount()`. Xem ở `GET /api/approval-flows/types`.
- Tạo luồng cho loại không có trong danh sách, hoặc đặt ngưỡng tiền ở loại không có giá trị, là `400 MEP-API-VALIDATION`: hai luồng đó không bao giờ chạy.
- **Cảnh báo** ở `GET /api/approval-flows/coverage` (`FlowCoverage`), chỉ báo, không chặn: khoảng giá trị không luồng nào phủ (`AMOUNT_GAP`), loại bắt buộc mà thiếu luồng (`FLOW_REQUIRED`), luồng không bao giờ được chọn (`FLOW_NEVER_USED`), vai trò của một cấp không có quyền duyệt (`ROLE_CANNOT_APPROVE`), không ai đang hoạt động giữ vai trò đó (`ROLE_WITHOUT_HOLDER`). Luật chọn luồng dùng chung với lúc trình và duyệt (`FlowSelection`).
- Khoảng giá trị bị hở vẫn duyệt một cấp như trước.

## Cập nhật 2026-12-30: người đã trả về được duyệt lại (giao diện C2, TK-258)

- **Trả về Nháp không còn là xung đột**, ở mọi mức tách nhiệm và mọi loại chứng từ. Trả về là việc của người duyệt và không đổi nội dung, nên người trả về duyệt được ở lượt trình sau.
- Người trả về mà sau đó **tự sửa** hoặc **tự trình** chứng từ thì vẫn bị chặn, vì đã sửa hoặc đã trình. Người lập, người đã duyệt một cấp khác của lượt hiện tại vẫn bị chặn như cũ.
- Lý do đổi: luật cũ làm kẹt mọi bộ phận chỉ có một người duyệt. Kho có một thủ kho trả phiếu về để sửa số lượng xong là không ai xác nhận được nữa, trừ khi Giám đốc dùng ngoại lệ.
- `ApprovalBlocker` bỏ giá trị `RETURNED`. Lịch sử `plt.document_event` vẫn ghi đủ lần trả về và ý kiến kèm theo.
- Các câu nói "trả về" ở mục Quyết định (bảng mức, mục 4 và 5) và Hệ quả đọc theo mục này.
