# ADR 0041: Ngoại tệ, tỷ giá và đánh giá lại số dư ngoại tệ ACC-FX

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-22
- **Liên quan:** [mục 3](../spec/03-du-lieu-chu.md), [mục 4](../spec/04-quy-trinh.md) (bước 4 của 4.5), [mục 6](../spec/06-hach-toan.md), [mục 11](../spec/11-so-du-dau-ky.md), ADR 0015, ADR 0029, ADR 0032, ADR 0034, ADR 0040

## Bối cảnh

Lát 4 (cuối) của việc "Thuế GTGT, TSCĐ và khấu hao, chi phí chờ phân bổ, đánh giá ngoại tệ" (GĐ 1) và là điểm chưa chốt "Scale ngoại tệ và tỷ giá" của `.claude/CLAUDE.md`. Đặc tả chỉ nói ba điều: mục 3 liệt kê "Tiền tệ và tỷ giá" là dữ liệu chủ dùng chung (do Tài chính hoặc Bán hàng làm chủ), mục 4.5 bước 4 "Đánh giá lại số dư ngoại tệ (ACC-FX)" nằm trong chạy cuối kỳ, mục 6 có dòng "ACC-FX: Nợ 413 / Có 515 hoặc 635, kết chuyển chênh lệch sau khi đánh giá lại". ADR 0015 đã để ngỏ scale của tiền ngoại tệ và tỷ giá.

Hiện trạng code: **không có khái niệm tiền tệ nào**. Sổ cái `acc.journal_line` chỉ có `debit`/`credit` là VND `numeric(19,0)`; công nợ mở `acc.open_item` (ADR 0034) chỉ có VND; quỹ, phiếu thu, phiếu chi, sao kê đều VND. Danh mục TT99 đã nạp có 413, 515, 635 là tài khoản cấp 1 và không có tài khoản con của 413. Ràng buộc kiến trúc: `accounting` chỉ phụ thuộc `platform`, `masterdata` và `events` của các module nghiệp vụ, nên tiền tệ và tỷ giá mà `accounting` cần đọc phải nằm ở `masterdata` (hoặc `platform`), không ở `finance`. ACC-FX không có gì để đánh giá lại nếu sổ cái chưa giữ được số tiền ngoại tệ, nên ADR này phải chốt cả chỗ giữ ngoại tệ lẫn cách đánh giá lại.

Các điều về nội dung pháp lý (tỷ giá nào dùng cho khoản nào, có giữ 413 đến cuối năm hay không) **tôi chưa đối chiếu được với văn bản gốc của Thông tư 99 và chuẩn mực kế toán**: ADR ghi giả định ở mục "Đã chốt" bên dưới; người dùng đã đồng ý theo khuyến nghị (2026-12-22) nhưng **kế toán vẫn nên đối chiếu điểm 2 và 3 với văn bản gốc** trước khi chạy ACC-FX với số liệu thật.

## Quyết định

Làm theo ba bước, mỗi bước một commit: 4a dữ liệu chủ tiền tệ và tỷ giá; 4b chiều ngoại tệ của sổ cái và phiếu kế toán; 4c chứng từ đánh giá lại ACC-FX.

**1. Tiền tệ và tỷ giá là dữ liệu chủ của tenant ở `md`.**

- `md.currency`: mã ISO 4217 ba chữ cái (`USD`), tên, `minor_units` (số chữ số thập phân của loại tiền, 0–3: USD 2, JPY 0), trạng thái `ACTIVE`/`INACTIVE`. Chỉ có **ngoại tệ**; VND là đồng tiền ghi sổ cố định của mọi tenant, không có dòng và không đổi được. Không xóa, ngừng dùng như dữ liệu chủ khác (ADR 0028).
- `md.exchange_rate`: `(tenant, currency, rate_date, buy_rate, sell_rate)`, chỉ thêm (không sửa, không xóa; nhập sai thì thêm dòng mới cùng ngày, dòng ghi sau thay dòng trước như ADR 0027: thứ tự bằng cột identity `seq`, không bằng id UUID v7, vì nhiều bản core-api có đồng hồ lệch nhau). Tra bằng `MasterDataApi.exchangeRate(mã, ngày)` (trả cả giá mua lẫn giá bán, đọc được cả ngoại tệ đã ngừng dùng): dòng có `rate_date` lớn nhất không sau ngày hỏi; không có thì `MEP-MD-EXCHANGE-RATE-NOT-FOUND` 422, **không có tỷ giá mặc định**. Tỷ giá do kế toán nhập tay và gắn `@AuditTrail`; việc lấy tỷ giá tự động từ ngân hàng qua `mep-integration` là việc sau.
- Tỷ giá phụ thuộc ngân hàng mà doanh nghiệp chọn nên là dữ liệu của tenant, không phải tham số pháp lý dùng chung (`plt.legal_param`, ADR 0027).

**2. Cách yết, scale và làm tròn.**

- Tỷ giá là số **VND cho một đơn vị ngoại tệ** (yết giá trực tiếp), scale 4 (`numeric(19,4)`, `Amounts.EXCHANGE_RATE_SCALE`). Mọi ngoại tệ đều có tỷ giá trực tiếp với VND; chưa hỗ trợ tỷ giá chéo giữa hai ngoại tệ. Scale 4 đủ cho mọi giá yết (USD, JPY, KRW, IDR) và cùng scale với đơn giá (ADR 0015).
- Số tiền ngoại tệ lưu `numeric(19,4)`, nhưng dịch vụ làm tròn `HALF_UP` về `minor_units` của loại tiền (`Amounts.foreign(value, minorUnits)`); số có nhiều chữ số thập phân hơn loại tiền cho phép bị từ chối ở dữ liệu vào, không tự cắt.
- Quy đổi VND = `Amounts.vnd(số ngoại tệ × tỷ giá)`, làm tròn **một lần ở cuối** (ADR 0015); không làm tròn tỷ giá hay số ngoại tệ trung gian. `ROUNDING_ONLY_IN_AMOUNTS` vẫn áp dụng: hai hàm mới đặt trong `Amounts`.

**3. Sổ cái mang chiều ngoại tệ.** Thêm ba cột **có thể trống** vào `acc.journal_line` (bảng chỉ thêm; thêm cột không đụng trigger chặn sửa): `currency char(3)`, `fx_amount numeric(19,4)`, `fx_rate numeric(19,4)`. Cả ba cùng trống (dòng VND như trước) hoặc cùng có; cột `debit`/`credit` vẫn là VND và là nguồn của mọi số dư, cân Nợ = Có vẫn tính bằng VND. `LedgerLine` có thêm ba trường tùy chọn và `GeneralLedger.post`/`check`/`problemsOf` kiểm: tiền tệ tồn tại và đang dùng, số ngoại tệ đúng số lẻ của loại tiền, và VND của dòng bằng `Amounts.vnd(fx_amount × fx_rate)` (tỷ giá trên dòng là tỷ giá thực tế của giao dịch, không phải tỷ giá đánh giá lại). Hai ngoại lệ có chủ ý: (a) dòng điều chỉnh của chứng từ ACC-FX mang `currency` và `fx_rate` nhưng `fx_amount = 0` (VND thay đổi mà số ngoại tệ không đổi); (b) bút toán đảo là ảnh đổi bên của bút toán gốc, kể cả ba cột. Số dư ngoại tệ của một tài khoản theo từng loại tiền là tổng ± `fx_amount` của các dòng cùng `currency`; số dư VND tương ứng là tổng `debit − credit` của chính các dòng đó (dòng VND thuần không `currency` không lẫn vào), nên một tài khoản chứa nhiều loại tiền vẫn tách được từng loại.

**4. Nơi nhập số liệu ngoại tệ trong GĐ 1 chỉ là phiếu kế toán.** `acc.journal_voucher_line` thêm cùng ba cột tùy chọn (ngoại tệ, số ngoại tệ, tỷ giá; VND của dòng do hệ thống tính từ hai số kia, không nhận từ người nhập). Đó là chỗ nhập số dư ngoại tệ đầu kỳ (mục 11) và bút toán điều chỉnh thủ công. Quỹ và phiếu thu, phiếu chi ngoại tệ (`finance`), công nợ mở 131/331 theo ngoại tệ, hóa đơn bán và mua ngoại tệ (GĐ 2) **chưa làm**: dòng 131/331 mang ngoại tệ bị từ chối `422 MEP-ACC-FX-NOT-SUPPORTED`, vì `acc.open_item` chỉ có VND và tổng khoản mở theo đối tượng phải bằng số dư sổ cái (ADR 0034). Khi sales, purchasing làm chứng từ ngoại tệ thì thêm ADR riêng cho công nợ mở ngoại tệ.

**5. Chứng từ đánh giá lại ACC-FX `acc.fx_revaluation_run`**, cùng khuôn với khấu trừ GTGT (ADR 0040): chứng từ chạy tháng do người dùng lập có duyệt (loại `FX_REVALUATION_RUN`, số `DGNT-…`, `R10`, `FULL`, luồng theo tổng chênh lệch tuyệt đối), hệ thống tính dòng, không qua `acc.posting_rule` hay outbox.

- **Tính dòng** từ số dư sổ cái lũy kế đến cuối tháng, theo từng cặp (tài khoản, loại tiền) có số dư ngoại tệ khác 0: VND đánh giá lại = `Amounts.vnd(số dư ngoại tệ × tỷ giá cuối tháng)`; chênh lệch = VND đánh giá lại − VND sổ sách. Tỷ giá cuối tháng là dòng gần nhất không sau ngày cuối tháng; tài khoản dư Nợ (tài sản) dùng giá **mua**, dư Có (nợ phải trả) dùng giá **bán** (giả định ở mục "Cần xác nhận"). Chỉ đánh giá lại các khoản mục tiền tệ có ngoại tệ trong sổ cái, tức tài khoản có dòng mang `currency`; hàng tồn kho, TSCĐ, chi phí trả trước không bao giờ có dòng ngoại tệ nên không bị đánh giá lại.
- **Bút toán** một chứng từ gồm hai phần: (a) mỗi cặp có chênh lệch ghi Nợ tài khoản / Có 413 khi VND tăng, Nợ 413 / Có tài khoản khi VND giảm (dòng điều chỉnh mang `currency`, `fx_rate`, `fx_amount = 0`); (b) kết chuyển số dư ròng của 413 phát sinh trong chứng từ: Nợ 413 / Có 515 khi lãi, Nợ 635 / Có 413 khi lỗ, nên 413 về 0 sau mỗi lần chạy theo dòng của mục 6.
- **Thứ tự tháng, chống tính hai lần, đảo, MFA, khóa**: như ADR 0040 mục 4–6: mỗi tháng một chứng từ còn hiệu lực, không lập, trình, duyệt hay đảo chứng từ của một tháng khi tháng sau đã có chứng từ còn hiệu lực (`422 MEP-ACC-FX-REVALUATION-INVALID`), số tính lại từ sổ cái phải trùng chứng từ lúc trình và duyệt (`409 MEP-ACC-FX-REVALUATION-STALE`, `POST …/recalculate`), duyệt cấp cuối lấy khóa độc quyền cây tài khoản, phiếu đảo ghi đúng ngày chứng từ gốc và duyệt cần MFA (`StepUp.require()`). Chạy lần sau tự đúng vì VND sổ sách đã bằng VND đánh giá lại của lần trước: chỉ còn chênh lệch do phát sinh mới và do đổi tỷ giá.
- Thiếu tỷ giá cuối tháng của một loại tiền đang có số dư là `422 MEP-MD-EXCHANGE-RATE-NOT-FOUND` (không bỏ qua im lặng loại tiền đó). Không có cặp nào chênh lệch thì `MEP-ACC-FX-REVALUATION-INVALID`.
- Mỗi dòng của chứng từ ACC-FX chép `seq` và hai giá trị của dòng tỷ giá đã dùng, để `recalculate` và kiểm toán so lại được: tỷ giá chỉ thêm nhưng có thể được thêm lùi ngày sau khi chứng từ đã duyệt, và bảng tỷ giá lúc đó không còn khớp số đã đánh giá lại.

**6. Quyền** (không nhạy cảm; tenant đã có phải giao tay): `masterdata.currency:read|create|update`, `masterdata.exchange-rate:read|create`, `accounting.fx-revaluation:read|create|approve`. Vai trò mẫu: Quản trị doanh nghiệp có đủ năm quyền `masterdata.currency:*` và `masterdata.exchange-rate:*`; Kế toán viên đọc ngoại tệ, đọc và nhập tỷ giá; Kế toán trưởng thêm quyền tạo và sửa ngoại tệ (hai chức năng `masterdata.*` không có bước duyệt). Với `accounting.fx-revaluation`, kế toán viên đọc và lập, kế toán trưởng đọc và duyệt (như ADR 0040).

**Phương án đã loại:**

- *Chỉ làm ACC-FX trên số dư VND đã có.* Không có số ngoại tệ nào trong sổ cái thì không có gì để đánh giá lại.
- *Bảng số dư ngoại tệ riêng bên ngoài sổ cái.* Hai nguồn sự thật, dễ lệch; chiều ngoại tệ trên chính dòng sổ cái giữ một nguồn và cho phép đối chiếu.
- *Mỗi loại tiền một tài khoản chi tiết* (11221 USD, 11222 EUR). Hợp với sổ tay nhưng buộc người dùng mở tài khoản theo loại tiền, và không tách được theo đối tượng công nợ khi làm 131/331; vẫn dùng được ở dạng bổ sung vì cặp (tài khoản, loại tiền) tách theo cột `currency`.
- *Đặt tiền tệ và tỷ giá ở `finance`.* `accounting` không được gọi `finance` (vòng phụ thuộc, ADR 0003), nên sẽ phải đảo phụ thuộc chỉ để đọc tỷ giá.
- *Tỷ giá là tham số pháp lý dùng chung.* Mỗi doanh nghiệp dùng tỷ giá của ngân hàng mình giao dịch.

## Đã chốt (người dùng đồng ý theo khuyến nghị, 2026-12-22)

1. **Phạm vi lát 4 mỏng:** chỉ phiếu kế toán mang được ngoại tệ; quỹ, phiếu thu và chi, công nợ 131/331 và hóa đơn ngoại tệ để GĐ 2 trở đi. Lý do: các chứng từ đó chưa có tiền tệ nào và 131/331 cần thiết kế công nợ mở ngoại tệ riêng. Đổi lại ACC-FX trong GĐ 1 chủ yếu chứng minh cơ chế, ít khi chạy với số liệu thật.
2. **Kết chuyển 413 ngay hằng tháng** vào 515/635 (đúng dòng ACC-FX ở mục 6). Chưa đối chiếu TT99: nếu văn bản gốc buộc giữ số dư 413 đến cuối năm tài chính thì đổi thành ADR mới.
3. **Giá mua cho tài sản, giá bán cho nợ phải trả**, theo thông lệ chuẩn mực kế toán về ảnh hưởng của thay đổi tỷ giá (chưa đối chiếu văn bản gốc).
4. **Tỷ giá nhập tay không cần duyệt**, chỉ ghi nhật ký thay đổi (`@AuditTrail`); quyền `masterdata.exchange-rate:create` đủ.

## Cập nhật 2026-12-22 (bước 4b, sau review)

- **Kiểu cột thực tế:** `currency varchar(3)` (kèm check `^[A-Z]{3}$`, khác VND), `fx_amount numeric(19,3)` (scale 3 là số lẻ lớn nhất của `minor_units`), `fx_rate numeric(19,4)`.
- **VND do người lập gửi, sổ cái kiểm:** thân dòng phiếu kế toán vẫn gửi `debit`/`credit` (VND) cùng `currency`, `fxAmount`, `fxRate`; `GeneralLedger` từ chối khi VND lệch `Amounts.vndOfForeign(fxAmount, fxRate)`. Làm vậy để số VND hiện trên phiếu là số người duyệt thấy và duyệt, không bị hệ thống đổi lúc ghi sổ; thay cho câu "VND do hệ thống tính" ở mục 4.
- **`fx_amount` = 0 không nhận ở 4b:** nếu nhận, phiếu tay nhập được VND tùy ý cho một cặp (tài khoản, ngoại tệ) mà không đổi số ngoại tệ, tức tự đánh giá lại ngoài kiểm soát của ACC-FX. `GeneralLedger` chỉ nhận số ngoại tệ dương; ràng buộc database cho phép 0 để bước 4c mở đường riêng (cờ do chính chứng từ ACC-FX đặt) cho dòng điều chỉnh.
- **Tài khoản được đánh giá lại:** dòng ngoại tệ có thể gắn vào tài khoản bất kỳ (trừ 131/331) vì chiều này chỉ mô tả giá trị gốc; ACC-FX (4c) chỉ đánh giá lại theo danh sách số hiệu khoản mục tiền tệ, danh sách đó chốt ở 4c cùng ý kiến chuyên môn kế toán, nên dòng ngoại tệ trên hàng tồn kho, TSCĐ, chi phí trả trước không bị đánh giá lại.
- **Mã băm:** `contentForHash` của dòng phiếu chỉ thêm `currency`, `fxAmount`, `fxRate` khi dòng có ngoại tệ, để băm của phiếu VND đã ghi sổ không đổi.

## Hệ quả

- `Amounts` thêm `EXCHANGE_RATE_SCALE` và hàm `foreign`; `acc.journal_line` và `acc.journal_voucher_line` thêm ba cột (migration thêm cột, không sửa migration cũ); `GeneralLedger` kiểm thêm chiều ngoại tệ; `MasterDataApi` thêm `usableCurrency` (ngoại tệ đang dùng), `currency` (mọi trạng thái, cho bút toán đảo và đánh giá lại loại tiền đã ngừng dùng) và `exchangeRate`; `ModularityTests` giữ nguyên chiều phụ thuộc.
- Số dư của tài khoản tiền tệ có hai con số (VND và ngoại tệ theo từng loại tiền); báo cáo tài chính vẫn VND, bản chi tiết ngoại tệ là việc sau.
- Chênh lệch tỷ giá **thực hiện** (khi thu, trả một khoản ngoại tệ ở tỷ giá khác tỷ giá ghi sổ, tính theo giá bình quân gia quyền của số dư) thuộc chứng từ thu chi và hóa đơn ngoại tệ sau này; ACC-FX chỉ xử lý chênh lệch **chưa thực hiện** cuối tháng.
- Số dư đầu kỳ có ngoại tệ (mục 11) nạp bằng phiếu kế toán mang ngoại tệ của quyết định 4; công cụ nhập hàng loạt cho loại dữ liệu này làm cùng đợt số dư đầu kỳ.
- Ngừng dùng một ngoại tệ không bị chặn (số dư nằm ở sổ cái, `masterdata` không thấy): loại tiền ngừng dùng không nhận thêm tỷ giá hay dòng mới, nhưng đảo bút toán và đánh giá lại số dư còn lại vẫn đọc được nó qua `MasterDataApi.currency` và `exchangeRate`. Muốn hoàn tác ngừng dùng thì `PUT` lại `ACTIVE`.
- Xem lại khi: làm công nợ mở ngoại tệ (GĐ 2), thêm tỷ giá chéo, hoặc kế toán đối chiếu TT99 cho khác điều giả định 2 hay 3 ở mục "Đã chốt".
