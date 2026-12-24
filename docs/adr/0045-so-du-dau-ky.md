# ADR 0045: Số dư đầu kỳ: một chứng từ, nạp bằng khung nhập, ghi sổ khi duyệt

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-23
- **Liên quan:** mục 11.2 (quy trình 5 bước), mục 5 (phân hệ kế toán), ADR 0030 (nhập danh mục hàng loạt), ADR 0032 (sổ cái), ADR 0034 (công nợ mở), ADR 0038 (TSCĐ), ADR 0039 (TK 242), ADR 0043 (báo cáo tài chính), việc 8 GĐ 1

## Bối cảnh

Mục 11.2 mô tả năm bước chuyển số dư từ phần mềm cũ:

1. chốt ngày chuyển đổi;
2. nhập số dư theo mẫu;
3. đối chiếu tổng với chi tiết;
4. Kế toán trưởng duyệt;
5. khóa.

Cần nhập số dư sổ cái, tiền, công nợ theo từng hóa đơn còn mở, thẻ TSCĐ và thẻ chi phí chờ phân bổ. Sổ cái chỉ thêm (ADR 0032), công nợ mở chỉ sinh từ dòng sổ cái 131/331 (ADR 0034), thẻ TSCĐ và 242 chỉ sinh từ chứng từ ghi tăng, ghi nhận (ADR 0038, 0039). Vì vậy số dư đầu kỳ phải đi qua cùng các cửa đó, không ghi thẳng vào bảng.

## Quyết định

Người dùng chọn bốn phương án khuyến nghị ngày 2026-12-22.

1. **Một chứng từ `OPENING_BALANCE`** (`acc.opening_balance`, số `SDDK-…`, `R10`, tách nhiệm `FULL`, luồng theo tổng Nợ; `vn.mep.accounting.internal.opening`, `/api/opening-balances`).
   - Mỗi tenant tối đa một chứng từ (chỉ mục duy nhất theo tenant).
   - Bốn bảng dòng: số dư tài khoản, công nợ theo hóa đơn, thẻ TSCĐ, thẻ 242.
   - Còn nháp thì nạp, sửa (nạp lại) và đối chiếu; xóa nháp để làm lại từ đầu.
   - Trình: kiểm dạng, đối chiếu, kiểm như lúc ghi sổ, mã thẻ chưa dùng.
   - Duyệt cấp cuối thì trong cùng transaction (khóa độc quyền `ACCOUNT_TREE`):
     - kiểm lại như lúc trình;
     - ghi **một** bút toán nguồn `OPENING` ngày chuyển đổi qua `GeneralLedger.post`;
     - tạo thẻ TSCĐ và thẻ 242;
     - `markPosted`.
   - Không có phiếu đảo: sau khi ghi sổ chỉ điều chỉnh bằng phiếu kế toán có duyệt. Chỉ mục duy nhất `journal_entry_opening_uq` giữ mỗi tenant một bút toán `OPENING`.
2. **Nạp bằng khung nhập** (ADR 0030), bốn loại `ImportTarget`: `OPENING_ACCOUNT`, `OPENING_OPEN_ITEM`, `OPENING_FIXED_ASSET`, `OPENING_DEFERRED_EXPENSE`.
   - Quyền tạo là `accounting.opening-balance:create`; chỉ người đã tải tệp lên mới ghi được lô.
   - Ghi một lô thì **thay cả phần tương ứng** của chứng từ nháp: nạp gốc bằng `PESSIMISTIC_FORCE_INCREMENT`, xóa dòng cũ, flush, thêm dòng mới.
   - Đối tượng, đơn vị tra theo mã (`MasterDataApi.customerIdByCode`/`supplierIdByCode`, `OrgUnitDirectory.idByCode`).
   - Ngày dạng `yyyy-mm-dd`; số tiền là số VND nguyên không dấu phân cách.
3. **Ngày chuyển đổi là ngày đầu tháng; chỉ tài khoản loại 1–4.**
   - Lập chứng từ bị từ chối khi sổ cái đã có bút toán trước ngày đó.
   - Khi đã có bút toán `OPENING`, `GeneralLedger.check` từ chối mọi bút toán trước ngày chuyển đổi (`422 MEP-ACC-ENTRY-BEFORE-OPENING`).
   - Báo cáo coi bút toán `OPENING` ngày D là số **cuối ngày D − 1**: số dư đầu năm của B01, phần 4212 chuyển sang (421a) và số dư tiền đầu kỳ của B03 không cộng hai lần, và bút toán này không vào phát sinh của B02.
4. **Đối chiếu** (`OpeningReconciliation`; lệch thì `422 MEP-ACC-OPENING-BALANCE-MISMATCH`, mỗi tài khoản lệch một dòng `errors[]`; xem ở `GET /api/opening-balances/{id}` trường `checks`):
   - tổng Nợ bằng tổng Có;
   - với từng tài khoản 131…/331…, tổng hóa đơn còn mở (Nợ trừ Có) bằng số dư tài khoản;
   - với từng tài khoản 211…/213…, tổng nguyên giá thẻ bằng số dư;
   - với 214…, tổng hao mòn thẻ bằng số dư bên Có;
   - với 242…, tổng số còn lại của thẻ bằng số dư.
5. **Bút toán:**
   - mỗi dòng số dư tài khoản một dòng sổ cái, **trừ** 131/331;
   - 131/331 thay bằng từng hóa đơn có đối tượng (tổng bằng nhau vì đối chiếu đã khớp), mỗi hóa đơn thành một khoản công nợ mở;
   - `LedgerPosting.lineOrigins` cho khoản mở mang số hóa đơn, ngày hóa đơn và hạn thanh toán thay vì số và ngày của chứng từ số dư.

   Thẻ không ghi sổ riêng: dòng 211/213/214/242 đã nằm trong bút toán.
6. **Thẻ TSCĐ đầu kỳ** (`FixedAsset.opening`): hao mòn của hệ thống cũ là **mốc** (cột `opening_accumulated`).
   - Khấu hao từ tháng chuyển đổi, chia đều nguyên giá trừ mốc cho số tháng còn lại; tháng cuối nhận phần dư.
   - Đảo khấu hao không xuống dưới mốc.
   - Thẻ 242 đầu kỳ là thẻ có tổng bằng số còn lại, phân bổ từ tháng chuyển đổi.
   - Lúc trình, tài khoản chi phí và bộ phận của thẻ được kiểm bằng một bút toán thử, nên thẻ tạo ra luôn khấu hao, phân bổ được.
7. Quyền `accounting.opening-balance:read|create|approve` (không nhạy cảm): vai trò mẫu Kế toán có `read`, `create`; Kế toán trưởng có `read`, `approve`. Tenant đã có phải giao tay. Mã lỗi: `MEP-ACC-OPENING-BALANCE-INVALID`, `MEP-ACC-OPENING-BALANCE-MISMATCH`, `MEP-ACC-ENTRY-BEFORE-OPENING`. `OpeningBalanceCloseCheck` chặn khóa kỳ chứa ngày chuyển đổi khi chứng từ chưa ghi sổ.

## Hệ quả

Được: số dư đầu kỳ đi qua đúng các cửa đã có (sổ cái, công nợ mở, thẻ), có duyệt, có đối chiếu, có lịch sử và mã băm như mọi chứng từ.

Giới hạn đã biết:

- **Chuyển đổi giữa năm:**
  - B02 lũy kế năm chỉ tính từ ngày chuyển đổi (phát sinh trước đó không có trong sổ);
  - cột "đầu năm" của B01 bằng số dư đầu kỳ chỉ khi ngày chuyển đổi là 01/01, ngược lại là 0;
  - các kỳ trước ngày chuyển đổi khóa rỗng theo thứ tự như thường.
- **Tiền theo quỹ** chưa đối chiếu được: quỹ `fin.cash_account` lưu số hiệu nhưng không có số dư riêng, nên chỉ đối chiếu theo tài khoản 111/112.
- **Chỉ VND:** số dư ngoại tệ (chiều ngoại tệ của dòng sổ cái) chưa nhập được; tenant có ngoại tệ nhập qua phiếu kế toán ngay sau ngày chuyển đổi.
- **TSCĐ:** chỉ thẻ 211/213 với hao mòn 2141/2143 có thẻ. 212, 217 và hao mòn 2142/2147 nhập ở số dư tài khoản nhưng không có thẻ (chưa có loại thẻ tương ứng).
- Tối đa 2000 dòng mỗi phần (`mep.imports.max-rows`).
- Bốn bảng dòng không gắn `@AuditTrail` vì nhập hàng nghìn dòng. Lịch sử của chứng từ có dòng `EDIT` theo người và mã băm khi ghi sổ.
- Mã băm lệch do khác scale sẽ bị báo nhầm (ADR 0044): nội dung băm dùng giá trị đã chuẩn hóa scale.
- **B01 và B03 của tháng trước ngày chuyển đổi không khớp nhau:** bút toán `OPENING` ngày D được coi là số cuối ngày D − 1, nên B01 cuối tháng D − 1 hiện số dư đầu kỳ, còn B03 cùng tháng không có dòng tiền và tiền cuối kỳ là 0. Báo cáo chính thức bắt đầu từ tháng của ngày chuyển đổi.
- **Sự kiện hạch toán có ngày chứng từ trước D** (chứng từ nghiệp vụ lập lùi ngày) thành dòng `ERROR` không thử lại được (`MEP-ACC-ENTRY-BEFORE-OPENING`), chỉ bỏ qua (`ignore`, MFA). Còn dòng đó thì kỳ của nó không khóa được (`PostingEventCloseCheck`), kể cả các kỳ rỗng trước D: bỏ qua dòng rồi lập phiếu kế toán ở ngày từ D trở đi.
- **Khoản mở đầu kỳ chỉ khớp tay:** mọi hóa đơn đầu kỳ cùng một chứng từ nguồn (`OPENING_BALANCE`, id chứng từ), trong khi phiếu thu và phiếu chi chỉ đích danh `JOURNAL_VOUCHER`. Nếu sau này cho phiếu đích danh `OPENING_BALANCE`, khớp `REFERENCE` sẽ trúng cả loạt hóa đơn: phải thêm khóa theo từng hóa đơn trước.
- **Số hóa đơn tối đa 30 ký tự**, bằng `acc.open_item.source_doc_no`.
- **Duyệt cấp cuối là một transaction lớn:** tới khoảng 4000 dòng sổ cái và 2000 khoản mở trong một `POST`. Chưa đo với bộ số liệu lớn.

Kế toán cần đối chiếu với TT99:

- cách chuyển số dư 4212 sang năm (hiện để kế toán tự kết chuyển 4212 → 4211);
- cách xử lý tiền ứng trước của khách hàng và nhà cung cấp nằm ở bên ngược của 131/331 (hiện là hóa đơn có số ở bên Có của 131).

## Cập nhật 2026-12-24: phần thứ năm, chi phí dở dang (GĐ 3 lát 6)

Chứng từ có thêm phần chi phí dở dang theo lệnh sản xuất: mẫu nhập `OPENING_WIP`, bảng `acc.opening_balance_wip_line`, mỗi lệnh đang làm đầu kỳ một dòng, chia nguyên vật liệu, nhân công, chung (thiết kế GĐ 3 mục 10).

- Đối chiếu thêm một vùng: tổng dở dang theo lệnh cộng giá trị bán thành phẩm của phiếu nhập tồn đầu kỳ đã ghi sổ phải bằng số dư 154.
- Bút toán `OPENING` tách dòng 154 theo lệnh, như 131 và 331 tách theo hóa đơn; phần không mang lệnh là bán thành phẩm trong kho.
- Tenant không có 154 thì không đổi gì; mã băm của chứng từ ghi sổ trước đó giữ nguyên.
- Tenant đã ghi sổ số dư đầu kỳ từ trước thì không thêm được phần này: ghi dở dang của lệnh bằng phiếu kế toán (dòng 154 mang lệnh). Phần đó vào giá thành như nguyên vật liệu.
