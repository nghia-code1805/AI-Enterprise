# Bổ sung · Bản thiết kế lát 2: đảo hóa đơn mua, hàng trả, chi phí mua hàng

- **Trạng thái:** Đã duyệt (2026-12-26): người dùng duyệt cả 19 quyết định `TK-129`…`TK-147` ở mục 9. TK-146, TK-147 nên hỏi lại kế toán.
- **Đầu vào:** [bản yêu cầu](yeu-cau.md) (MH-1…MH-7, Q-8…Q-13), [ADR 0068](../../adr/0068-hang-tra-nha-cung-cap-va-chi-phi-mua-hang.md), [ADR 0067](../../adr/0067-dao-chung-tu-hach-toan-theo-su-kien.md). Số tính tay ở [data/README.md](data/README.md), tình huống 8–14.
- **[CM]** là điểm cần kế toán đối chiếu.

## 1. Phạm vi

| Có | Không |
|---|---|
| Đảo hóa đơn mua hàng hóa, dịch vụ, tài sản | Đảo chứng từ ghi tăng tài sản lập tay (lát 4) |
| Phiếu xuất trả hàng, đảo được | Trả hàng mua trước khi dùng hệ thống |
| Giảm công nợ do trả hàng hoặc giảm giá, đảo được | Giảm giá dịch vụ, tài sản: đảo hóa đơn rồi lập lại |
| Nhà cung cấp hoàn tiền | Bên mua tự lập hóa đơn trả hàng trong hệ thống (Q-10) |
| Chi phí mua hàng chia cho các lần nhận | Thuế nhập khẩu; chi phí cho hàng chưa về |

Hàng không đạt lúc nhận chưa bao giờ vào tồn, nên trả lại cho nhà cung cấp không cần phiếu nào.

## 2. Dữ liệu

| Bảng | Thay đổi |
|---|---|
| `pur.supplier_invoice` | Cho phép `reversal_of_id` (đang bị cấm). Bỏ chỉ mục duy nhất theo số hóa đơn, thay bằng chỉ mục thường |
| `pur.receipt_line` | Thêm số lượng và giá tạm **đã trả**, **đã giảm**; tổng chi phí mua hàng đã chia vào dòng |
| `pur.purchase_return_line` | Bảng mới: mỗi dòng phiếu xuất trả hàng một dòng: lần nhận, số lượng, giá tạm, giá xuất kho, cờ đã đảo |
| `pur.supplier_credit_note`, `_line` | Bảng mới: chứng từ giảm công nợ, thuộc đúng một hóa đơn hàng hóa |
| `pur.supplier_invoice_service_line` | Thêm `purpose`: `EXPENSE` (mặc định), `LANDED_COST`; `allocation_basis`. Dòng chi phí mua hàng không có tài khoản và đơn vị chịu chi phí |
| `pur.landed_cost_allocation` | Bảng mới: dòng chi phí chia cho lần nhận nào, bao nhiêu, phần vào tồn và phần vào 632 |
| `inv.stock_move` | Thêm loại xuất `PURCHASE_RETURN` |
| `acc.fixed_asset` | Thêm `status` (`ACTIVE` mặc định, `CANCELLED`), `cancelled_on`, `cancel_doc_id` |
| `fin.receipt` | Thêm loại `SUPPLIER_REFUND` và `supplier_id` |

Số trên `pur.receipt_line` ghi dưới khóa đơn mua rồi dòng nhận hàng, thứ tự khóa như hiện nay.

## 3. Đảo hóa đơn mua (MH-1, MH-2)

`POST /api/supplier-invoices/{id}/reverse`, thân `{docDate, reason}`, quyền `purchasing.supplier-invoice:create`. Cách làm như phiếu thu, chi ở lát 1: phiếu đảo nháp cùng bảng, cùng dãy số, không sửa được, xóa được; ngày không trước hóa đơn gốc; duyệt cần đăng nhập hai lớp ở mọi cấp; chỉ đảo hóa đơn đã ghi sổ.

**Từ chối** (`409 MEP-PUR-NOT-REVERSIBLE`, nêu mọi lý do một lần), kiểm lúc lập, trình và mỗi lần duyệt:

| Tình huống | Ai trả lời | Phải làm trước |
|---|---|---|
| Đã trả tiền, khớp tay hoặc bù trừ, dù một phần | `accounting` | Đảo phiếu chi hoặc hủy lần khớp |
| Có chứng từ giảm công nợ đang chờ duyệt, đã duyệt hoặc đã ghi sổ | `purchasing` | Trả về nháp hoặc đảo chứng từ đó |
| Dòng dịch vụ đang gắn phiếu bảo trì | `maintenance` | Gỡ dòng khỏi phiếu bảo trì |
| Tài sản đã khấu hao | `accounting` | Đảo chứng từ khấu hao |

Lúc duyệt đủ cấp:

- **Hàng hóa:** trả lại số "đã lên hóa đơn" của từng dòng nhận hàng; chia ngược phần lệch giá theo số còn tồn hiện tại (`InventoryApi.adjustCost` với số âm).
- **Dịch vụ:** dòng chi phí mua hàng cũng chia ngược như trên.
- **Tài sản:** bộ hạch toán đặt thẻ "đã hủy" cùng lúc ghi bút toán đảo. Thẻ đã hủy vẫn xem được, không vào bảng khấu hao nào nữa. Thiết bị bảo trì đang trỏ tới thẻ thì giữ nguyên.

Đảo xong thì nhập lại hóa đơn cùng số được ngay.

Khấu hao chạy chen giữa lúc duyệt và lúc hạch toán: sự kiện đảo vào hàng đợi lỗi (`MEP-ACC-REVERSAL-BLOCKED`), đảo khấu hao rồi hạch toán lại.

## 4. Phiếu xuất trả hàng (MH-3)

Lập từ đơn mua bằng đường đang có: `POST /api/stock-moves/from-source` với đơn mua và `moveType: PURCHASE_RETURN`. Bản nháp liệt kê các lần nhận còn trả được; thủ kho bỏ bớt dòng, sửa số lượng, chọn ô.

- Mỗi dòng trỏ một lần nhận. Số trả không vượt `đã nhận − đã trả`, xét dưới khóa lúc trình và mỗi lần duyệt (`409 MEP-PUR-RETURN-EXCEEDS-RECEIPT`).
- Kho là kho của đơn mua. Hàng đã chuyển sang kho khác thì chuyển về trước.
- Hàng theo dõi lô hoặc serial thì phải đúng lô của lần nhận đó.
- Đơn đã đóng vẫn trả được. Trả xong **không** nhận bù theo đơn cũ (Q-11).
- Giá xuất theo cách tính giá đang dùng, như mọi phiếu xuất. FIFO lấy lớp cũ nhất, không nhất thiết là lớp của lần nhận đó.
- Phiếu này đảo được như phiếu kho khác.

Lần nhận đã có hàng trả hoặc đã được chia chi phí mua hàng thì phiếu nhập không đảo được (`409 MEP-PUR-RECEIPT-IN-USE`), như khi đã có hóa đơn.

## 5. Chứng từ giảm công nợ (MH-4, MH-5)

`/api/supplier-credit-notes`, loại `SUPPLIER_CREDIT_NOTE`, số `GCN-…`, lưu 10 năm, tách nhiệm `FULL`, quyền `purchasing.supplier-credit-note:read|create|approve`. Thuộc đúng một hóa đơn hàng hóa đã ghi sổ, chưa bị đảo.

| Loại | Người lập nhập | Tác động |
|---|---|---|
| `RETURN` | Số lượng và số tiền trước thuế của từng dòng; để trống tiền thì lấy theo đơn giá hóa đơn | Có 3388 theo giá tạm, chênh vào 632 |
| `ALLOWANCE` | Số tiền trước thuế của từng dòng | Giảm giá trị tồn phần còn trong kho, phần đã xuất giảm 632 |

- Kèm ký hiệu, số, ngày hóa đơn điều chỉnh của nhà cung cấp. Số không trùng với chứng từ giảm công nợ còn hiệu lực khác của nhà cung cấp đó.
- Thuế tính theo thuế suất của dòng hóa đơn gốc. Tổng các lần giảm của một dòng không vượt số lượng, tiền và thuế của dòng đó (`409 MEP-PUR-CREDIT-EXCEEDS-INVOICE`).
- Không bắt buộc đã có phiếu xuất. Phản hồi có `warnings` khi số giảm nhiều hơn số đã trả, hoặc ngược lại.
- Đảo bằng `POST …/{id}/reverse`, luật như hóa đơn mua. Không đảo được khi khoản nợ âm do nó sinh ra đã được khớp tay hoặc hoàn tiền.

**Theo dõi hai bước:** `GET /api/receipt-lines` có thêm số đã trả, số đã giảm và lọc `state`:

| `state` | Nghĩa |
|---|---|
| `AWAITING_INVOICE` | Hàng giữ lại nhiều hơn số đã lên hóa đơn (sau khi trừ phần đã giảm) |
| `AWAITING_CREDIT_NOTE` | Hàng giữ lại ít hơn số đã lên hóa đơn: chờ hóa đơn điều chỉnh |
| `AWAITING_RETURN` | Số đã giảm nhiều hơn số đã trả: chờ xuất trả hàng. Xét trước hai trạng thái trên |

Lập hóa đơn cho cả phần đã trả vẫn được (nhà cung cấp xuất đủ rồi điều chỉnh), kèm cảnh báo.

## 6. Nhà cung cấp hoàn tiền (MH-6)

Phiếu thu loại `SUPPLIER_REFUND`: nhà cung cấp, quỹ, số tiền, tùy chọn chỉ đích danh chứng từ giảm công nợ. Duyệt đủ cấp phát FIN-SUP-REF: Nợ quỹ / Có 331.

- Dùng được cả khi hoàn tiền ứng trước: để trống phần chỉ đích danh rồi khớp tay với khoản ứng.
- Nhà cung cấp đã ngừng giao dịch vẫn lập được.
- Đảo, khớp sao kê, tự khớp theo số phiếu như phiếu thu khác.

Không hoàn tiền thì khoản nợ âm nằm ở công nợ mở, khớp tay với hóa đơn sau.

## 7. Chi phí mua hàng (MH-7)

Dòng của hóa đơn dịch vụ chọn `purpose: LANDED_COST` thì mang `basis` và danh sách `allocations` thay cho tài khoản chi phí.

- `basis`: `VALUE` (mặc định, theo giá tạm của phần hàng còn giữ) hoặc `QUANTITY` (số lượng còn giữ). Hàng đã trả nhà cung cấp không gánh chi phí. Theo số lượng chỉ được khi mọi mặt hàng cùng đơn vị cơ sở.
- Để trống tiền ở mọi phần thì hệ thống chia, hết từng đồng. Nhập tiền thì phải nhập đủ mọi phần và cộng lại bằng số tiền của dòng.
- Lần nhận của bất kỳ nhà cung cấp nào, cùng đơn vị với hóa đơn, đã ghi sổ và chưa bị đảo.
- Duyệt đủ cấp: mỗi phần chia vào tồn và 632 theo số còn tồn lúc duyệt, như lệch giá hóa đơn.
- Một hóa đơn có cả dòng chi phí thường lẫn dòng chi phí mua hàng được.
- Dòng chi phí mua hàng không gắn được vào phiếu bảo trì.

## 8. Hạch toán

| Mã | Khi nào | Nợ | Có | Quy tắc |
|---|---|---|---|---|
| PUR-INV-REV, PUR-SVC-REV, FA-ACQ-REV | Đảo hóa đơn mua | Ảnh bút toán gốc | Ảnh bút toán gốc | Không cần |
| PUR-RET | Xuất trả hàng | 3388 giá tạm; 632 khi giá xuất cao hơn | Nhóm hàng theo giá xuất; 632 khi giá xuất thấp hơn | Mới |
| PUR-RET-REV | Đảo phiếu xuất trả | Ảnh | Ảnh | Không cần |
| PUR-CN | Giảm công nợ | 331 cả thuế; 632 khi giá hóa đơn thấp hơn giá tạm | 1331; 3388 giá tạm hoặc nhóm hàng; 632 | Mới |
| PUR-CN-REV | Đảo giảm công nợ | Ảnh | Ảnh | Không cần |
| PUR-REVAL | Phần chia tồn lúc đảo khác lúc đầu | Nhóm hàng hoặc 632 | 632 hoặc nhóm hàng | Mới |
| PUR-SVC | Như cũ, thêm chi phí mua hàng | Thêm nhóm hàng và 632 | 331 | Thêm dòng |
| FIN-SUP-REF | Nhà cung cấp hoàn tiền | Quỹ | 331 | Mới |

- Dòng Nợ 331 của PUR-CN đi đóng đúng hóa đơn gốc. Hóa đơn đã trả hết thì phần thừa thành khoản nhà cung cấp còn nợ.
- PUR-REVAL là sự kiện riêng của cùng phiếu đảo, không quyết định trạng thái "đã ghi sổ".
- Mẫu số khi chia lệch giá: số lớn hơn giữa `đã nhận − đã trả` và `đã lên hóa đơn − đã giảm` (tính cả lần này). `purchasing` truyền số này cho `InventoryApi.adjustCost`.

**Báo cáo:** phần 632 của PUR-RET và PUR-CN phải có ở `bi.sales_line`, nếu không đối chiếu lãi gộp lệch. Hàng trả nhà cung cấp không tính vào giá trị xuất của vòng quay tồn kho.

## 9. Quyết định đã duyệt

| Mã | Quyết định | Vì sao | Mục |
|---|---|---|---|
| TK-129 | Đảo hóa đơn hàng hóa bằng ảnh bút toán gốc cộng một bút toán chia lại giá trị | Công nợ tự mở lại; thay điểm 9 của ADR 0067 | 8 |
| TK-130 | Cả hai bước trả hàng ghi 3388 theo giá tạm của lần nhận | Bước nào trước cũng ra cùng số, 3388 luôn về 0 | 8 |
| TK-131 | Bước làm dòng nhận hàng khép lại nhận phần tiền còn sót | Không dư vài đồng vì làm tròn | 8 |
| TK-132 | Mẫu số chia lệch giá trừ phần hàng đã trả | Nếu không, hóa đơn về sau khi trả hàng sẽ đẩy nhầm một phần vào 632 dù hàng còn trong kho | 8 |
| TK-133 | Một cổng "đảo được không", nhiều module trả lời | Người dùng thấy mọi lý do một lần; mua hàng không phụ thuộc kế toán | 3 |
| TK-134 | Bỏ chỉ mục duy nhất của số hóa đơn, kiểm dưới khóa theo nhà cung cấp | Đảo xong phải nhập lại được đúng số đó | 3 |
| TK-135 | Thẻ tài sản bị đảo thì "đã hủy", không xóa | Giữ dấu vết; bảng khấu hao cũ đã đảo vẫn trỏ tới thẻ | 3 |
| TK-136 | Phiếu xuất trả lập từ đơn mua, mỗi phiếu một đơn | Đúng lần nhận, đúng kho, dùng lại đường sẵn có | 4 |
| TK-137 | Hàng theo lô phải trả đúng lô của lần nhận | Nhà cung cấp đối chiếu theo lô | 4 |
| TK-138 | Phiếu nhập đã có hàng trả hoặc chi phí mua hàng thì không đảo được | Đảo sẽ để lại giá trị mà không còn hàng | 4 |
| TK-139 | Một chứng từ giảm công nợ cho đúng một hóa đơn hàng hóa | Hóa đơn điều chỉnh vốn ghi rõ điều chỉnh hóa đơn nào | 5 |
| TK-140 | Người lập sửa được tiền trước thuế, thuế do hệ thống tính | Nhà cung cấp có thể nhận lại với giá thấp hơn | 5 |
| TK-141 | Số giảm và số trả lệch nhau chỉ cảnh báo | Hai người làm, hai lúc khác nhau (Q-9) | 5 |
| TK-142 | Người duyệt phiếu kho không lập chứng từ giảm công nợ: cặp tách nhiệm mới `SOD-PURCHASE-RETURN` | Một người không thể vừa cho hàng ra vừa xóa dấu trên sổ | 5 |
| TK-143 | Hoàn tiền dùng phiếu thu loại mới, không giới hạn theo số nợ | Giống phiếu thu khách hàng; khoản dư hiện ở công nợ mở | 6 |
| TK-144 | Chi phí mua hàng nằm trên hóa đơn dịch vụ, không thêm chứng từ | Không có số treo giữa hai chứng từ | 7 |
| TK-145 | Chia theo số lượng chỉ khi cùng đơn vị cơ sở | Cộng cái với ki-lô-gam không có nghĩa | 7 |
| TK-146 | Chi phí của hàng đã xuất vào 632, kể cả xuất cho sản xuất **[CM]** | Như cách hóa đơn mua xử lý lệch giá từ GĐ 2 | 7 |
| TK-147 | Giảm giá sau khi hàng đã bán ghi giảm 632, không ghi thu nhập khác **[CM]** | Là giảm giá mua, không phải khoản thưởng | 5 |

## 10. Chia phần, test, triển khai

| Phần | Nội dung |
|---|---|
| 2a | Đảo ba loại hóa đơn mua, cổng hỏi điều kiện, bút toán chia lại, thẻ tài sản "đã hủy" |
| 2b | Phiếu xuất trả hàng, chứng từ giảm công nợ, nhà cung cấp hoàn tiền, view báo cáo |
| 2c | Chi phí mua hàng |

**Test phải có:**

- Tình huống 8–14 ở [data/README.md](data/README.md), cả bình quân di động và FIFO khi có ghi, so đúng từng số.
- Trả hàng trước và giảm công nợ trước: hai thứ tự ra cùng số dư ở mọi tài khoản.
- Sau mỗi tình huống: tồn kho khớp sổ cái, và 632 của báo cáo lãi gộp khớp sổ cái.
- Từng dòng của bảng từ chối ở mục 3; hai lý do cùng lúc thì báo cả hai.
- Chạy cùng lúc: hai phiếu trả cùng một lần nhận; đảo hóa đơn và lập chứng từ giảm công nợ; đảo hóa đơn và gắn phiếu bảo trì; hai người nhập cùng số hóa đơn. Chỉ một bên qua.
- Khấu hao chen vào giữa: sự kiện vào hàng đợi, đảo khấu hao rồi hạch toán lại thì qua.
- Phạm vi đơn vị của kho; doanh nghiệp khác không thấy chứng từ.

**Triển khai:**

- Mỗi phần có loại sự kiện mới, nên dừng hết core-worker cũ trước (`STOP_WORKERS_FIRST=1`).
- Doanh nghiệp đang dùng thêm tay bốn quy tắc: PUR-REVAL (2a), PUR-RET, PUR-CN, FIN-SUP-REF (2b); và thêm hai nhóm dòng vào quy tắc PUR-SVC (2c). Thiếu thì sự kiện nằm ở hàng đợi lỗi, không ghi sai.
- Giao tay quyền `purchasing.supplier-credit-note:*` (2b).
- Hàng trả đã ghi bằng phiếu kế toán trước đây giữ nguyên. Đừng lập lại bằng chứng từ mới.
