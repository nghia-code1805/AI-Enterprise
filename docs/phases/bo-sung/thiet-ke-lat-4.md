# Bổ sung · Bản thiết kế lát 4: thanh lý, ghi giảm tài sản và chi phí 242

- **Trạng thái:** Đã duyệt (2026-12-26): người dùng duyệt cả 18 quyết định `TK-168`…`TK-185` ở mục 9. TK-168, 172, 184, 185 cần kế toán xác nhận.
- **Đầu vào:** [bản yêu cầu](yeu-cau.md) (TS-1…TS-7, Q-19…Q-22), [ADR 0070](../../adr/0070-ghi-giam-tai-san-co-dinh-va-chi-phi-cho-phan-bo.md), [ADR 0038](../../adr/0038-tai-san-co-dinh-va-khau-hao.md), [ADR 0039](../../adr/0039-chi-phi-cho-phan-bo-242.md). Số tính tay ở [data/README.md](data/README.md), tình huống 23–32.
- **[CM]** là điểm cần kế toán đối chiếu.

## 1. Phạm vi

| Có | Không |
|---|---|
| Ghi giảm nhiều thẻ một lần: thanh lý, nhượng bán, mất hoặc hỏng | Ghi giảm một phần của thẻ; góp vốn, điều chuyển |
| Kết thúc sớm thẻ 242 | Đảo phiếu xuất dùng chung có dòng 242 (vẫn chưa đảo được) |
| Gắn hóa đơn bán và hóa đơn chi phí; lãi, lỗ từng lần | Tự lập hóa đơn từ chứng từ ghi giảm |
| Hóa đơn mua dịch vụ nhận tài khoản 811 | |
| Đảo chứng từ ghi giảm, ghi tăng, ghi nhận 242 | Sửa số liệu thẻ đã ghi sổ |
| Thiết bị bảo trì báo thẻ đã ghi giảm | Tự ngừng thiết bị |

## 2. Căn cứ

| Nguồn | Nội dung | Đã đọc |
|---|---|---|
| Thông tư 45/2013/TT-BTC, Điều 9 khoản 9 | Trích hoặc thôi trích khấu hao bắt đầu từ **ngày** (theo số ngày của tháng) tài sản tăng hoặc giảm | Bản chép trên mạng. Chưa kiểm Thông tư 147/2016 có sửa khoản này không |
| Thông tư 99/2025, Phụ lục II | 1381, 211, 213, 214, 242, 711, 811 còn trong danh mục | Danh mục đã nạp ở ADR 0029 |
| Thông tư 99/2025, phần hướng dẫn tài khoản và cách lập B02, B03 | Định khoản thanh lý; ghi tổng hay ghi thuần | **Chưa đọc được.** Các điểm liên quan đều ghi **[CM]** |

**Điểm lệch cần kế toán quyết:** Q-19 đã chốt khấu hao đủ tháng thanh lý, còn Thông tư 45 tính theo ngày. Bản này vẫn làm theo Q-19, vì bảng khấu hao hiện tính tròn tháng ở cả đầu vào lẫn đầu ra: bỏ tháng đầu, tính đủ tháng cuối. Lệch tối đa một tháng khấu hao ở mỗi đầu.

## 3. Dữ liệu

| Bảng | Thay đổi |
|---|---|
| `acc.asset_disposal` | Bảng mới, chứng từ: hình thức, ngày, lý do, số và ngày biên bản, `reversal_of_id` |
| `acc.asset_disposal_line` | Bảng mới: thẻ tài sản **hoặc** thẻ 242, bản chụp số liệu lúc tính, tài khoản ghi giá trị còn lại |
| `acc.asset_disposal_invoice` | Bảng mới: hóa đơn đã gắn, người gắn; gỡ thì đánh dấu, không xóa |
| `acc.fixed_asset` | Thêm trạng thái `DISPOSED`, ngày và chứng từ ghi giảm |
| `acc.deferred_expense` | Thêm `status` (`ACTIVE`, `ENDED`, `CANCELLED`), ngày và chứng từ. Thẻ cũ là `ACTIVE` |
| `acc.asset_acquisition`, `acc.deferred_expense_recognition` | Thêm `reversal_of_id`, lý do |

Mã thẻ chỉ phải duy nhất trong các thẻ chưa hủy.

## 4. Chứng từ ghi giảm (TS-1, TS-2, TS-6)

`/api/asset-disposals`, loại `ASSET_DISPOSAL`, số `GGTS-…`, lưu 10 năm, tách nhiệm `FULL`, quyền mới `accounting.asset-disposal:read|create|approve`. Luồng duyệt chọn theo tổng giá trị ban đầu của các thẻ.

| Hình thức `kind` | Giá trị còn lại của tài sản vào |
|---|---|
| `SCRAP` thanh lý | 811 |
| `SALE` nhượng bán | 811 |
| `LOSS` mất, hỏng | 811, hoặc 1381 khi chưa rõ nguyên nhân **[CM]** |

Người lập nhập hình thức, ngày, lý do, số biên bản và danh sách thẻ (1–200). Hệ thống tính:

- **Thẻ tài sản:** khấu hao còn thiếu tới hết tháng ghi giảm theo đúng công thức của bảng khấu hao, rồi giá trị còn lại.
- **Thẻ 242:** toàn bộ phần chưa phân bổ, vào tài khoản chi phí và bộ phận của thẻ. Người lập đổi được sang 811.

**Điều kiện**, nêu mọi lý do một lần (`422 MEP-ACC-ASSET-DISPOSAL-INVALID`):

- Thẻ đang dùng, và ngày ghi giảm không trước ngày đưa vào sử dụng (thẻ 242: không trước ngày ghi nhận).
- Thẻ chưa có khấu hao hay phân bổ của tháng **sau** tháng ghi giảm. Có thì đảo bảng tháng đó trước.
- Có dòng 627 mà tháng đã chốt giá thành thì từ chối (`409 MEP-ACC-COSTING-CLOSED`).

Lúc trình và mỗi lần duyệt, số tính lại phải trùng (`409 MEP-ACC-ASSET-DISPOSAL-STALE`, `POST …/recalculate`). Duyệt đủ cấp thì khóa thẻ, ghi sổ, thẻ chuyển "đã ghi giảm".

**Với bảng khấu hao, phân bổ:** bảng nháp hay chờ duyệt có thẻ vừa ghi giảm sẽ bị báo phải tính lại. Bảng đã ghi sổ có thẻ đã ghi giảm thì chưa đảo được: đảo chứng từ ghi giảm trước.

**Khóa kỳ** bị chặn khi còn chứng từ ghi giảm chưa ghi sổ.

## 5. Đảo chứng từ ghi giảm (TS-4)

`POST …/{id}/reverse`, quyền `:create`, ngày trống là hôm nay và không trước chứng từ gốc, lý do 10–500 ký tự. Duyệt cần đăng nhập hai lớp ở mọi cấp. Bút toán là ảnh đổi bên, thẻ trở lại đúng số trước khi ghi giảm.

Không đảo được (`409 MEP-ACC-NOT-REVERSIBLE`) khi:

- Đã có bảng khấu hao (hoặc phân bổ, với thẻ 242) còn hiệu lực của một tháng mà thẻ, khi dùng lại, vẫn phải khấu hao: bảng đó không có phần của thẻ. Đảo bảng đó trước, rồi chạy lại.
- Còn hóa đơn đang gắn. Gỡ trước.

## 6. Hóa đơn bán và chi phí thanh lý (TS-3)

- **Bán:** hóa đơn thu nhập khác của lát 3, vào 711.
- **Chi phí:** hóa đơn mua dịch vụ, nay nhận thêm tài khoản `811`. Dòng 811 không gắn được vào phiếu bảo trì.

`POST /api/asset-disposals/{id}/invoices` với loại và số chứng từ (`HDB-…` hoặc `HDMV-…`), quyền `:create`; `POST …/invoices/{linkId}/remove` để gỡ, kèm lý do.

- Chỉ gắn hóa đơn đã vào sổ cái, chưa bị đảo, có dòng 711 (bán) hoặc 811 (mua).
- Mỗi hóa đơn gắn vào tối đa một chứng từ ghi giảm. Một chứng từ gắn được nhiều hóa đơn.
- Hóa đơn thuộc kỳ đã khóa thì không gắn, không gỡ được.
- Hóa đơn bán bị thay thế thì liên kết tự theo hóa đơn mới nhất. Hóa đơn mua bị đảo thì liên kết hết tác dụng.

`GET …/{id}` trả thu, giá trị còn lại, chi phí và lãi lỗ. `GET /api/asset-disposals?missingInvoice=true` liệt kê lần nhượng bán chưa gắn hóa đơn bán; nên xem trước khi khóa kỳ.

## 7. Đảo ghi tăng tài sản và ghi nhận 242 (TS-5)

`POST /api/asset-acquisitions/{id}/reverse` và `/api/deferred-expense-recognitions/{id}/reverse`, cùng luật đảo ở mục 5, không thêm quyền.

Không đảo được khi thẻ đã khấu hao, phân bổ hoặc ghi giảm, hay khi khoản 331 của chứng từ đã được khớp tay hoặc bù trừ dù một phần. Xét lúc lập, trình và mỗi lần duyệt, nêu mọi lý do một lần.

Xong thì thẻ "đã hủy", mã thẻ dùng lại được cho chứng từ lập lại.

**Hóa đơn mua tài sản** (lát 2) chặn thêm một trường hợp: thẻ đã ghi giảm.

**Thiết bị bảo trì (TS-7):** thiết bị trả thêm trạng thái của thẻ; `GET /api/equipment?assetWrittenOff=true` liệt kê thiết bị đang dùng mà thẻ đã ghi giảm hoặc đã hủy. Không gắn mới được thẻ đã ghi giảm.

## 8. Hạch toán và báo cáo

| Việc | Nợ | Có |
|---|---|---|
| Khấu hao còn thiếu | 627, 641, 642 theo thẻ | 214 |
| Ghi giảm tài sản | 214 hao mòn lũy kế; 811 hoặc 1381 giá trị còn lại | 211, 213 nguyên giá |
| Kết thúc sớm thẻ 242 | 627, 641, 642 theo thẻ, hoặc 811 | 242 |
| Đảo | Ảnh đổi bên | Ảnh đổi bên |

Một chứng từ một bút toán. Khấu hao còn thiếu ghi dòng riêng, không trừ thẳng vào 214, để phát sinh 214 đúng. Dòng 0 đồng thì bỏ. Tài khoản 1381 xử lý tiếp bằng phiếu kế toán.

**B02:** với mỗi chứng từ ghi giảm, trong khoảng ngày đang xem:

- `thu` = 711 của hóa đơn bán đã gắn; `chi` = 811 của chứng từ ghi giảm và của hóa đơn mua đã gắn.
- Trừ `min(thu, chi)` ở cả chỉ tiêu 31 và 32 **[CM]**. Lợi nhuận khác không đổi.

**B03 [CM]:** phiếu thu chỉ đích danh hóa đơn bán đã gắn chuyển từ chỉ tiêu 01 sang 22, gồm cả thuế GTGT. Phiếu chi chỉ đích danh hóa đơn mua đã gắn trừ vào 22, chỉ khi mọi dòng của hóa đơn đó là 811. Tiền có ngày trước ngày hóa đơn giữ chỗ cũ.

Sổ kế toán, bảng cân đối số phát sinh và B01 không đổi cách lập.

## 9. Quyết định đã duyệt

| Mã | Quyết định | Vì sao | Mục |
|---|---|---|---|
| TK-168 | Vẫn khấu hao đủ tháng ghi giảm theo Q-19 **[CM]** | Khớp cách tính tròn tháng hiện có; Thông tư 45 tính theo ngày, kế toán cần xác nhận | 2 |
| TK-169 | Chứng từ ghi giảm tự ghi nốt khấu hao | Không phải chờ cuối tháng; chạy trước hay sau đều ra cùng số | 4 |
| TK-170 | Đã khấu hao tháng sau thì phải đảo bảng đó trước | Nếu không, chi phí tháng sau thừa mà không ai biết | 4 |
| TK-171 | Thẻ 242 vào tài khoản chi phí của thẻ, đổi được sang 811 | Hỏng trong sản xuất là chi phí của xưởng; bán đi là chi phí khác | 4 |
| TK-172 | Mất tài sản chưa rõ nguyên nhân thì ghi 1381 được **[CM]** | Còn chờ quy trách nhiệm | 4 |
| TK-173 | Chọn luồng duyệt theo giá trị ban đầu | Máy đã khấu hao hết vẫn có thể bán được nhiều tiền | 4 |
| TK-174 | Quyền mới `accounting.asset-disposal:*`; Kế toán viên lập, Kế toán trưởng duyệt | Người ghi tăng chưa chắc được ghi giảm | 4 |
| TK-175 | Không bắt đăng nhập hai lớp khi duyệt ghi giảm, chỉ khi duyệt phiếu đảo | Như chứng từ ghi tăng; không có tiền đi ra | 4, 5 |
| TK-176 | Đã có bảng khấu hao ghi sổ sau đó thì không đảo ghi giảm | Theo TS-4; nếu không, chi phí dồn sang tháng khác | 5 |
| TK-177 | Hóa đơn gắn sau, không phải nội dung chứng từ | Hóa đơn thường có sau; chứng từ đã ghi sổ không sửa được | 6 |
| TK-178 | Gắn được cả hóa đơn chi phí thanh lý | Có đủ thu và chi mới ra lãi, lỗ đúng | 6 |
| TK-179 | Hóa đơn ở kỳ đã khóa thì không gắn, không gỡ | Báo cáo của kỳ đã khóa không được đổi | 6 |
| TK-180 | Nhượng bán chưa có hóa đơn chỉ báo, không chặn khóa kỳ | Theo Q-21; hóa đơn có thể rơi vào tháng sau | 6 |
| TK-181 | Khoản 331 đã khớp dù một phần thì không đảo ghi tăng | Không tự gỡ việc người khác làm, như ADR 0067 | 7 |
| TK-182 | Mã thẻ đã hủy dùng lại được | Lập lại chứng từ sai thường dùng đúng mã cũ | 7 |
| TK-183 | Chưa đảo phiếu xuất dùng chung có dòng 242 | Ngoài yêu cầu; hàng còn thì phải nhập lại kho | 1 |
| TK-184 | B02 bù trừ thu và chi của từng lần ghi giảm **[CM]** | Q-20: sổ ghi đủ, báo cáo tự bù trừ | 8 |
| TK-185 | Tiền bán máy cũ và chi phí thanh lý vào chỉ tiêu 22 **[CM]** | Hiện nằm nhầm ở tiền bán hàng, chỉ tiêu 01 | 8 |

## 10. Chia phần, test, triển khai

| Phần | Nội dung |
|---|---|
| 4a | Chứng từ ghi giảm và phiếu đảo; trạng thái thẻ; bảng khấu hao, phân bổ; thiết bị bảo trì |
| 4b | Tài khoản 811 trên hóa đơn dịch vụ; gắn hóa đơn; B02, B03; đảo ghi tăng và ghi nhận 242 |

**Test phải có:**

- Tình huống 23–32 ở [data/README.md](data/README.md), so đúng từng số.
- Bảng khấu hao tháng đó chạy trước và sau khi ghi giảm: cùng số dư, cùng chi phí tháng.
- Sau mỗi tình huống: tổng nguyên giá, hao mòn, phần chưa phân bổ của thẻ đang dùng bằng số dư 211, 213, 214, 242.
- Từng điều kiện ở mục 4, 5, 7; hai lý do cùng lúc thì báo cả hai.
- Chạy cùng lúc: hai chứng từ ghi giảm cùng một thẻ; ghi giảm và duyệt khấu hao; ghi giảm và đảo hóa đơn mua; đảo ghi tăng và khớp tay công nợ. Chỉ một bên qua.
- Thẻ nhập từ số dư đầu kỳ: ghi giảm rồi đảo, hao mòn mốc giữ nguyên.
- Gắn hóa đơn, rồi hóa đơn bị thay thế: báo cáo theo hóa đơn mới. Gắn vào kỳ đã khóa bị từ chối.
- Doanh nghiệp khác không thấy chứng từ, liên kết.

**Triển khai:**

- Không có loại sự kiện mới, không có quy tắc hạch toán phải thêm tay.
- Doanh nghiệp đang dùng giao tay ba quyền `accounting.asset-disposal:*`.
- Tài sản đã thanh lý bằng phiếu kế toán trước đây còn thẻ "đang dùng": đảo phiếu kế toán đó rồi lập chứng từ ghi giảm.
