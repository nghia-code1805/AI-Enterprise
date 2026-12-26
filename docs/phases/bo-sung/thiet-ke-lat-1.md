# Bổ sung · Bản thiết kế lát 1: đảo phiếu thu, phiếu chi

- **Trạng thái:** Đã duyệt (2026-12-26): người dùng duyệt cả 14 quyết định `TK-115`…`TK-128` ở mục 9. TK-128 nên hỏi lại kế toán.
- **Đầu vào:** [bản yêu cầu](yeu-cau.md) (DC-1…DC-8, Q-4…Q-7), [ADR 0067](../../adr/0067-dao-chung-tu-hach-toan-theo-su-kien.md). Số tính tay ở [data/README.md](data/README.md).
- **[CM]** là điểm cần kế toán đối chiếu. Quyết định đánh số tiếp GĐ 5.

## 1. Phạm vi

| Có | Không |
|---|---|
| Đảo phiếu thu tiền khách, phiếu chi cả năm loại | Đảo hóa đơn mua (lát 2) |
| Phiếu thu hoàn lương khi ngân hàng trả lại | Nhà cung cấp hoàn tiền (lát 2), trả tiền khách (lát 3) |
| Hủy tạm ứng lương đã duyệt, chưa chi | Giao diện |
| Khớp sao kê cho phiếu đảo | Tự nhận ra giao dịch bị trả lại khi không có số phiếu |

## 2. Dữ liệu

| Bảng | Thay đổi |
|---|---|
| `fin.receipt` | Thêm `kind`: `CUSTOMER` (mặc định), `SALARY_RETURN`; `customer_id` trống được khi là hoàn lương. `reversal_of_id` đã có |
| `fin.receipt_salary_line` | Bảng mới: phiếu hoàn lương gồm những dòng đợt chi nào, số tiền từng dòng |
| `fin.bank_statement_line` | Thêm hai loại khớp `RECEIPT_REVERSAL`, `PAYMENT_REVERSAL` |
| `hr.salary_payout_line` | Thêm `return_doc_id`: chứng từ đã ghi nhận tiền quay lại (phiếu thu hoàn lương hoặc phiếu chi đảo); `awaits_receipt`: dòng này cần phiếu thu hoàn lương, mặc định sai để dòng cũ không hiện ra |
| `hr.salary_advance` | Thêm `returned_on`, `return_doc_id` (tiền đã quay lại); `cancelled_on`, `cancelled_by`, `cancel_reason` (hủy khi chưa chi) |
| `hr.contribution_payment` | Thêm `reverses_payment_id`: dòng ngược của một lần nộp. Bảng vẫn chỉ thêm, số vẫn dương, phép cộng lấy dấu theo cột này |
| `acc.posting_event` | Dòng đã ghi sổ được phép không có quy tắc khi là sự kiện đảo |

## 3. Đảo phiếu (DC-1, DC-3)

`POST /api/receipts/{id}/reverse`, `POST /api/payments/{id}/reverse`, thân `{docDate, reason}`; trả phiếu đảo ở trạng thái nháp.

1. Khóa phiếu gốc. Phiếu gốc phải **đã ghi sổ**, không phải phiếu đảo, và chưa có phiếu đảo nào.
2. Chép quỹ, đối tượng, số tiền, các dòng, bản chụp tài khoản. `reason` 10–500 ký tự vào phần diễn giải. `docDate` không trước ngày phiếu gốc; bỏ trống là hôm nay.
3. Phiếu đảo nháp xóa được, không sửa được (`PUT` bị từ chối). Xóa rồi lập lại được.
4. Trình, duyệt, trả về nháp như phiếu thường, cùng luồng duyệt theo số tiền. Không kiểm "khách hàng, quỹ còn đang dùng": phiếu cũ của khách đã ngừng vẫn phải sửa được.
5. Duyệt cần đăng nhập hai lớp ở mọi cấp. Cấp cuối: cấp số `PT-…` hoặc `PC-…`, ghi việc hoàn lại ở `hr` nếu có, phát sự kiện đảo.

Phản hồi của phiếu có thêm `reversalOfId` và `reversedById`.

**Từ chối** (`409 MEP-FIN-NOT-REVERSIBLE`, kèm lý do cụ thể), kiểm lúc lập, lúc trình và mỗi lần duyệt:

| Tình huống | Phải làm trước |
|---|---|
| Phiếu chưa ghi sổ | Chờ hạch toán, hoặc xử lý ở hàng đợi lỗi |
| Tiền của phiếu đã được khớp tay với hóa đơn khác | Hủy lần khớp tay đó |
| Phiếu chi nằm trong lệnh chuyển tiền chưa xuất tệp | Hủy lệnh |
| Lệnh đã xuất tệp mà sao kê chưa khớp | Ghi "ngân hàng chưa trả" cho dòng đó hoặc hủy lệnh; hoặc nạp sao kê trước nếu tiền đã đi |
| Tạm ứng đã trừ vào bảng lương | Đảo bảng lương |
| Đợt chi đã có người được ghi "bị trả lại" | Dùng phiếu thu hoàn lương cho phần còn lại |

## 4. Hạch toán và công nợ (DC-2)

Hai sự kiện mới `fin.ReceiptReversed` (FIN-RCV-REV) và `fin.PaymentReversed` (FIN-PAY-REV) mang id phiếu gốc. FIN-PAY-REV dùng cho cả phiếu trả nhà cung cấp lẫn phiếu chi lương, nộp bảo hiểm, thuế.

Bộ hạch toán gặp sự kiện đảo:

1. Tìm bút toán của phiếu gốc. Đổi bên từng dòng, giữ tài khoản, đối tượng, đơn vị.
2. Kiểm như mọi bút toán (kỳ, tài khoản). Kiểm thêm: khoản công nợ của bút toán gốc không nằm trong lần khớp tay nào còn hiệu lực. Sai thì vào hàng đợi lỗi (`MEP-ACC-REVERSAL-BLOCKED`).
3. Ghi sổ. Trong cùng transaction, sau khi khóa đối tượng:
   - gỡ các lần khớp đích danh mà dòng gốc là bên đi đóng;
   - khớp lại phần của **phiếu khác** nằm chung lần khớp vừa gỡ;
   - khớp dòng đảo với dòng gốc.
4. Đặt phiếu đảo "đã ghi sổ".

Phiếu gốc giữ trạng thái "đã ghi sổ".

## 5. Phiếu chi lương, tạm ứng, bảo hiểm, thuế (DC-4)

`finance` gọi hai hàm mới của `HrApi`: `paymentReversalProblem(paymentId)` lúc lập, trình và mỗi lần duyệt, trả lý do chưa đảo được để phiếu báo bằng `MEP-FIN-NOT-REVERSIBLE`; `reversePayment(paymentId, reversalId, ngày, lý do)` lúc duyệt đủ cấp.

| Loại phiếu | Sau khi đảo |
|---|---|
| Đợt chi lương | Mọi dòng của đợt chi thành "bị trả lại" ở ngày phiếu đảo. Nhân sự lập đợt chi mới cho những người đó, như đã làm khi ngân hàng trả lại |
| Tạm ứng | Tạm ứng ghi "đã hoàn", bảng lương không trừ nữa. Vẫn muốn cho ứng thì lập tạm ứng mới |
| Bảo hiểm, thuế TNCN | Số còn phải nộp của tháng tăng lại đúng số đó, lập phiếu nộp khác được ngay |

**Khác chữ của DC-4:** yêu cầu viết "đợt chi trở lại chưa chi". Nếu xóa dấu đã chi thì đối chiếu lương ở một ngày nằm giữa lần chi và lần đảo sẽ sai. Vì vậy đợt cũ giữ lại làm lịch sử, tiền trả lại thành đợt mới. Người nhận tiền và bảng lương không thấy khác gì.

Đợt chi bị đảo vẫn tính là "đã trả một phần": chi lại sang tháng khác tháng trả dự kiến thì ghi lý do chi muộn, như khi ngân hàng trả lại một người.

Đảo xong hết các đợt chi và khoản nộp của tháng thì đảo được cả bảng lương.

## 6. Phiếu thu hoàn lương (DC-7)

Dùng khi ngân hàng trả lại tiền của một vài người.

1. Nhân sự ghi "bị trả lại" cho từng người như hiện nay (`POST /api/salary-payouts/{id}/lines/{lineId}/return`).
2. Kế toán xem `GET /api/receipts/salary-returns`: các khoản đã trả lại mà chưa có phiếu thu, gồm mã bảng lương, ngày trả lại, số tiền, bốn số cuối tài khoản. **Không có tên người**, vì kế toán tiền không cần xem lương của ai.
3. Lập phiếu thu loại `SALARY_RETURN`, chọn một hay nhiều khoản. Quỹ phải là tài khoản ngân hàng cùng pháp nhân, số tiền bằng tổng các khoản, ngày không trước ngày trả lại.
4. Trình thì giữ các khoản đó, trả về nháp thì nhả. Duyệt đủ cấp phát FIN-SAL-RET: Nợ tài khoản quỹ / Có 334.

Phiếu này đảo được như phiếu thu khác; đảo xong thì các khoản chờ phiếu thu trở lại.

Từ lúc nhân sự ghi trả lại tới lúc phiếu thu vào sổ, đối chiếu lương lệch đúng số đó, như hiện nay.

## 7. Hủy tạm ứng (DC-8)

`POST /api/salary-advances/{id}/cancel` với `If-Match` và lý do 10–500 ký tự, quyền `hr.salary-advance:approve`. Chỉ khi đã duyệt, chưa chi và không phiếu chi nào đang giữ (`409 MEP-HR-PAYABLE-NOT-OPEN`). Số `TUL-…` giữ lại, chứng từ hiện "đã hủy", không chọn được ở phiếu chi.

## 8. Ngân hàng (DC-5, DC-6)

- Dòng tiền **vào** khớp được với phiếu chi đảo, dòng tiền **ra** khớp được với phiếu thu đảo, cùng quỹ, cùng số tiền. Phiếu chi lương đảo nhận nhiều dòng, vì ngân hàng trả lại từng người.
- Tự khớp nhận ra số của phiếu đảo. Nội dung chỉ có số phiếu **gốc** thì cũng khớp vào phiếu đảo khi đúng chiều tiền, vì ngân hàng thường chép lại nội dung cũ.
- Phiếu đang có phiếu đảo, kể cả nháp, và bản thân phiếu đảo không vào được lệnh chuyển tiền.
- Lập phiếu đảo và lập lệnh chuyển tiền xếp hàng ở cùng một khóa, nên không có chuyện vừa đảo vừa gửi đi.
- Phiếu gốc và phiếu đảo do gõ nhầm, tiền không hề chạy: cả hai không khớp sao kê. Danh sách gợi ý có dấu "đã đảo".
- Mỗi loại phiếu một quyền xem: người chỉ xem được phiếu chi thì ở dòng tiền vào chỉ thấy phiếu chi đảo, không thấy phiếu thu. Không xem được loại nào thì `403`.

## 9. Quyết định đã duyệt

| Mã | Quyết định | Vì sao | Mục |
|---|---|---|---|
| TK-115 | Phiếu đảo cùng bảng, cùng dãy số, không sửa được, xóa được khi còn nháp | Như phiếu kế toán đảo; tránh đảo một phần | 3 |
| TK-116 | Chỉ đảo phiếu đã ghi sổ | Chưa có bút toán thì không có gì để đảo; phiếu bị bỏ qua ở hàng đợi thì hạch toán lại rồi mới đảo | 3 |
| TK-117 | Bỏ kiểm "đối tượng, quỹ còn đang dùng" với phiếu đảo | Khách đã ngừng giao dịch vẫn phải sửa được sổ | 3 |
| TK-118 | Lệnh đã xuất tệp mà sao kê chưa khớp thì không cho đảo | Lúc đó chưa biết tiền đã đi hay chưa | 3 |
| TK-119 | Một mã FIN-PAY-REV cho mọi loại phiếu chi | Bút toán đảo lấy từ bút toán gốc nên không cần tách loại | 4 |
| TK-120 | Khớp lại phần của phiếu khác nằm chung lần khớp bị gỡ | Nếu không, đảo một phiếu làm mất phần đã trả của phiếu kia | 4 |
| TK-121 | Kiểm khớp tay hai lần: ở `finance` lúc lập, trình, duyệt và ở bộ hạch toán lúc ghi | Có người có thể khớp tay trong vài giây chờ hạch toán | 3, 4 |
| TK-122 | Đợt chi bị đảo thành "bị trả lại", tạm ứng thành "đã hoàn", không quay về "chưa chi" | Giữ đúng số ở mọi ngày đã qua; dùng lại đường sẵn có | 5 |
| TK-123 | Đợt chi đã có người bị trả lại thì không đảo cả phiếu | Phiếu chi là một khối, đảo cả thì cộng hai lần phần đã hoàn | 3 |
| TK-124 | Nhân sự ghi trả lại trước, kế toán lập phiếu thu sau; kế toán không thấy tên | Lương từng người là dữ liệu nhạy cảm | 6 |
| TK-125 | Ngày phiếu thu hoàn lương có thể sau ngày nhân sự ghi | Tháng đã khóa thì ghi sang tháng sau; đối chiếu nêu phần lệch | 6 |
| TK-126 | Hủy tạm ứng dùng quyền duyệt tạm ứng, một bước | Chưa có tiền ra, chưa vào sổ | 7 |
| TK-127 | Tự khớp phiếu đảo theo cả số phiếu gốc, đúng chiều tiền | Ngân hàng chép lại nội dung cũ khi trả tiền | 8 |
| TK-128 | Thuế, bảo hiểm bị đảo nằm ở "thu khác" của báo cáo dòng tiền **[CM]** | Tổng vẫn đúng; tách ra phải sửa cách phân loại của mọi bút toán đảo | ADR 0067 |

## 10. Chia phần, test, triển khai

| Phần | Nội dung |
|---|---|
| 1a | Cơ chế đảo ở bộ hạch toán và công nợ; đảo phiếu thu, phiếu chi nhà cung cấp; sao kê, lệnh chuyển tiền; sửa đặc tả mục 6 và 14 (cả docx), ADR 0049 (Q-3) |
| 1b | Đảo phiếu chi lương, tạm ứng, bảo hiểm, thuế; phiếu thu hoàn lương; hủy tạm ứng |

**Test phải có:**

- Bảy tình huống ở [data/README.md](data/README.md), so đúng từng số.
- Đổi quy tắc FIN-RCV sau khi thu: bút toán đảo vẫn đúng ảnh bút toán gốc.
- Hai người cùng bấm đảo một phiếu: một người bị từ chối. Lập phiếu đảo và lập lệnh chuyển tiền cùng lúc: một bên bị từ chối.
- Phiếu kế toán đảo vẫn chạy như trước: hóa đơn nhập bằng phiếu kế toán đã thu tiền thì lần khớp giữ nguyên.
- Khớp tay chen vào giữa lúc duyệt và lúc hạch toán: sự kiện vào hàng đợi lỗi; hủy khớp rồi hạch toán lại thì qua.
- Duyệt phiếu đảo khi chưa đăng nhập hai lớp: bị yêu cầu đăng nhập lại.
- Doanh nghiệp khác không thấy, không đảo được phiếu.

**Triển khai:**

- Ba loại sự kiện mới, nên dừng hết core-worker cũ trước (`STOP_WORKERS_FIRST=1`).
- Doanh nghiệp đang dùng thêm tay **một** quy tắc FIN-SAL-RET. Không có quyền mới.
- Phiếu kế toán Nợ 112 / Có 334 đã lập tay cho tiền trả lại trước đây: các dòng đợt chi đó **không** hiện ở danh sách chờ phiếu thu (`awaits_receipt` mặc định sai), nên không thu hai lần. Dòng đã ghi trả lại mà chưa lập phiếu kế toán thì vẫn lập như cách cũ.
