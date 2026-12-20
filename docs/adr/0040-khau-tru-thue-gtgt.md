# ADR 0040: Khấu trừ thuế GTGT cuối tháng ACC-VAT

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-22
- **Liên quan:** [mục 4](../spec/04-quy-trinh.md), [mục 6](../spec/06-hach-toan.md), ADR 0003, ADR 0023, ADR 0032, ADR 0038, ADR 0039

## Bối cảnh

Lát 3 của việc "Thuế GTGT, TSCĐ và khấu hao, chi phí chờ phân bổ, đánh giá ngoại tệ" (GĐ 1). Mục 6 có mã sự kiện ACC-VAT "Khấu trừ thuế GTGT cuối tháng: Nợ 3331 / Có 133". Cuối tháng kế toán bù thuế GTGT đầu vào được khấu trừ (TK 133) với thuế GTGT đầu ra phải nộp (TK 33311); phần chênh lệch ở lại số dư và chuyển sang tháng sau. Chưa có nguồn nào sinh thuế đầu ra (hóa đơn bán SAL-INV là GĐ 2); số dư hiện đến từ chứng từ ghi nhận 242, TSCĐ, phiếu kế toán và số dư đầu kỳ.

## Quyết định

Cùng khuôn với ADR 0038 và 0039 (chứng từ chạy theo tháng do người dùng lập, hệ thống tính dòng, duyệt đủ cấp thì ghi sổ cùng transaction, đảo bằng phiếu đảo cần MFA); chỉ ghi lại chỗ khác.

**1. Không có thẻ.** Số khấu trừ đọc lại từ số dư sổ cái, không lưu trạng thái riêng.

**2. Chứng từ `acc.vat_deduction_run`** (loại `VAT_DEDUCTION_RUN`, số `KTVAT-…`, `R10`, `FULL`, luồng theo số khấu trừ) cùng dòng `acc.vat_deduction_run_line`. Người dùng chọn pháp nhân và tháng; ngày chứng từ là ngày cuối tháng (phiếu đảo: ngày đảo). Mỗi dòng là một cặp tài khoản (Nợ đầu ra, Có đầu vào) và số tiền; chứng từ ghi Nợ 33311… / Có 133… gộp theo tài khoản. API `/api/vat-deduction-runs`, quyền `accounting.vat-deduction:read|create|approve`, lỗi `MEP-ACC-VAT-DEDUCTION-INVALID` (422) và `MEP-ACC-VAT-DEDUCTION-STALE` (409).

**3. Cách tính.** Số dư lũy kế (Nợ trừ Có) đến cuối tháng của các tài khoản bắt đầu bằng `133` (chỉ lấy dư Nợ) và `33311` (chỉ lấy dư Có). Số khấu trừ là số nhỏ hơn giữa hai tổng ròng của nhóm (tài khoản cùng nhóm dư ngược chiều thu hẹp tổng, không bị bỏ qua), chia cho các tài khoản dư đúng chiều theo thứ tự số hiệu (`VatDeduction`, lớp thuần). 33312 (thuế hàng nhập khẩu, nộp ngay tại hải quan) không khấu trừ. Số hiệu `133`, `33311` viết cứng trong code như nhóm số hiệu của TSCĐ và 242 (TT99 là luật dùng chung, tài khoản chi tiết của tenant bắt đầu bằng số hiệu danh mục).

**4. Thứ tự tháng.** Vì tính theo số dư lũy kế, hai chứng từ còn hiệu lực ở hai tháng khác nhau sẽ cùng khấu trừ một khoản nếu tháng sau tính trước tháng trước. Nên: không lập, trình, duyệt hay đảo chứng từ của một tháng khi tháng sau đã có chứng từ còn hiệu lực (kể cả nháp; `MEP-ACC-VAT-DEDUCTION-INVALID`). Đảo đi từ tháng mới nhất trở về trước. Mỗi tháng một chứng từ còn hiệu lực (kể cả khi tháng không có gì để khấu trừ: 422). Phiếu đảo ghi **đúng ngày chứng từ gốc** (cuối tháng; `docDate` khác bị 422), để số dư sổ cái của tháng đó không bị khấu trừ hai lần giữa ngày gốc và ngày đảo khi lập lại tháng; hệ quả là kỳ của ngày đó phải còn mở lúc duyệt phiếu đảo (kỳ đã khóa thì mở lại có MFA trước). Thứ tự tháng kiểm ở cả lập, trình, duyệt và đảo.

**5. Chống tính hai lần.** Lúc trình và lúc duyệt (dưới khóa advisory độc quyền của tenant cho các chứng từ khấu trừ, sau khóa chia sẻ cây tài khoản), số khấu trừ tính lại từ sổ cái phải trùng từng dòng với chứng từ, nếu không là 409 `MEP-ACC-VAT-DEDUCTION-STALE` và chứng từ tính lại bằng `POST …/recalculate`. Phiếu đảo không kiểm số (chỉ kiểm thứ tự tháng) vì đảo trả đúng hai phía như trước.

**6. Ghi sổ xen giữa.** Bước duyệt cấp cuối lấy khóa advisory **độc quyền** của cây tài khoản (ghi sổ thường chỉ lấy chia sẻ) rồi mới so lại số dư, nên không có bút toán 133 hay 33311 nào ghi xen giữa lúc so và lúc commit; việc ghi sổ của tenant chờ cho tới khi duyệt xong (ngắn). Khóa kỳ chặn khi còn chứng từ khấu trừ chưa ghi sổ (`PeriodCloseCheck`).

**7. Điều chưa làm ở lát này** (chủ ý):

- **Đề nghị hoàn thuế** khi 133 còn dư lớn quá 12 tháng, và **tờ khai thuế GTGT** (mục 4 bước 7): thuộc báo cáo thuế, làm sau cùng báo cáo tài chính.
- **Khấu trừ theo từng đơn vị hạch toán phụ thuộc** (kê khai riêng từng chi nhánh): chứng từ gộp toàn tenant, `org_unit_id` chỉ là pháp nhân lập chứng từ.
- **Phân biệt thuế suất và hóa đơn đầu vào không đủ điều kiện khấu trừ**: người ghi nhận chọn tài khoản 1331/1332 hoặc không ghi vào 133.
- **Kết chuyển thuế GTGT phải nộp** (33311 còn dư Có) sang nộp ngân sách: thuộc phiếu chi (FIN-PAY chưa chỉ đích danh khoản này).

## Hệ quả

- Tenant đã có phải giao tay quyền `accounting.vat-deduction:*`; tenant khởi tạo mới nhận từ vai trò mẫu (kế toán viên: lập; kế toán trưởng: duyệt).
- Hạch toán không qua `acc.posting_rule`.
- Phép tính số dư đọc `acc.journal_line` theo `(tenant_id, account_code)` (chỉ mục `journal_line_account_idx`) rồi nối `journal_entry` theo ngày; khi sổ cái lớn cần số dư lũy kế theo kỳ (GĐ 5, báo cáo).
