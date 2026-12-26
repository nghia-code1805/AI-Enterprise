# Bổ sung · Bản thiết kế lát 3: trả tiền khách, hủy và thay thế hóa đơn, thu nhập khác

- **Trạng thái:** Đã duyệt (2026-12-26): người dùng duyệt cả 20 quyết định `TK-148`…`TK-167` ở mục 9. TK-162, TK-163 nên hỏi lại kế toán.
- **Đầu vào:** [bản yêu cầu](yeu-cau.md) (BH-1…BH-6, Q-14…Q-18), [ADR 0069](../../adr/0069-huy-thay-the-hoa-don-ban-va-tra-tien-khach.md), [ADR 0067](../../adr/0067-dao-chung-tu-hach-toan-theo-su-kien.md). Số tính tay ở [data/README.md](data/README.md), tình huống 15–22.
- **[CM]** là điểm cần kế toán đối chiếu.

## 1. Phạm vi

| Có | Không |
|---|---|
| Phiếu chi trả tiền cho khách, đảo được | Tự lập phiếu chi khi khách còn dư |
| Đề nghị sửa tên, mã số thuế khách hàng, nhà cung cấp | Gộp hai đối tác trùng |
| Hủy hóa đơn, chứng từ trả lại, giảm giá bị từ chối | Hủy hóa đơn đã phát hành |
| Hóa đơn thay thế: mã số thuế, đơn giá, thuế suất | Đổi số lượng: giao sai thì đi đường trả hàng |
| Hóa đơn thu nhập khác vào 711 | Trả lại, giảm giá trên hóa đơn 711: dùng hóa đơn thay thế |
| Chạy với nhà cung cấp hóa đơn giả lập | Một hóa đơn thay cho nhiều hóa đơn; mẫu 04/SS-HĐĐT |

## 2. Căn cứ pháp lý đã đọc

| Quy định | Nội dung dùng ở đây |
|---|---|
| Thông tư 91/2026, Điều 10 khoản 1a | Chỉ sai tên, địa chỉ: thông báo, **không** lập lại hóa đơn |
| Khoản 1b | Sai mã số thuế, hàng hóa, số tiền, thuế suất: chọn điều chỉnh hoặc thay thế. Người mua là tổ chức, hộ hoặc cá nhân kinh doanh thì **phải có văn bản thỏa thuận trước**; hóa đơn mới ghi dòng "Thay thế cho hóa đơn…" |
| Khoản 1c | Bán tài sản phải đăng ký quyền sở hữu (xe) mà sai: phải thay thế |
| Khoản 6a | Đã xử lý bằng cách nào thì các lần sau theo cách đó |
| Nghị định 254/2026, Điều 7 khoản 8c | Tiền bồi thường, tiền thưởng, thu hộ, thu tài chính: không lập hóa đơn |
| Điều 9 khoản 1 | Bán hàng hóa: lập hóa đơn lúc chuyển quyền sở hữu, không theo lúc thu tiền |

Thông tư đọc từ bản Công báo. Nghị định đọc từ hai bản chép trên mạng, hai điều trên trùng nhau ở cả hai bản; chưa đối chiếu với bản ký số.

## 3. Dữ liệu

| Bảng | Thay đổi |
|---|---|
| `fin.payment` | Thêm loại `CUSTOMER_REFUND`, `customer_id`, `customer_bank_account_id` |
| `md.customer_bank_account` | Thêm `details_changed_at`. Dòng cũ để trống, hiểu là lần sửa gần nhất |
| `md.partner_identity_change` | Bảng mới: khách hàng hoặc nhà cung cấp, tên và mã số thuế cũ, mới, lý do, người quyết định |
| `sal.invoice` | Thêm `kind` (`GOODS` mặc định, `OTHER_INCOME`), `replaces_id`, số và ngày văn bản thỏa thuận, lý do; bản chụp người mua; dấu hủy (ngày, người, lý do) |
| `sal.sales_return` | Thêm bản chụp người mua, dấu hủy |
| `sal.invoice_income_line` | Bảng mới: dòng ghi tay của hóa đơn thu nhập khác |
| `acc.replaced_document` | Bảng mới, chỉ thêm: chứng từ cũ, chứng từ thay nó |

Mỗi hóa đơn có tối đa một hóa đơn thay thế chưa hủy (chỉ mục duy nhất trên `replaces_id`).

## 4. Trả tiền cho khách (BH-1, BH-2)

Phiếu chi `/api/payments` với `kind: CUSTOMER_REFUND`: khách hàng, quỹ, số tiền, và các dòng chỉ đích danh khoản được trả. Quyền, luồng duyệt, số `PC-…` như phiếu chi hiện nay.

- `GET /api/payments/customer-credits?customerId=` liệt kê từng khoản đang nợ khách: chứng từ, ngày, số còn mở, số đang bị phiếu chi khác giữ, số còn chi được.
- Khoản nhận được: phiếu thu còn dư, chứng từ trả lại hoặc giảm giá, phiếu kế toán, số dư đầu kỳ.
- Tổng các dòng bằng đúng số chi. Mỗi dòng không vượt số còn chi được (`409 MEP-FIN-REFUND-EXCEEDS-CREDIT`), xét dưới khóa theo khách hàng lúc trình và mỗi lần duyệt.
- Phiếu đang chờ duyệt hoặc đã duyệt mà chưa ghi sổ thì giữ số của nó. Trả về nháp thì nhả.
- Khách còn nợ hóa đơn khác thì phản hồi có `warnings`, không chặn.
- Quỹ ngân hàng: bắt buộc chọn tài khoản của chính khách đó. Bản chụp, kiểm lại mỗi lần duyệt, thêm một cấp khi tài khoản đổi trong 7 ngày: như trả nhà cung cấp.
- Vào được lệnh chuyển tiền cùng các phiếu trả nhà cung cấp; khớp được sao kê; đảo được theo ADR 0067.
- Khách đã ngừng giao dịch vẫn trả được.
- Tiền chỉ đi ra một lần: phiếu thu đang có phiếu đảo (kể cả nháp) thì không trả từ nó được; phiếu thu đã trả lại khách thì phải đảo phiếu chi đó trước khi đảo phiếu thu.
- Tài khoản khách có từ trước khi theo dõi lúc đổi thì lấy lần sửa gần nhất.

Đặt cọc bán hàng: tiền cọc nằm ở phần dư của phiếu thu, không phải lập hóa đơn khi thu (Điều 9 khoản 1), nên trả lại cũng chỉ cần phiếu chi.

## 5. Sửa tên, mã số thuế đối tác (BH-5)

`POST /api/customers/{id}/identity-changes` và `/api/suppliers/{id}/identity-changes`, thân `{name, taxCode, reason}`. Hàng chờ ở `/api/partner-identity-changes`, có duyệt, từ chối kèm lý do, và người đề nghị tự hủy.

- Đề nghị cần quyền `masterdata.customer:update` hoặc `supplier:update`; duyệt cần `:approve`, khác người đề nghị, và **đăng nhập hai lớp**. Không có quyền mới.
- Đối tác phải đang dùng hoặc đã ngừng. Bản nháp thì sửa thẳng như cũ.
- Mỗi đối tác một đề nghị đang chờ. Lúc duyệt, thông tin hiện tại đã khác lúc đề nghị thì từ chối.
- Mã số thuế mới không trùng đối tác khác. Đối tác đang có liên kết bù trừ mà mã số thuế gốc (10 số đầu) đổi thì phải ngừng liên kết trước.
- Đổi xong thì chứng từ gửi phát hành từ lúc đó dùng thông tin mới. Hóa đơn đã phát hành giữ bản chụp cũ. Hóa đơn phát hành trước khi có bản chụp thì lấy giá trị cũ của lần đổi đầu tiên.

**Hóa đơn bị từ chối vì sai mã số thuế** không cần hủy: sửa mã số thuế, rồi bấm gửi lại như hiện nay.

## 6. Hủy hóa đơn bị từ chối (BH-3)

`POST /api/sales-invoices/{id}/cancel`, `If-Match`, lý do 10–500 ký tự, quyền `sales.invoice:approve`. Tương tự cho `/api/sales-returns/{id}/cancel` với `sales.return:approve`.

| Tình trạng phát hành | Hủy được không |
|---|---|
| Đang chờ kết quả | Không |
| Lỗi vì không gửi tới nơi | Không: gửi lại đúng việc cũ, vì có thể đã phát hành |
| Bị từ chối | **Được** |
| Đã phát hành | Không: dùng hóa đơn thay thế hoặc trả lại |

- Hủy xong: số đã lập hóa đơn của dòng giao hàng và đơn bán trở lại; hóa đơn không còn tính vào hạn mức, không chặn ngừng dùng khách hàng, không gửi lại được.
- Chứng từ trả lại đã có phiếu nhập kho ghi sổ thì đảo phiếu nhập trước.
- Hủy và gửi lại cùng lúc: chỉ một bên qua, xét dưới khóa của việc tích hợp.

## 7. Hóa đơn thay thế (BH-4)

`POST /api/sales-invoices/{id}/replace` lập hóa đơn nháp mới, chép mọi dòng của hóa đơn cũ. Người lập sửa đơn giá và loại thuế GTGT từng dòng; số lượng và lần giao không đổi. Trình, duyệt như hóa đơn thường, thêm **đăng nhập hai lớp ở mọi cấp duyệt**.

**Điều kiện** (`409 MEP-SAL-NOT-REPLACEABLE`, nêu mọi lý do một lần), kiểm lúc lập, trình và mỗi lần duyệt:

| Tình huống | Ai trả lời |
|---|---|
| Hóa đơn cũ chưa phát hành và ghi sổ, hoặc đã có hóa đơn thay thế khác | `sales` |
| Đã có chứng từ trả lại, giảm giá chưa hủy (kể cả đang chờ duyệt) | `sales` |
| Công nợ của hóa đơn đang được khớp tay hoặc bù trừ | `accounting` |

**Nội dung bắt buộc:**

- Lý do sai.
- Số và ngày văn bản thỏa thuận, khi người mua có mã số thuế. Người mua không có mã số thuế là cá nhân, chỉ cần thông báo.
- Có ít nhất một thứ khác hóa đơn cũ: mã số thuế, đơn giá, thuế suất. Chỉ khác tên, địa chỉ thì từ chối và chỉ sang cách thông báo.
- Thuế suất tra theo loại thuế và **ngày hóa đơn cũ** **[CM]**.

**Trong lúc chờ phát hành**, hóa đơn cũ vẫn hiệu lực và thu tiền được, nhưng không lập được chứng từ trả lại. Hạn mức công nợ tính thêm phần hóa đơn mới lớn hơn hóa đơn cũ.

**Phát hành xong:**

1. Hai bút toán ở mục 8, cùng ngày hóa đơn mới.
2. Phiếu thu đang đóng hóa đơn cũ chuyển sang đóng hóa đơn mới. Thừa thì thành tiền trả trước, trả lại được theo mục 4.
3. Hạn thu tính từ ngày hóa đơn **cũ** **[CM]**.
4. Trả lại, giảm giá từ đó lập trên hóa đơn mới.

Bị từ chối thì sửa thông tin rồi gửi lại, hoặc hủy theo mục 6 và lập hóa đơn thay thế khác. Hóa đơn thay thế sai thì thay thế tiếp được.

Gateway nhận loại việc mới `EINVOICE_REPLACE`: nội dung hóa đơn mới, ký hiệu, số, ngày hóa đơn cũ và số văn bản thỏa thuận.

## 8. Hóa đơn thu nhập khác và hạch toán (BH-6)

`POST /api/sales-invoices` với `kind: OTHER_INCOME`: khách hàng, đơn vị bán, các dòng ghi tay (diễn giải, đơn vị tính, số lượng, đơn giá, loại thuế, tài khoản). Tài khoản bắt đầu bằng `711`, mặc định `711`. Từ đó đi đúng đường của hóa đơn bán: duyệt, phát hành, thu tiền, hủy, thay thế. Hóa đơn thay thế của loại này sửa được mọi dòng.

Hóa đơn này không đụng kho, đơn bán hay giá vốn. Tiền bồi thường, tiền thưởng không lập hóa đơn thì dùng phiếu kế toán.

| Mã | Khi nào | Nợ | Có | Quy tắc |
|---|---|---|---|---|
| FIN-CUS-REF | Trả tiền khách | 131, đóng từng khoản được chọn | Quỹ | Mới |
| FIN-PAY-REV | Đảo phiếu trả khách | Ảnh | Ảnh | Không cần |
| SAL-INV-REV | Hóa đơn cũ bị thay | Ảnh | Ảnh | Không cần |
| SAL-INV | Hóa đơn mới | 131 | 511, 33311 | Đã có |
| SAL-OTH | Hóa đơn thu nhập khác | 131 | 711 theo dòng, 33311 | Mới |

- SAL-INV-REV không quyết định trạng thái "đã ghi sổ" của hóa đơn mới.
- Hai sự kiện vào sổ theo thứ tự nào cũng ra cùng số.

**Báo cáo doanh thu:** ở ngày hóa đơn mới có thêm phần âm của hóa đơn cũ và phần dương của hóa đơn mới, kể cả số lượng và giá vốn, nên chỉ còn lại phần chênh doanh thu. Hóa đơn 711 không vào báo cáo này. Số "đã giao chưa lên hóa đơn" ở trang tổng quan cũng phải bù phần của hóa đơn cũ, nếu không một lần giao bị trừ hai lần.

**Lưu chuyển tiền tệ:** trả tiền khách ghi giảm chỉ tiêu 01, theo quy tắc đối ứng 131 sẵn có **[CM]**.

## 9. Quyết định đã duyệt

| Mã | Quyết định | Vì sao | Mục |
|---|---|---|---|
| TK-148 | Trả khách là loại mới của phiếu chi, không thêm quyền | Cùng kiểm soát, sao kê, lệnh chuyển tiền | 4 |
| TK-149 | Phải chỉ rõ từng khoản, tổng bằng đúng số chi | Không có khoản chi treo ở 131 | 4 |
| TK-150 | Phiếu chờ duyệt giữ số của khoản nó trả | Hai người không trả cùng một khoản hai lần | 4 |
| TK-151 | Khách còn nợ hóa đơn khác thì chỉ cảnh báo | Có khi hai bên đã thỏa thuận trả riêng | 4 |
| TK-152 | Cặp tách nhiệm mới `SOD-CUSTOMER-BANK-PAYMENT`: sửa tài khoản khách và duyệt phiếu chi | Nay tiền đi tới tài khoản đó | 4 |
| TK-153 | Sửa thông tin đối tác dùng quyền tạo, duyệt sẵn có; duyệt cần đăng nhập hai lớp | Không phải giao thêm quyền; đổi tên nhà cung cấp là đường lừa đảo | 5 |
| TK-154 | Có liên kết bù trừ mà đổi mã số thuế gốc thì phải ngừng liên kết trước | Liên kết chỉ đúng khi hai bên cùng mã số thuế | 5 |
| TK-155 | Hóa đơn giữ bản chụp người mua lúc gửi phát hành | Hóa đơn điều chỉnh phải ghi đúng người mua của hóa đơn gốc | 5 |
| TK-156 | Hủy dựa vào kết quả "từ chối", không dựa vào trạng thái "lỗi" | Tránh phát hành hai hóa đơn | 6 |
| TK-157 | Hủy áp dụng cả chứng từ trả lại, giảm giá bị từ chối | Chúng kẹt y như hóa đơn; bản yêu cầu chưa nêu | 6 |
| TK-158 | Hóa đơn thay thế không đổi số lượng | Số lượng theo phiếu giao; giao sai có đường trả hàng | 7 |
| TK-159 | Bắt nhập số, ngày văn bản thỏa thuận khi người mua có mã số thuế | Thông tư bắt buộc; hệ thống chưa lưu tệp nên giữ số để tra | 7 |
| TK-160 | Chỉ sai tên, địa chỉ thì không cho thay thế | Thông tư quy định thông báo, không lập lại | 7 |
| TK-161 | Duyệt hóa đơn thay thế cần đăng nhập hai lớp | Nó đảo một chứng từ đã ghi sổ, như mọi phiếu đảo | 7 |
| TK-162 | Thuế suất theo ngày hóa đơn cũ **[CM]** | Việc bán xảy ra ngày đó; thuế suất có thể đã đổi | 7 |
| TK-163 | Hạn thu tính từ ngày hóa đơn cũ **[CM]** | Sửa hóa đơn không cho khách thêm ngày nợ | 7 |
| TK-164 | Đang chờ thay thế thì không trả lại hàng trên hóa đơn cũ | Trả lại sẽ mất chỗ dựa khi hóa đơn cũ hết hiệu lực | 7 |
| TK-165 | Hóa đơn thu nhập khác nằm chung bảng, chung quyền với hóa đơn bán | Dùng lại phát hành, thu tiền, hủy, thay thế | 8 |
| TK-166 | Chỉ nhận tài khoản 711 | Bán dịch vụ thường xuyên ngoài phạm vi đợt này | 8 |
| TK-167 | Báo cáo doanh thu ghi chênh lệch vào ngày hóa đơn mới | Khớp sổ cái; số tháng cũ không đổi | 8 |

## 10. Chia phần, test, triển khai

| Phần | Nội dung |
|---|---|
| 3a | Sửa thông tin đối tác; phiếu chi trả khách |
| 3b | Hủy khi bị từ chối; hóa đơn thay thế; gateway; view báo cáo |
| 3c | Hóa đơn thu nhập khác |

**Test phải có:**

- Tình huống 15–22 ở [data/README.md](data/README.md), so đúng từng số.
- SAL-INV và SAL-INV-REV vào sổ theo cả hai thứ tự; chuỗi hai lần thay thế; phiếu thu nêu hóa đơn cũ vào sổ sau khi thay thế.
- Đảo phiếu thu đã chuyển sang hóa đơn mới: hóa đơn mới mở lại, hóa đơn cũ vẫn bằng 0.
- Khớp tay chen vào giữa lúc duyệt và lúc phát hành: sự kiện vào hàng đợi, hủy lần khớp rồi hạch toán lại thì qua.
- Từng dòng của bảng ở mục 6 và 7; hai lý do cùng lúc thì báo cả hai.
- Chạy cùng lúc: hai phiếu chi cùng một khoản; hủy và gửi lại; hai hóa đơn thay thế; thay thế và trả lại hàng. Chỉ một bên qua.
- Sau mỗi tình huống: tổng công nợ mở bằng số dư 131, báo cáo lãi gộp khớp sổ cái, số đã giao chưa lên hóa đơn đúng.
- Doanh nghiệp khác không thấy đề nghị, phiếu chi, hóa đơn.

**Triển khai:**

- 3b: nâng cấp gateway trước lõi. Gateway cũ không nhận việc `EINVOICE_REPLACE`, hóa đơn sẽ báo "không gửi được" và phải bấm gửi lại.
- Mỗi phần có loại sự kiện mới, nên dừng hết core-worker cũ trước (`STOP_WORKERS_FIRST=1`).
- Doanh nghiệp đang dùng thêm tay hai quy tắc: FIN-CUS-REF (3a), SAL-OTH (3c). Thiếu thì sự kiện nằm ở hàng đợi lỗi, không ghi sai.
- Người đang giữ cả hai quyền của cặp TK-152 vẫn giữ; cặp chỉ chặn từ lần giao vai trò sau.
- Khoản đã trả khách bằng phiếu kế toán trước đây giữ nguyên. Đừng lập lại bằng phiếu chi.
