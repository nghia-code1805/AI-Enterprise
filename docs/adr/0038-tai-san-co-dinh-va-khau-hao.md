# ADR 0038: Tài sản cố định, chứng từ ghi tăng FA-ACQ và chạy khấu hao ACC-DEP

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-17
- **Liên quan:** [mục 5](../spec/05-phan-he.md), [mục 6](../spec/06-hach-toan.md), [mục 7](../spec/07-gia-thanh.md), [mục 11](../spec/11-so-du-dau-ky.md), ADR 0003, ADR 0023, ADR 0032, ADR 0033, ADR 0034

## Bối cảnh

Lát 1 của việc "Thuế GTGT, TSCĐ và khấu hao, chi phí chờ phân bổ, đánh giá ngoại tệ" (GĐ 1). Đặc tả mục 6 có hai mã sự kiện FA-ACQ (ghi tăng TSCĐ) và ACC-DEP (khấu hao, `accounting` tự sinh), mục 5 có thẻ TSCĐ ở `acc` và nói khấu hao là việc cuối kỳ. Chưa có nguồn nào sinh FA-ACQ ở các module khác (mua hàng là GĐ 2), nhưng kế toán phải ghi được tài sản đã mua, và cùng chứng từ này là chỗ nạp tài sản đầu kỳ sau này (mục 11).

## Quyết định

Người dùng chọn: bốn lát với ngoại tệ làm cuối; bút toán cuối kỳ là chứng từ chạy kỳ do người dùng lập và có duyệt (không job); FA-ACQ là chứng từ ngay ở `accounting`; khấu hao đường thẳng theo tháng (2026-12-17).

**1. Thẻ TSCĐ `acc.fixed_asset`.** Mã duy nhất theo tenant (không phân biệt hoa thường), tên, bộ phận sử dụng, tài khoản nguyên giá (211 hoặc 213), hao mòn (214) và chi phí khấu hao (627, 641 hoặc 642), nguyên giá VND, hao mòn lũy kế, số tháng sử dụng (1–1200), ngày đưa vào sử dụng, tháng bắt đầu khấu hao, và chứng từ ghi tăng sinh ra thẻ. **Thẻ không phải chứng từ và không có API tạo hay sửa số liệu**: thẻ sinh ra khi duyệt chứng từ ghi tăng và hao mòn lũy kế chỉ đổi khi chứng từ khấu hao ghi sổ hay bị đảo. Chỉ tên, bộ phận và tài khoản chi phí sửa được (`PUT /api/fixed-assets/{id}`, `accounting.fixed-asset:update`, `If-Match`), chỉ ảnh hưởng chứng từ khấu hao lập sau. Không xóa cứng (`mep_app` không có `delete`).

**2. Chứng từ ghi tăng FA-ACQ `acc.asset_acquisition`** (loại `ASSET_ACQUISITION`, số `TSCD-…`, `R10`, tách nhiệm `FULL`, chọn luồng theo nguyên giá cộng thuế). Một chứng từ một thẻ. Mang nhà cung cấp, số hóa đơn và ngày hóa đơn, thông tin thẻ, ba tài khoản, nguyên giá, thuế GTGT và tài khoản thuế (bắt đầu bằng 133, bắt buộc khi thuế lớn hơn 0; gợi ý 1332). Duyệt đủ cấp thì cùng transaction: khóa mã thẻ, tạo thẻ, ghi bút toán `MANUAL` (Nợ tài khoản nguyên giá, Nợ tài khoản thuế nếu có, Có 331 theo nhà cung cấp bằng nguyên giá cộng thuế), `markPosted`. Dòng 331 vì thế sinh khoản công nợ mở của hóa đơn (ADR 0034). Đường này **không đi qua outbox và không có sự kiện**: FA-ACQ ở đây là chứng từ của chính `accounting`, giống phiếu kế toán và chứng từ bù trừ; khi GĐ 2 có đơn mua thì ghi tăng tài sản từ đơn mua là việc của lát đó.

**3. Chứng từ chạy khấu hao ACC-DEP `acc.depreciation_run`** (loại `DEPRECIATION_RUN`, số `KH-…`, `R10`, `FULL`, luồng theo tổng khấu hao) cùng dòng `acc.depreciation_run_line`. Mỗi tháng một chứng từ còn hiệu lực; ngày chứng từ là ngày cuối tháng. Người dùng lập chứng từ cho một tháng, hệ thống **tính dòng** (người dùng không nhập số); `POST …/recalculate` tính lại khi còn nháp. Duyệt đủ cấp thì cùng transaction: khóa các thẻ `FOR UPDATE` (theo id), cộng hao mòn, ghi bút toán `MANUAL` (Nợ chi phí khấu hao gộp theo tài khoản và bộ phận, Có hao mòn gộp theo tài khoản), `markPosted`.

**4. Công thức: đường thẳng theo tháng, làm tròn VND.** Mức tháng là `Amounts.divide(nguyên giá, số tháng, 0)`. Hao mòn lũy kế theo lịch sau `k` tháng là `min(nguyên giá, mức tháng × k)` và bằng nguyên giá khi `k` đạt số tháng, nên tháng cuối nhận phần dư và tổng khấu hao đúng nguyên giá. Khấu hao bắt đầu từ **tháng sau tháng đưa vào sử dụng**. Khấu hao của tháng là `max(0, lịch(k) − hao mòn đã ghi)`: tháng bị bỏ sót được bù ở lần chạy sau, chạy lại tháng đã chạy cho 0, thẻ đã nạp hao mòn vượt lịch thì chờ lịch đuổi kịp. Số liệu mẫu tính tay ở `DepreciationScheduleTest` (100.000.000 đồng, 36 tháng: 2.777.778 mỗi tháng, tháng cuối 2.777.770).

**5. Chặn khấu hao hai lần.** Mỗi dòng nhớ hao mòn lũy kế của thẻ lúc tính (`accumulated_before`). Lúc trình và lúc duyệt (dưới khóa thẻ) hao mòn hiện tại của thẻ phải bằng số đó, nếu không là 409 `MEP-ACC-DEPRECIATION-STALE`; kế toán trả chứng từ về nháp và tính lại. Tháng sau chứng từ tháng trước tính khi tháng trước chưa ghi sổ, hoặc hai chứng từ cùng tháng, đều gặp lỗi này thay vì cộng hao mòn hai lần. Chứng từ còn hiệu lực của tháng (kể cả nháp) chặn lập chứng từ thứ hai cho tháng đó (422 `MEP-ACC-DEPRECIATION-INVALID`, kiểm dưới khóa advisory `acc.depreciation_run`); lập cho tháng không có thẻ nào đến hạn cũng là lỗi này.

**6. Đảo.** `POST …/{id}/reverse` lập phiếu đảo nháp của chứng từ khấu hao đã ghi sổ (như phiếu kế toán, ADR 0032): cùng dòng, `accumulated_before` bằng số trước cộng khấu hao của chứng từ gốc, bút toán đổi bên theo đúng thứ tự gộp. Ghi sổ phiếu đảo trừ hao mòn khỏi thẻ. Chỉ đảo được khi thẻ còn đúng số lúc đảo, tức đảo theo thứ tự ngược (tháng mới nhất trước). Duyệt phiếu đảo bắt đăng nhập hai lớp ở mọi cấp (`StepUp.require()`, ADR 0023) vì không có quyền riêng cho việc đảo. Sau khi phiếu đảo ghi sổ, tháng đó lập lại được.

**7. Quyền.** `accounting.fixed-asset:read|update`, `accounting.asset-acquisition:read|create|approve`, `accounting.depreciation:read|create|approve`. Không nhạy cảm, không MFA (trừ duyệt phiếu đảo khấu hao như trên). Vai trò mẫu: Kế toán viên giữ `read`, `update` và `create`; Kế toán trưởng giữ `read` và `approve`. Cả hai chứng từ cùng chặn khóa kỳ khi còn chứng từ chưa ghi sổ có ngày trong kỳ (`PeriodCloseCheck`).

**8. Điều chưa làm ở lát này** (chủ ý, ghi để lát sau hoặc ADR sau xử lý):

- **Khung thời gian sử dụng theo luật** (khung khấu hao tối thiểu và tối đa theo nhóm tài sản): chưa có con số đã đối chiếu văn bản gốc nên không nạp vào `plt.legal_param` và không kiểm; số tháng chỉ bị giới hạn 1–1200. Làm khi có văn bản (quy tắc không viết cứng số pháp lý, ADR 0006).
- **Đảo chứng từ ghi tăng**: chưa có. Ghi tăng sai thì xử lý bằng phiếu kế toán điều chỉnh, hoặc bằng chứng từ thanh lý FA-DISP của lát sau.
- **Thanh lý, nhượng bán, điều chuyển, đánh giá lại**: chưa có.
- **Đóng hóa đơn nhà cung cấp bằng phiếu chi FIN-PAY** cho chứng từ loại `ASSET_ACQUISITION`: phiếu chi hiện chỉ chỉ đích danh `JOURNAL_VOUCHER`; khoản 331 của chứng từ ghi tăng khớp tay (ADR 0034) cho đến khi mở rộng danh sách loại chứng từ của phiếu chi.
- **Nạp tài sản đầu kỳ** (mục 11): sẽ dùng chính chứng từ ghi tăng kèm hao mòn lũy kế, ở việc số dư đầu kỳ.
- **Ngày đưa vào sử dụng so với ngày chứng từ ghi tăng**: lịch khấu hao chỉ dựa vào ngày đưa vào sử dụng, không bị chặn bởi ngày chứng từ ghi tăng. Ghi tăng muộn cho tài sản đã dùng từ lâu thì lần chạy đầu bù khấu hao nhiều tháng vào một kỳ, và có thể chạy khấu hao một tháng đã qua trước khi chứng từ ghi tăng ghi sổ (Có 214 trước Nợ 211, khi kỳ còn mở). Chấp nhận ở lát này; xem lại khi làm nạp tài sản đầu kỳ (mục 11) hoặc khi `mep-accounting-expert` chốt cách xử lý.
- **Tài khoản hao mòn và chi phí**: kiểm hạch toán được bằng một bút toán thử lúc trình và lúc duyệt ghi tăng (thẻ không có đường sửa tài khoản hao mòn, nên sai là hỏng mọi lần chạy khấu hao sau).
- **Khấu hao các phương pháp khác** (số dư giảm dần, theo sản lượng) và **thẻ có nhiều thành phần**.

## Hệ quả

- Tenant đã có phải giao tay quyền `accounting.fixed-asset:*`, `accounting.asset-acquisition:*`, `accounting.depreciation:*`; tenant khởi tạo mới nhận từ vai trò mẫu. Không có quy tắc hạch toán hay loại sự kiện outbox mới nên không cần dừng core-worker khi triển khai.
- Hạch toán TSCĐ không qua `acc.posting_rule`: số hiệu tài khoản do người lập chứng từ chọn (kiểm theo nhóm số hiệu) và nằm trên thẻ, giống phiếu kế toán. Nếu sau này mua hàng (GĐ 2) cần sinh ghi tăng tự động thì thêm sự kiện FA-ACQ và handler, dùng lại thẻ và công thức ở đây.
- Chạy khấu hao đọc mọi thẻ của tenant trong một transaction và khóa chúng khi duyệt; đủ cho vài nghìn thẻ, đo lại và chia lô nếu một tenant có số thẻ lớn hơn nhiều.
- Chứng từ khấu hao một tháng gộp mọi bộ phận vào một chứng từ; tách theo đơn vị (một chứng từ mỗi pháp nhân) làm khi có tenant nhiều pháp nhân dùng chung thẻ.
