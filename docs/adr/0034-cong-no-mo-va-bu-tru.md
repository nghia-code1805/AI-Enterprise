# ADR 0034: Công nợ mở theo từng dòng 131/331, khớp đích danh hoặc bằng tay, chứng từ bù trừ riêng

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-15
- **Liên quan:** [mục 3](../spec/03-du-lieu-chu.md), [mục 4.5](../spec/04-quy-trinh.md), [mục 6](../spec/06-hach-toan.md), [mục 11](../spec/11-so-du-dau-ky.md), ADR 0008, ADR 0028, ADR 0032, ADR 0033

## Bối cảnh

Việc 3 của GĐ 1 là công nợ mở theo từng hóa đơn (`acc.open_item`) và bù trừ ACC-NET qua bảng liên kết. Đặc tả nói kết quả mà không nói cơ chế:

- Mục 6: SAL-INV "sinh một dòng công nợ mở cho hóa đơn"; FIN-RCV "đóng dòng công nợ mở của hóa đơn"; ACC-NET "đóng dòng công nợ mở ở cả hai bên".
- Mục 11.1: công nợ đầu kỳ nhập theo từng hóa đơn còn mở; tổng theo đối tượng phải bằng số dư 131, 331.
- Mục 3: bù trừ lấy số nhỏ hơn giữa phải thu và phải trả của cặp đã liên kết, kèm biên bản đối chiếu.

Ba điểm phải chốt:

1. **Khoản mở sinh từ đâu?** Hóa đơn bán, mua chỉ có ở GĐ 2, nhưng 131/331 đã ghi được từ GĐ 1 (phiếu kế toán, thu chi, số dư đầu kỳ, bút toán đảo). Nếu chỉ hóa đơn sinh khoản mở thì tiền khách trả trước hay thu chưa rõ hóa đơn không có chỗ đứng, và phiếu kế toán điều chỉnh 131 làm chi tiết lệch sổ cái.
2. **Đóng (khớp) thế nào?** Outbox không giữ thứ tự: sự kiện thu tiền có thể tới trước sự kiện hóa đơn mà nó trả.
3. **Bù trừ lập bằng gì?**

## Quyết định

Người dùng chọn cả bốn khuyến nghị (2026-12-15), chia việc 3 làm ba lát, mỗi lát một commit: lát 1 là liên kết bù trừ (ADR 0028, mục "Cập nhật 2026-12-15"), lát 2 là khoản mở và khớp, lát 3 là chứng từ bù trừ.

**1. Mọi dòng sổ cái trên 131 hoặc 331 là một khoản mở.** `GeneralLedger.post` (cửa ghi duy nhất, ADR 0032) tạo một dòng `acc.open_item` cho mỗi dòng bút toán có tài khoản cấp 1 (`system_code`) là `131` hoặc `331`, cùng transaction:

- Dòng 131 bắt buộc có đối tượng khách hàng; dòng 331 bắt buộc có đối tượng nhà cung cấp (`422 MEP-ACC-PARTNER-REQUIRED`, theo dòng). Đây là quy tắc ADR 0032 đã hẹn đi cùng công nợ mở. Riêng bút toán đảo không bị buộc: nó là ảnh của bút toán gốc, và bút toán ghi trước quy tắc này có thể không có đối tượng; dòng không có đối tượng thì không sinh khoản mở.
- Khoản mở mang bên (`DEBIT`/`CREDIT`), số tiền gốc và **số còn mở**, tài khoản chi tiết, đối tượng, đơn vị, ngày chứng từ, hạn thanh toán (`dueDate` của bút toán, có thể trống), chứng từ nguồn (loại, id, số) và, nếu dòng chỉ đích danh, chứng từ mà nó đóng.
- Nợ 131 là phải thu; Có 131 là tiền khách trả trước hoặc đã thu mà chưa khớp. Tương tự với 331 theo chiều ngược lại. Tổng số còn mở theo (tài khoản, đối tượng), Nợ trừ Có, bằng số dư sổ cái của cặp đó: khớp không đổi số dư, chỉ đổi phần chi tiết.
- Chỉ hai tài khoản này. Thêm tài khoản theo dõi theo khoản mở (1388, 3388, 141…) là quyết định sau, khi có nghiệp vụ cần.

**2. Khớp đích danh, hoặc bằng tay; không tự khớp ngầm.** Một lần khớp (`acc.clearing` + `acc.clearing_line`) nối các khoản mở **cùng tài khoản chi tiết và cùng đối tượng**, tổng phần khớp bên Nợ bằng tổng bên Có, mỗi phần không vượt số còn mở; mỗi khoản giảm số còn mở tương ứng, về 0 thì `CLEARED`. Khớp không ghi sổ cái nên không phụ thuộc kỳ mở hay khóa. Ba cách sinh:

- **Đích danh (`REFERENCE`):** dòng bút toán mang tham chiếu "đóng chứng từ X" (`LedgerLine.settles`; với sự kiện, cột `settle_doc_type` + `settle_doc_field` của `acc.posting_rule_line`). Khi ghi, khoản mở của dòng đó khớp với các khoản bên kia, cùng tài khoản và đối tượng, có chứng từ nguồn là X (hạn sớm trước). Ngược lại, khi khoản mở của chứng từ X được ghi sau, nó khớp với các khoản bên kia đang chỉ đích danh X. Nhờ vậy thứ tự sự kiện không quan trọng. Phần thừa nằm lại làm khoản mở (trả trước, trả thừa).
- **Đảo (`REVERSAL`):** khoản mở của bút toán đảo khớp với khoản mở tương ứng của bút toán gốc nếu còn mở; đã khớp hết rồi (hóa đơn đã thu) thì nằm lại để kế toán xử lý.
- **Tay (`MANUAL`):** kế toán chọn các khoản và số tiền ở `POST /api/open-item-clearings`.

Khớp sai được hủy (`POST /api/open-item-clearings/{id}/cancel`, lý do 10–500 ký tự, `If-Match`): số đã khớp trả về các khoản mở, lần khớp giữ lại ở trạng thái `CANCELLED`. Không hủy được lần khớp của chứng từ bù trừ (`NETTING`, lát 3): nó gắn với bút toán, sửa bằng phiếu đảo.

**3. Chứng từ bù trừ riêng (lát 3).** `acc.netting_voucher`, chứng từ có duyệt như phiếu kế toán: chỉ cho cặp đang có liên kết `ACTIVE` từ `effective_from` trở đi, chọn khoản mở hai bên, số bù trừ không vượt số nhỏ hơn giữa phải thu và phải trả, ghi số và ngày biên bản đối chiếu. Duyệt đủ cấp thì cùng transaction ghi Nợ 331 / Có 131 và khớp (`NETTING`). Chi tiết ghi ở mục "Cập nhật" của ADR này khi làm.

**Quyền:** `accounting.open-item:read` (xem khoản mở và lần khớp), `accounting.open-item:update` (khớp tay), `accounting.open-item:cancel` (hủy lần khớp); không nhạy cảm, không MFA.

**Đồng thời:** mọi thao tác trên công nợ mở (ghi sổ có dòng 131/331, khớp tay, hủy khớp) xếp hàng ở khóa advisory độc quyền theo đối tượng (`AccountingLocks.exclusiveRecord`, không gian khóa 64 bit riêng, lấy theo thứ tự id đối tượng), rồi mới khóa các khoản mở `FOR UPDATE` và kiểm số còn mở; khoản mở có `version` (ETag). Khớp tự động chạy trong transaction ghi sổ, nên bút toán và khớp cùng ghi hoặc cùng mất. Thứ tự khóa trong một transaction: cây tài khoản (chia sẻ khi ghi sổ) → kỳ (`FOR SHARE`) → đối tượng → khoản mở. Thao tác sẽ ghi sổ (chứng từ bù trừ của lát 3) không được giữ khóa đối tượng trước khi lấy khóa cây tài khoản, nếu không ghi sổ và mở tài khoản đồng thời thành vòng chờ (`40P01`). Lần khớp đã hủy là cuối (trigger `MEP08`); `mep_app` chỉ đổi được cột trạng thái hủy và dấu vết sửa của `acc.clearing`.

## Hệ quả

- Công nợ chi tiết luôn khớp sổ cái theo (tài khoản, đối tượng) mà không cần đối chiếu riêng; báo cáo tuổi nợ đọc thẳng `acc.open_item`.
- Mọi nguồn ghi 131/331 phải có đối tượng. Phiếu kế toán lập dòng 131/331 không đối tượng bị từ chối khi trình; sự kiện thiếu đối tượng vào hàng đợi lỗi.
- Bút toán 131/331 đã ghi trước đợt này (chỉ có ở dữ liệu dev, chưa có tenant thật) không có khoản mở; không nạp bù.
- Hạn thanh toán ở mức bút toán (một hóa đơn một bút toán). Số dư đầu kỳ theo từng hóa đơn (việc 9) ghi mỗi hóa đơn một bút toán, hoặc mở rộng hạn và số hóa đơn xuống mức dòng khi làm.
- Không có tự khớp theo tuổi nợ (FIFO): khoản thu không chỉ đích danh nằm lại cho kế toán khớp tay. Xem lại nếu khối lượng khớp tay quá lớn.
- `acc.posting_rule_line` có thêm hai cột chỉ đích danh; FIN-RCV, FIN-PAY và chứng từ bù trừ dùng chúng.

## Cập nhật 2026-12-15 (lát 3: chứng từ bù trừ ACC-NET)

- **Chứng từ.** `acc.netting_voucher` và `acc.netting_voucher_line` (`vn.mep.accounting.internal.netting`), loại `NETTING_VOUCHER`, số `BTCN-<năm>-<6 chữ số>` cấp khi duyệt, lưu `R10`, tách nhiệm `FULL`, chọn luồng duyệt theo số bù trừ. Đầu chứng từ có khách hàng, nhà cung cấp, số và ngày biên bản đối chiếu (ngày biên bản không sau ngày chứng từ). Mỗi dòng chọn một khoản mở và số bù trừ; loại đối tượng và tài khoản của dòng chép từ khoản mở lúc lập. API `/api/netting-vouchers` như phiếu kế toán (danh sách, xem, lập, `PUT` thay cả bộ dòng, xóa nháp, trình, duyệt, trả về, đảo, lịch sử); quyền `accounting.netting:read|create|approve` (không nhạy cảm, không MFA, giống `accounting.journal:*`). Kế toán viên mẫu có `read`, `create`; kế toán trưởng mẫu có `read`, `approve`.
- **Điều kiện.** Khách hàng và nhà cung cấp có liên kết `ACTIVE` với `effective_from` không sau ngày chứng từ (`MasterDataApi.customerSupplierLinked`, đọc `FOR SHARE`). Dòng là phải thu 131 bên Nợ của khách hàng hoặc phải trả 331 bên Có của nhà cung cấp, phát sinh không sau ngày chứng từ (bù trừ không đi trước hóa đơn, nếu không số dư cuối kỳ trước sai), mỗi khoản một dòng, số là VND nguyên dương không vượt số còn mở; có dòng ở cả hai bên và tổng hai bên bằng nhau; số bù trừ không vượt số nhỏ hơn giữa phải thu thuần và phải trả thuần của hai đối tượng (tổng số còn mở của các khoản phát sinh đến hết ngày chứng từ, trừ phần ứng trước). Sai là `422 MEP-ACC-NETTING-INVALID` kèm `errors[]`. Kiểm lúc lập, sửa và trình theo số còn mở hiện tại; lúc duyệt kiểm lại dưới khóa.
- **Ghi sổ.** Duyệt đủ cấp thì cùng transaction: kiểm lại liên kết, `GeneralLedger.post` một bút toán `MANUAL` (mỗi dòng chứng từ một dòng bút toán theo thứ tự: phải thu thì Có tài khoản 131 của khoản, phải trả thì Nợ tài khoản 331 của khoản, kèm đối tượng), `OpenItemBook.applyNetting` (khóa hai đối tượng sau khóa cây tài khoản và kỳ của bước ghi sổ, `FOR UPDATE` các khoản đã chọn, kiểm lại toàn bộ điều kiện với số dư không tính bút toán vừa ghi, rồi mỗi dòng một lần khớp `NETTING` giữa khoản mới của bút toán và khoản đã chọn), rồi `POSTED`. Khoản đã được khớp chỗ khác giữa lúc trình và lúc duyệt thì cả lần duyệt hỏng, chứng từ ở lại chờ duyệt, không cấp số. Hai lần duyệt đồng thời trên cùng khoản xếp hàng (bộ cấp số, khóa đối tượng): lần sau bị từ chối.
- **Đảo.** Không hủy lần khớp `NETTING` qua API (`MEP-ACC-CLEARING-INVALID-STATE`); sai thì `POST …/{id}/reverse` lập phiếu đảo nháp cùng dòng, đi hết vòng duyệt. Ghi sổ phiếu đảo dựng bút toán đổi bên với `reversal_of_id` là bút toán gốc; `OpenItemBook.posted` của bút toán đảo **hủy trước** các lần khớp `NETTING` còn hiệu lực của bút toán gốc (lý do "Đảo chứng từ bù trừ <số>"), trả số đã bù trừ về hóa đơn, rồi khớp `REVERSAL` khoản của bút toán đảo với khoản của bút toán gốc. Kết quả: hóa đơn mở lại đúng như trước khi bù trừ, lần khớp `NETTING` cũ ở `CANCELLED`. Vì vậy migration `V202612151056` thay ràng buộc `clearing_netting_ck` (lát 2 cấm hẳn `NETTING` ở `CANCELLED`) bằng điều kiện trong trigger `acc.guard_clearing_status()` (`MEP08`): lần khớp `NETTING` chỉ sang `CANCELLED` khi bút toán của nó đã có bút toán đảo, nên `mep_app` không tự hủy được bằng một câu `update`. Phiếu đảo không kiểm lại điều kiện bù trừ (đảo là đường sửa sai duy nhất).
- **Khóa kỳ.** `NettingVoucherCloseCheck` chặn khóa kỳ khi còn chứng từ bù trừ chưa ghi sổ có ngày trong kỳ.
- **Đính chính.** Gạch cuối của mục Hệ quả nói chứng từ bù trừ dùng hai cột chỉ đích danh của `acc.posting_rule_line`: không đúng. Chứng từ bù trừ do `accounting` tự ghi sổ (không qua sự kiện) và khớp bằng `OpenItemBook.applyNetting`; chỉ FIN-RCV, FIN-PAY dùng hai cột đó.

## Cập nhật 2026-12-17: duyệt phiếu đảo bù trừ cần MFA

Như phiếu kế toán: `NettingVoucherService.approve` đòi đăng nhập hai lớp ở mọi cấp khi chứng từ là phiếu đảo ([ADR 0023](0023-bat-buoc-mfa-theo-quyen.md), mục "Cập nhật 2026-12-17"). Chứng từ bù trừ thường vẫn duyệt bằng `accounting.netting:approve` không MFA.

## Cập nhật 2026-12-31: chỉ đích danh một khoản mở

Mọi hóa đơn của số dư đầu kỳ dùng chung một id chứng từ, nên "đóng công nợ của chứng từ X" không nói được là hóa đơn nào. Dòng bút toán nay chỉ đích danh được **đúng một khoản mở**: loại `OPEN_ITEM`, id là id của `acc.open_item`. Khớp và gỡ khớp khi đảo đi cùng đường với `REFERENCE`, chỉ khác điều kiện tìm.

- Loại có chứng từ riêng (phiếu kế toán, hóa đơn bán, hóa đơn mua, phiếu thu, hàng trả lại, chứng từ giảm công nợ) vẫn đóng **theo chứng từ**, vì chuỗi hóa đơn thay thế (ADR 0069) và chứng từ vào sổ sau đều dựa vào id chứng từ.
- Mọi nguồn khác (nợ đầu kỳ, ghi tăng tài sản, ghi nhận 242, tiền trả trước) đóng bằng `OPEN_ITEM`.
- Phiếu thu, phiếu chi trả kèm loại, số, ngày của chứng từ gốc ở mỗi dòng `OPEN_ITEM` (cổng `PartnerBalances.sourcesOf`), vì id của khoản mở không nói gì với người duyệt.

## Cập nhật 2026-12-31: công nợ theo đối tác và tuổi nợ

`GET /api/open-items/by-partner` gom khoản còn mở theo khách hàng hoặc nhà cung cấp, tính lúc xem, tới hôm nay (giao diện C3 phần 2a, TK-296 **[CM]**):

- Tuổi nợ theo hạn thanh toán: chưa tới hạn (gồm cả hạn đúng hôm nay), quá hạn 1–30, 31–60, 61–90, trên 90 ngày. Khoản không khai hạn ở cột riêng, không đoán.
- Tiền trả trước hoặc trả thừa ở cột riêng và **không** trừ vào nợ: trừ đi thì che mất khoản quá hạn. Tổng nợ trừ trả trước bằng số dư sổ cái của đối tác.
