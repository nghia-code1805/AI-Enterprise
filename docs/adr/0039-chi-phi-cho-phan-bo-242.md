# ADR 0039: Chi phí chờ phân bổ TK 242, chứng từ ghi nhận và chạy phân bổ ACC-ALLOC

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-20
- **Liên quan:** [mục 5](../spec/05-phan-he.md), [mục 6](../spec/06-hach-toan.md), [mục 7](../spec/07-gia-thanh.md), [mục 11](../spec/11-so-du-dau-ky.md), ADR 0003, ADR 0023, ADR 0032, ADR 0034, ADR 0038

## Bối cảnh

Lát 2 của việc "Thuế GTGT, TSCĐ và khấu hao, chi phí chờ phân bổ, đánh giá ngoại tệ" (GĐ 1). Đặc tả mục 6 có mã sự kiện ACC-ALLOC (phân bổ chi phí chờ phân bổ, `accounting` tự sinh) và TT99 giữ tài khoản 242 "Chi phí chờ phân bổ". Bài toán giống khấu hao ở ADR 0038: một khoản chi trả một lần được dồn vào TK 242 rồi kết chuyển dần sang chi phí theo tháng. Người dùng đã chọn ở lát 1: bút toán cuối kỳ là chứng từ chạy kỳ do người dùng lập và có duyệt (không job), chứng từ ghi nhận nằm ở `accounting`, phân bổ đường thẳng theo tháng.

## Quyết định

Làm theo đúng khuôn của ADR 0038; chỉ ghi lại chỗ khác.

**1. Thẻ `acc.deferred_expense`.** Mã duy nhất theo tenant (không phân biệt hoa thường), tên, bộ phận chịu chi phí, tài khoản chờ phân bổ (bắt đầu bằng 242), tài khoản chi phí (627, 641 hoặc 642), tổng số tiền, số đã phân bổ, số tháng (1–1200), tháng bắt đầu phân bổ (ngày đầu tháng) và chứng từ ghi nhận sinh ra thẻ. **Thẻ không phải chứng từ và không có API tạo hay sửa số liệu**: thẻ sinh ra khi duyệt chứng từ ghi nhận và số đã phân bổ chỉ đổi khi chứng từ phân bổ ghi sổ hay bị đảo. Chỉ tên, bộ phận và tài khoản chi phí sửa được (`PUT /api/deferred-expenses/{id}`, `accounting.deferred-expense:update`, `If-Match`), chỉ ảnh hưởng chứng từ phân bổ lập sau. Không xóa cứng.

**2. Chứng từ ghi nhận `acc.deferred_expense_recognition`** (loại `DEFERRED_EXPENSE_RECOGNITION`, số `CPCPB-…`, `R10`, `FULL`, chọn luồng theo tổng thanh toán là số tiền cộng thuế). Một chứng từ một thẻ. Mang nhà cung cấp, số và ngày hóa đơn, thông tin thẻ, các tài khoản, số tiền, thuế GTGT và tài khoản thuế (bắt đầu bằng 133, bắt buộc khi thuế lớn hơn 0), số tháng và tháng bắt đầu phân bổ. Duyệt đủ cấp thì cùng transaction: khóa mã thẻ, tạo thẻ, ghi bút toán `MANUAL` (Nợ 242, Nợ tài khoản thuế nếu có, Có 331 theo nhà cung cấp bằng số tiền cộng thuế), `markPosted`. Dòng 331 sinh khoản công nợ mở của hóa đơn (ADR 0034). Không qua outbox và không có sự kiện, như chứng từ ghi tăng TSCĐ.

**3. Chứng từ chạy phân bổ ACC-ALLOC `acc.allocation_run`** (loại `ALLOCATION_RUN`, số `PBCP-…`, `R10`, `FULL`, luồng theo tổng phân bổ) cùng dòng `acc.allocation_run_line`: mỗi tháng một chứng từ còn hiệu lực, ngày chứng từ là ngày cuối tháng, hệ thống tính dòng, `POST …/recalculate` tính lại bản nháp. Duyệt đủ cấp thì khóa các thẻ `FOR UPDATE`, cộng số đã phân bổ, ghi bút toán `MANUAL` (Nợ chi phí gộp theo tài khoản và bộ phận, Có 242 gộp theo tài khoản) rồi `markPosted`.

**4. Công thức dùng lại của khấu hao.** `DepreciationSchedule.amountFor` (đường thẳng theo tháng, làm tròn VND qua `Amounts`, tháng cuối nhận phần dư, tháng bị bỏ sót được bù) được dùng chung; lớp này đổi sang `public` để gói `allocation` gọi. Khác khấu hao ở một điểm: tháng phân bổ đầu tiên **do người lập chọn** (`allocationStart`, ngày bất kỳ trong tháng, lưu là ngày đầu tháng) thay vì tháng sau tháng đưa vào sử dụng. Số liệu mẫu tính tay ở `DeferredExpenseTest` (10.000.000 đồng, 3 tháng: 3.333.333, 3.333.333, 3.333.334) và `AllocationIT` (36.000.000 đồng, 12 tháng: 3.000.000 mỗi tháng).

**5. Chặn phân bổ hai lần, đảo, MFA, quyền, khóa kỳ**: như ADR 0038 mục 5–7 với tên khác: dòng nhớ `allocated_before` (lệch thì 409 `MEP-ACC-ALLOCATION-STALE`), một tháng một chứng từ còn hiệu lực hoặc tháng không có thẻ đến hạn thì 422 `MEP-ACC-ALLOCATION-INVALID`, đảo bằng `POST …/{id}/reverse` theo thứ tự ngược và duyệt phiếu đảo cần đăng nhập hai lớp (`StepUp.require()`), quyền `accounting.deferred-expense:read|update`, `accounting.expense-recognition:read|create|approve`, `accounting.allocation:read|create|approve` (không nhạy cảm), vai trò mẫu Kế toán viên giữ `read`/`update`/`create` và Kế toán trưởng giữ `read`/`approve`, cả hai chứng từ chặn khóa kỳ. Mã mới: `MEP-ACC-DEFERRED-EXPENSE-INVALID`, `MEP-ACC-DEFERRED-EXPENSE-CODE-TAKEN`, `MEP-ACC-ALLOCATION-INVALID`, `MEP-ACC-ALLOCATION-STALE`.

**6. Kiểm trước khi tạo thẻ.** Lúc trình và lúc duyệt chứng từ ghi nhận, ngoài bút toán thật còn kiểm một bút toán thử (Nợ tài khoản chi phí kèm bộ phận chịu chi phí, Có tài khoản chờ phân bổ): thẻ không có đường sửa tài khoản chờ phân bổ, nên tài khoản không hạch toán được sẽ làm hỏng mọi lần chạy phân bổ về sau.

**7. Điều chưa làm ở lát này** (chủ ý):

- **Bên Có chỉ là 331 theo nhà cung cấp.** Chi trả bằng tiền mặt hay ngân hàng (Có 111/112), hoặc từ tài khoản khác chuyển sang 242, chưa có chứng từ riêng: ghi bằng phiếu kế toán rồi nạp thẻ khi có việc số dư đầu kỳ.
- **Đảo chứng từ ghi nhận**: chưa có. Ghi nhận sai thì xử lý bằng phiếu kế toán điều chỉnh.
- **Nạp thẻ đầu kỳ** (mục 11): sẽ dùng chính chứng từ ghi nhận kèm số đã phân bổ.
- **Công cụ dụng cụ xuất kho phân bổ nhiều kỳ** (INV-OH): thuộc GĐ 2 cùng phân hệ kho.
- **Đóng hóa đơn bằng phiếu chi FIN-PAY** cho loại chứng từ này: phiếu chi hiện chỉ chỉ đích danh `JOURNAL_VOUCHER`; khoản 331 khớp tay (ADR 0034) cho đến khi mở rộng.
- **Tháng bắt đầu phân bổ** không được trước tháng của ngày chứng từ ghi nhận (422 `MEP-ACC-DEFERRED-EXPENSE-INVALID`), để chứng từ phân bổ không ghi Có 242 trước khi Nợ 242 được ghi; được chọn tháng xa. Chứng từ ghi tăng TSCĐ của lát 1 (ADR 0038) chưa có kiểm tương ứng cho ngày đưa vào sử dụng.
- **`PUT /api/deferred-expenses/{id}`** chỉ kiểm nhóm số hiệu của tài khoản chi phí, chưa thử hạch toán: đổi sang tài khoản tổng hợp thì chứng từ phân bổ lập sau bị `MEP-ACC-ACCOUNT-NOT-POSTABLE` lúc trình cho đến khi sửa lại (lát 1 giống vậy).
- **Mã quyền** đặt là `accounting.expense-recognition:*` (ngắn hơn tên bảng `deferred_expense_recognition`).
- **Phương pháp phân bổ khác** (theo sản lượng, theo doanh thu), **thẻ nhiều bộ phận chịu chi phí**.

## Hệ quả

- Tenant đã có phải giao tay quyền `accounting.deferred-expense:*`, `accounting.expense-recognition:*`, `accounting.allocation:*`; tenant khởi tạo mới nhận từ vai trò mẫu. Không có quy tắc hạch toán hay loại sự kiện outbox mới nên không cần dừng core-worker khi triển khai.
- Hạch toán 242 không qua `acc.posting_rule`: số hiệu tài khoản do người lập chọn (kiểm theo nhóm số hiệu) và nằm trên thẻ.
- Chạy phân bổ đọc mọi thẻ của tenant trong một transaction và khóa chúng khi duyệt, như khấu hao; chia lô khi một tenant có số thẻ lớn.
