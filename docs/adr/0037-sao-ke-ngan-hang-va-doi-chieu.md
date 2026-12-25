# ADR 0037: Sao kê ngân hàng và đối chiếu với phiếu thu, phiếu chi

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-16
- **Liên quan:** [mục 5](../spec/05-phan-he.md), [mục 11](../spec/11-so-du-dau-ky.md), ADR 0017, ADR 0023, ADR 0035, ADR 0036

## Bối cảnh

Lát 3 của việc 4, GĐ 1. Đặc tả mục 5 chỉ nêu "đối chiếu sao kê" và bảng `bank_statement` cho `fin`, không nói đối chiếu so với cái gì, có tạo bút toán không, hay sao kê vào hệ thống bằng đường nào. Quỹ loại `BANK` (ADR 0035) và phiếu thu, phiếu chi (ADR 0035, 0036) đã có; kế toán cần biết mỗi khoản tiền ngân hàng báo vào và ra đã có chứng từ tương ứng chưa.

## Quyết định

Người dùng chọn các khuyến nghị (2026-12-16).

**1. Phạm vi: chỉ khớp sao kê với phiếu thu và phiếu chi, không tạo bút toán.** `finance` không gọi `accounting` (ADR 0035), nên so số dư sao kê với số dư tài khoản 112 của sổ cái không làm ở đây; việc đó thuộc báo cáo đối chiếu của `accounting` ở lát sau của GĐ 1 hoặc GĐ 5. Dòng sao kê không có chứng từ (phí, lãi, giao dịch ngoài hệ thống) được **bỏ qua kèm lý do**; muốn ghi sổ thì kế toán lập phiếu kế toán riêng. Không có sự kiện hạch toán mới và không có quy tắc hạch toán thứ ba.

**2. Dữ liệu.** `fin.bank_statement` (đầu: quỹ `BANK`, số hiệu sao kê, kỳ, số dư đầu và cuối theo ngân hàng) và `fin.bank_statement_line` (dòng: ngày, chiều `IN`/`OUT`, số tiền VND dương, nội dung, số tham chiếu ngân hàng, trạng thái đối chiếu). Sao kê **không phải chứng từ**: không vòng đời duyệt, không số chứng từ, không `DocumentEntity`; đó là dữ liệu ngân hàng giao sang. Đầu sao kê chỉ thêm (trigger `plt.append_only()`, thu quyền sửa và xóa). Dòng giữ nguyên dữ kiện của ngân hàng: `mep_app` chỉ có quyền sửa **theo cột** trên các cột đối chiếu (`match_status`, `matched_doc_type`, `matched_doc_id`, `matched_at`, `matched_by`, `ignore_reason`, và cột chung `version`, `updated_*`), không xóa; thực thể dòng dùng `@DynamicUpdate` để câu `UPDATE` chỉ có cột đã đổi. Constraint `check` ép ba trạng thái nhất quán: `MATCHED` có loại và id chứng từ, `IGNORED` có lý do, `UNMATCHED` không có gì.

**3. Nhập qua API JSON.** `POST /api/bank-statements` nhận cả sao kê (tối đa 2000 dòng, thân tối đa 1 MiB của `Idempotency-Key`); định dạng tệp của từng ngân hàng và việc đọc tệp để lát sau hoặc `integration-gateway` (GĐ 5) lo, không thêm đường `POST` miễn khóa. Kiểm lúc nhập: quỹ là `BANK` đang dùng (giữ `FOR SHARE`); ngày giao dịch trong kỳ; số tiền VND nguyên dương (400 `MEP-API-VALIDATION`); **số dư cuối = số dư đầu + tiền vào − tiền ra** (422 `MEP-FIN-STATEMENT-INVALID`); số tham chiếu ngân hàng không lặp trong cùng sao kê (422). Chống nhập trùng (409 `MEP-FIN-STATEMENT-DUPLICATE`): số hiệu sao kê duy nhất theo quỹ (không phân biệt hoa thường) và số tham chiếu ngân hàng chưa có ở sao kê nào của cùng quỹ (bắt cả sao kê chồng kỳ). Kiểm số dư đầu bằng số dư cuối của sao kê trước **chưa làm**: ngân hàng có thể giao sao kê cách quãng.

**4. Khớp tay có gợi ý, một–một.** `GET …/lines/{lineId}/suggestions` liệt kê phiếu thu (dòng `IN`) hoặc phiếu chi (dòng `OUT`) **cùng quỹ, cùng số tiền, đã duyệt (`APPROVED` hoặc `POSTED`), chưa khớp dòng nào**, xếp theo ngày chứng từ gần ngày giao dịch nhất, tối đa 10. `POST …/match` khớp một dòng `UNMATCHED` với một chứng từ và kiểm lại cả bốn điều kiện đó (422 `MEP-FIN-MATCH-INVALID` kèm lý do), thêm chiều phải ứng với loại chứng từ. Một chứng từ khớp tối đa một dòng (chỉ mục duy nhất từng phần trên `(loại, id)` và khóa advisory `fin.bank_statement_line.match` theo tenant để hai dòng đua nhau nhận lỗi nghiệp vụ chứ không phải lỗi toàn vẹn); một dòng chỉ khớp một chứng từ. Gộp nhiều phiếu vào một dòng hay tách một phiếu ra nhiều dòng để lát sau nếu có nhu cầu. Không tự khớp theo số tiền và ngày. Dòng không khớp được thì `POST …/ignore` (lý do 10–500 ký tự); `POST …/reset` đưa dòng đã khớp hoặc đã bỏ qua về `UNMATCHED`. Mọi thao tác sửa dòng cần `If-Match` (ETag lấy ở `GET …/lines/{lineId}`) và khóa dòng `FOR UPDATE`. Sao kê **đã đối chiếu xong** (`reconciled`) khi không còn dòng `UNMATCHED`.

**5. Quyền.** `finance.bank-statement:read` (xem sao kê, dòng, gợi ý), `:create` (nhập), `:update` (khớp, bỏ qua, bỏ khớp). Không nhạy cảm và **không bắt MFA**: các thao tác này không tạo bút toán và không đổi chứng từ nên không làm tiền đi đâu cả. Vai trò mẫu: Kế toán viên có cả ba, Kế toán trưởng chỉ đọc, Thủ quỹ không có (tách nhiệm: người giữ quỹ không tự đối chiếu sổ của mình). Gợi ý và khớp còn đòi `finance.receipt:read` (dòng tiền vào) hoặc `finance.payment:read` (dòng tiền ra), kiểm bằng `CurrentUser.hasPermission` vì phản hồi mang số chứng từ, ngày, số tiền và diễn giải của phiếu. Không thêm cặp tách nhiệm mới: Kế toán viên vừa đề nghị chi (`finance.payment:create`) vừa đối chiếu được phiếu chi của mình; đối chiếu không tạo bút toán và không đổi chứng từ nên chưa coi là xung đột, thành điểm cần xem lại nếu kiểm toán yêu cầu tách người đối chiếu khỏi người đề nghị chi.

**6. Nhật ký thay đổi.** Thực thể sao kê không gắn `@AuditTrail`: mỗi lần nhập sẽ ghi một dòng nhật ký cho từng dòng sao kê (hàng nghìn dòng). Người khớp và lúc khớp nằm trên chính dòng (`matched_by`, `matched_at`); lịch sử các lần khớp rồi bỏ khớp **không được giữ** (bỏ khớp xóa dấu vết lần khớp trước, chỉ `version` tăng).

## Hệ quả

- Tenant đã có phải giao tay quyền `finance.bank-statement:*` cho Kế toán viên và `:read` cho Kế toán trưởng; tenant khởi tạo mới nhận từ vai trò mẫu. Không có quy tắc hạch toán mới nên không cần dừng core-worker khi triển khai.
- Số dư đầu và cuối do người nhập khai; hệ thống chỉ kiểm tính nhất quán bên trong sao kê, chưa so với sổ cái. Báo cáo "số dư sao kê so với số dư 112 và các phiếu chưa khớp" là việc sau.
- Phiếu thu và phiếu chi đã khớp vẫn sửa được trạng thái bình thường (không có phiếu đảo, ADR 0035–0036); nếu sau này có phiếu đảo, chứng từ đã khớp một dòng sao kê phải bị chặn đảo hoặc phải bỏ khớp trước.
- Khóa advisory khớp theo tenant làm các lần khớp trong một doanh nghiệp xếp hàng; đủ cho tải của một đội kế toán, đo lại nếu có nhập khớp tự động hàng loạt.
- Danh sách sao kê tính số dòng theo trạng thái bằng một truy vấn mỗi sao kê (tối đa 200 sao kê mỗi trang); chuyển sang cột tổng hợp nếu thành điểm nghẽn.

## Cập nhật 2026-12-25 (GĐ 5 lát 2): nạp tệp, tự khớp, khớp nhiều dòng

Chi tiết ở [bản thiết kế lát 2](../phases/gd5/thiet-ke-lat-2.md). Các điểm đổi so với quyết định ở trên:

- **Quyết định 3:** thêm đường nạp tệp `.xlsx`, `.csv` theo mẫu cột khai cho từng quỹ. Tệp tối đa 1 MiB và vẫn cần `Idempotency-Key`. Dòng thiếu số tham chiếu thì kỳ không được chồng lên sao kê đã nạp.
- **Quyết định 4:** thêm tự khớp khi nội dung có số chứng từ, hoặc số tham chiếu ngân hàng ghi trên phiếu thu trùng số tham chiếu của dòng, và chỉ đúng một phiếu thỏa. Vẫn không tự khớp theo số tiền và ngày. Một dòng khớp được cả một lệnh chuyển tiền ([ADR 0061](0061-lenh-chuyen-tien.md)); nhiều dòng khớp được một phiếu chi lương hoặc tạm ứng.
- **Dấu vết:** dòng đã khớp mang `match_method` (`AUTO`, `MANUAL`). Phiếu nhận nhiều dòng thì dòng mang `match_shared`, chỉ mục "một phiếu một dòng" bỏ qua các dòng này; tổng không vượt số tiền phiếu do service kiểm dưới khóa.
- **Đường thứ ba:** gateway lấy sao kê qua việc tích hợp `BANK_STATEMENT_FETCH`; mới có bản giả lập.
