# ADR 0029: Hệ thống tài khoản kế toán TT99: danh mục toàn cục chỉ đọc và tài khoản chi tiết theo tenant

- **Trạng thái:** Đã chấp nhận (cấu trúc); **dữ liệu 71 tài khoản chờ Phụ lục II**
- **Ngày:** 2026-12-10
- **Liên quan:** [ADR 0004](0004-multi-tenant-rls.md), [ADR 0006](0006-tham-so-phap-ly-co-ngay-hieu-luc.md), [ADR 0027](0027-tham-so-phap-ly-chi-ben-van-hanh-ghi.md), [ADR 0028](0028-du-lieu-chu-md.md), đặc tả [mục 3](../spec/03-du-lieu-chu.md), [mục 6](../spec/06-hach-toan.md), [mục 14](../spec/14-phap-ly.md)

## Bối cảnh

Đặc tả mục 3 liệt "hệ thống tài khoản" vào dữ liệu chủ: 71 tài khoản cấp 1 theo Thông tư 99 và tài khoản chi tiết của doanh nghiệp. Bảng cốt lõi của `accounting` là `acc.account`. Hai điểm cần chốt:

- 71 tài khoản cấp 1 là **luật** (Phụ lục II), giống tham số pháp lý: mọi tenant dùng cùng một bộ, tenant không được đổi tên hay xóa. Sao chép vào từng tenant thì phải nạp lúc khởi tạo tenant (job của module nghiệp vụ chưa dùng được `JobRunner`, `.claude/CLAUDE.md`), và tenant sửa được tên tài khoản cấp 1, trái TT99.
- Tài khoản chi tiết (`1111`, `131-KHA`…) là dữ liệu của tenant, cần RLS.

## Quyết định

**1. Hai bảng.**

- `acc.system_account` — danh mục TT99, **toàn cục** (không `tenant_id`, không RLS, như `plt.legal_param`). `mep_app` chỉ `select`; đổi danh mục là một migration mới (luật đổi thì có phiên bản mới), nên không có API ghi và không cần hàm `SECURITY DEFINER`. Cột: `code` (duy nhất), `name`, `account_level` (1–4), `parent_code`, `source_doc` (để đối chiếu văn bản gốc, mục 14), `effective_from`, `effective_to` (luật bỏ tài khoản thì đặt ngày cuối còn hiệu lực, không bao giờ xóa dòng vì tenant có thể đã mở tài khoản dưới nó). Mỗi số hiệu một dòng: đổi tên tài khoản là `update` bằng migration kèm `source_doc` mới (ngoại lệ có chủ ý của quy tắc "thêm dòng, không `update`" dành cho tham số pháp lý, vì khóa ngoại của tenant trỏ vào số hiệu); thêm số hiệu mới là `insert`.
- `acc.account` — tài khoản chi tiết của tenant (RLS đủ bộ, không xóa cứng, ngừng dùng là `INACTIVE`). Mỗi dòng thuộc đúng một tài khoản **cấp 1** (`system_code`, khóa ngoại tới danh mục); số hiệu bắt đầu bằng số hiệu cấp 1 và dài hơn (check ở database). Cha tùy chọn là một tài khoản chi tiết khác cùng tenant (khóa ngoại ghép); số hiệu cha là tiền tố của số hiệu con nên không có chu trình và không cần khóa cây.

**2. Tenant không có bản sao của 71 tài khoản.** "Hệ thống tài khoản của tenant" là hợp của danh mục toàn cục và `acc.account` của tenant; bút toán tham chiếu tài khoản theo số hiệu. Việc bật hay tắt tài khoản cấp 1 theo tenant (nếu cần) là việc của lát sau, không có ở đây.

**3. Quy tắc mở tài khoản chi tiết** (`AccountService`, dưới khóa advisory theo tenant): số hiệu không trùng số hiệu nào của danh mục (mọi cấp) hay của tenant (không phân biệt hoa thường) → `MEP-ACC-CODE-TAKEN`; tài khoản cấp 1 phải có trong danh mục, đúng cấp 1 và chưa hết hiệu lực theo `Clock` → `MEP-ACC-SYSTEM-ACCOUNT-INVALID`; cha phải đang dùng, cùng cấp 1 và số hiệu con nối tiếp số hiệu cha → `MEP-ACC-PARENT-INVALID`. Số hiệu, cấp 1 và cha không đổi sau khi tạo (bút toán trỏ theo số hiệu); chỉ đổi tên và trạng thái. Ngừng dùng đi từ dưới lên (`MEP-ACC-HAS-ACTIVE-CHILDREN`; cha khóa `FOR UPDATE` trước khi đếm con, con khóa cha `FOR SHARE` khi đặt mình vào, như ADR 0028); bật lại cần cha đang dùng.

**4. API và quyền.** `GET /api/system-accounts?level=` (danh mục, không phân trang, vài trăm dòng) và `GET|POST|PUT /api/accounts` (`PUT` cần `If-Match`); quyền `accounting.account:read|create|update` (không nhạy cảm). Vai trò mẫu: Kế toán trưởng đủ ba quyền; Kế toán viên, Giám đốc và Quản trị doanh nghiệp chỉ đọc (Kế toán viên chỉ đọc là lựa chọn kiểm soát; doanh nghiệp nhỏ muốn kế toán viên tự mở tài khoản thì giao thêm quyền). Vai trò mẫu chỉ áp lúc khởi tạo tenant: tenant đã có không tự nhận quyền mới. Người dùng mẫu của dev theo đúng bảng này (`chief.a` đủ ba quyền, `accountant.a` đọc, `admin.a` và `admin.b` đọc). Mã lỗi nhóm `MEP-ACC-*` (`AccountingErrorCode`). Mọi hàm ghi gọi `PlatformApi.notifyChange("acc.account", id)`.

## Hệ quả

- **Chưa nạp 71 tài khoản.** Danh mục chỉ nạp được từ văn bản chính thức (Phụ lục II); các nguồn tìm được trên mạng là trang tư vấn và không thống nhất (ví dụ TK 215 và 332 ở cấp 1). Đến khi có file, `acc.system_account` rỗng ở dev và production nên không mở được tài khoản chi tiết; test tự nạp vài dòng thử (số hiệu 99x). Việc còn lại: migration nạp bằng `gen_random_uuid()` kèm `source_doc`, và test ghim đúng 71 dòng cấp 1 cùng các thay đổi đã ghi ở mục 14 (bỏ 161, 417, 441, 461, 466, 611, 631; đổi tên 112, 155, 242; thêm 6275).
- Danh mục TT99 đổi bằng migration mới, không phải bằng API vận hành như tham số pháp lý: số tài khoản đổi rất ít (khi Bộ Tài chính ban hành thông tư mới) và mỗi lần đổi cần rà soát `acc.posting_rule`.
- `accounting` chưa có chứng từ nên chưa có ràng buộc "tài khoản đã có bút toán thì không ngừng dùng"; thêm cùng sổ cái ở GĐ 1.
- Tên tài khoản cấp 1 mà doanh nghiệp muốn gọi khác (tên nội bộ) không hỗ trợ; nếu cần sẽ là cột riêng của tenant ở lát sau.
- **Migration thêm hoặc đổi số hiệu của danh mục** phải kiểm trước rằng số hiệu mới không trùng tài khoản chi tiết nào của tenant: `mep_owner` chạy dưới FORCE RLS nên thấy 0 dòng `acc.account` nếu không đặt `app.tenant_id`, và việc kiểm lúc tạo (mục 3) không bảo vệ chiều ngược lại. Kiểm theo từng tenant (lặp qua tenant với `set_config`, hoặc hàm `SECURITY DEFINER` của `mep_cross_tenant` chỉ trả số đếm, ADR 0016) và dừng nếu trùng. Đánh số lại một tài khoản cấp 1 buộc viết lại số hiệu chi tiết của mọi tenant (check `account_under_system_ck`): là việc chuyển đổi dữ liệu có kế hoạch riêng, không phải một migration thường.
- **Test ghim 71 tài khoản** phải loại các dòng thử mà test tích hợp nạp vào bảng dùng chung (`source_doc = 'test'`, số hiệu 99x), nếu không số đếm phụ thuộc thứ tự chạy; dòng nạp thật ghi `created_by` là `00000000-0000-0000-0000-000000000000` như `plt.legal_param`.
- **Điểm mở (cần chuyên môn kế toán):** tài khoản cha hiện chỉ là tài khoản chi tiết của tenant; chưa gắn tài khoản chi tiết vào tài khoản cấp 2–4 của Phụ lục II (ví dụ `1129` đứng thẳng dưới `112`, không dưới `1121`/`1122`), và một số hiệu có thể là tiền tố của số hiệu khác mà không phải cha của nó. Chốt cùng lúc nạp Phụ lục II (có thể thêm `parent_code` trỏ danh mục), kèm ý kiến của `mep-accounting-expert`.
- **Chưa làm:** đồng bộ mục 5 của đặc tả (md và docx: thêm bảng `system_account`), chờ người dùng duyệt câu chữ như lát 1 của ADR 0028. Database chưa chặn `system_code` trỏ tài khoản cấp 2 hoặc cha khác cấp 1 khi ghi bằng SQL thuần (service chặn); có thể siết bằng khóa ngoại ghép khi nạp Phụ lục II.
