# GĐ 5 · Bản thiết kế: Ngân hàng (lát 2)

- **Trạng thái:** Đã duyệt (2026-12-25): người dùng duyệt cả 14 quyết định `TK-17`…`TK-30` ở mục 9.
- **Đầu vào:** [bản yêu cầu](yeu-cau.md) (NH-1…NH-5, Q-3, Q-10, Q-11), [ADR 0061](../../adr/0061-lenh-chuyen-tien.md) (lệnh chuyển tiền), [ADR 0037](../../adr/0037-sao-ke-ngan-hang-va-doi-chieu.md) (sao kê). Số liệu tính tay ở [data/README.md](data/README.md) mục 7 và 8.
- **[CM]** là điểm cần kế toán hoặc ngân hàng của doanh nghiệp đối chiếu.

## 1. Phạm vi

| Có | Không |
|---|---|
| Nạp tệp sao kê `.xlsx`, `.csv` theo cột của từng ngân hàng | Đọc `.xls` cũ hoặc PDF: mở bằng Excel rồi lưu thành `.xlsx` |
| Tự khớp khi chắc chắn | Đoán theo số tiền và ngày |
| Lệnh chuyển tiền, xuất tệp Excel hoặc CSV | Điền vào đúng tệp mẫu của ngân hàng (mục 5.4) |
| Chỗ cắm ngân hàng ở gateway để **lấy** sao kê, có bản giả lập | Nối ngân hàng thật; **gửi** lệnh qua API |
| | Tạo phiếu thu từ dòng sao kê; chuyển tiền giữa hai quỹ; ngoại tệ |

Chỉ `finance`, `hr` (một hàm API), `platform` (đọc tệp, quyền) và gateway đổi. Không thêm phụ thuộc module, không có bút toán hay sự kiện hạch toán mới.

## 2. Khai mẫu tệp của từng quỹ

Người có `finance.cash-account:update` khai một lần cho mỗi quỹ ngân hàng, có nhật ký thay đổi.

**Mẫu sao kê** `fin.statement_layout` (`GET|PUT /api/cash-accounts/{id}/statement-layout`):

| Trường | Ý nghĩa |
|---|---|
| Tiêu đề cột ngày, nội dung (một hoặc nhiều cột), số tham chiếu, số dư | Ghi đúng chữ trên tệp; so không phân biệt hoa thường và khoảng trắng thừa. Số tham chiếu và số dư không bắt buộc |
| Số tiền | Hai cột ghi nợ, ghi có; hoặc một cột có dấu |
| Định dạng ngày | `dd/MM/yyyy`, `dd-MM-yyyy`, `yyyy-MM-dd`; phần giờ phía sau bị bỏ |
| Dấu ngăn cách hàng nghìn | `.` hoặc `,` |
| Dấu tách cột của CSV | `,`, `;` hoặc tab |

**Mẫu lệnh chuyển tiền** `fin.transfer_layout` (`…/transfer-layout`): định dạng `XLSX` hoặc `CSV`; danh sách cột theo thứ tự, mỗi cột một tiêu đề và một trong các trường `STT`, `ACCOUNT_NO`, `ACCOUNT_HOLDER`, `BANK_NAME`, `BANK_CODE`, `AMOUNT`, `CONTENT`; số ký tự tối đa của nội dung (mặc định 200); số dòng tối đa (mặc định 1.000); bảng đổi tên ngân hàng trong MEP sang mã của ngân hàng chuyển.

Chưa khai mẫu lệnh thì dùng mẫu chung: STT, số tài khoản, chủ tài khoản, ngân hàng, số tiền, nội dung.

## 3. Nạp sao kê từ tệp

### 3.1 API

- `POST /api/bank-statements/file-preview?cashAccountId=`: đọc thử, không ghi. Trả tổng tiền vào, ra, số dư, 20 dòng đầu, và mọi lỗi. Tệp sai vẫn là 200, chỗ sai nằm ở `errors[]`.
- `POST /api/bank-statements/from-file?cashAccountId=&statementNo=&periodFrom=&periodTo=&openingBalance=&closingBalance=`: đọc rồi ghi.

Thân là tệp thô, tối đa 1 MiB, **vẫn cần `Idempotency-Key`**. Không thêm ngoại lệ nào cho ADR 0030. Quyền `finance.bank-statement:create` như cũ.

### 3.2 Cách đọc

1. Tìm dòng đầu tiên có đủ các tiêu đề đã khai. Các dòng phía trên (tên ngân hàng, kỳ) bị bỏ qua.
2. Đọc từng dòng tới dòng đầu tiên **không có ngày**. Phần còn lại (dòng cộng, chữ ký) bị bỏ qua và được đếm trong kết quả. Thêm khi cài đặt: dòng không có ngày nằm **trước** giao dịch đầu (số dư đầu kỳ) cũng bị bỏ qua; dòng có ngày và số tiền nằm **sau** dòng không có ngày là lỗi, để không âm thầm mất giao dịch khi tệp chen dòng giữa các trang.
3. Một dòng có cả ghi nợ lẫn ghi có, không có số nào, hoặc số lẻ là lỗi.
4. Mọi lỗi báo một lần, kèm số dòng của tệp, tối đa 50 lỗi.

Đọc tệp dùng lại phần đọc thô của khung nhập danh mục, chuyển thành `SheetReader` ở `platform.kernel` với cùng các chốt chặn (tệp nén độc, quá nhiều cột, ô quá dài). Khung nhập danh mục không đổi hành vi.

### 3.3 Không sót, không trùng

- **Có cột số dư:** số dư từng dòng phải nối tiếp nhau, theo thứ tự cũ trước hoặc mới trước. Số dư đầu và cuối suy ra từ đó; người dùng gửi kèm thì phải trùng.
- **Không có cột số dư:** người dùng phải nhập số dư đầu và cuối.
- **Có số tham chiếu:** giao dịch đã có ở sao kê khác của quỹ thì từ chối cả tệp, như hiện nay.
- **Có dòng thiếu số tham chiếu:** kỳ của tệp không được chồng lên sao kê đã nạp của quỹ, vì không phân biệt được hai giao dịch giống nhau.
- **Cùng một tệp:** mã băm nội dung lưu ở `fin.bank_statement.file_sha256`, nạp lại là `409 MEP-FIN-STATEMENT-DUPLICATE`.

Sau bước đọc, dữ liệu đi qua đúng `importStatement` hiện có, nên mọi luật của ADR 0037 giữ nguyên.

## 4. Tự khớp

`POST /api/bank-statements/{id}/auto-match` (`finance.bank-statement:update`; dòng tiền vào cần thêm `finance.receipt:read`, tiền ra cần `finance.payment:read`, thiếu thì bỏ qua các dòng đó). Trả số dòng đã khớp và lý do của các dòng còn lại.

### 4.1 Khi nào coi là chắc chắn

Cùng quỹ, đã duyệt, chưa khớp, và **chỉ đúng một** phiếu thỏa, theo một trong hai dấu hiệu:

| Dấu hiệu | Áp cho |
|---|---|
| Nội dung có số phiếu chi, số phiếu thu hoặc mã lệnh chuyển tiền | Chủ yếu tiền ra |
| Số tham chiếu ngân hàng ghi trên phiếu thu trùng số tham chiếu của dòng | Tiền vào |

Dấu hiệu thứ hai là phần thêm so với Q-10. Khách chuyển tiền không thể biết số phiếu thu của ta, nên chỉ dùng nội dung thì tiền vào gần như không bao giờ tự khớp. Phiếu thu có thêm trường tùy chọn `bankRef`, kế toán chép từ báo có khi lập phiếu.

Nhận số chứng từ trong nội dung: bỏ dấu, viết hoa; chấp nhận mất dấu gạch (`PC2027000001`, `PC 2027 000001`); trước nó không là chữ cái, sau nó không là chữ số. Hai số chứng từ trong một nội dung thì không tự khớp.

### 4.2 Một dòng cho cả lệnh, nhiều dòng cho một phiếu

Ngân hàng có thể ghi nợ một lần cho cả lô, hoặc từng món. Tôi chưa tìm được tài liệu nào nói rõ **[CM]**, nên cho cả hai:

| Trường hợp | Khớp với |
|---|---|
| Ghi nợ một lần cho cả lệnh | Lệnh chuyển tiền; số tiền bằng tổng các phiếu còn hiệu lực trong lệnh |
| Ghi nợ từng nhà cung cấp | Từng phiếu chi, một–một như cũ |
| Ghi nợ từng nhân viên | Phiếu chi lương; nhiều dòng khớp một phiếu, tổng không vượt số tiền phiếu |

- Lệnh đã khớp thì các phiếu trong đó coi như đã khớp, không khớp riêng được; và ngược lại. Lệnh chưa xuất tệp thì chưa khớp được.
- Khớp tay dùng được cả ba cách, cùng điều kiện.
- Dòng tự khớp mang dấu `AUTO`, dòng khớp tay `MANUAL`. Bỏ khớp như cũ.

**Lưu ý về lương:** ghi nợ từng nhân viên thì sao kê hiện lương của từng người, và ai xem được sao kê đều thấy. Nên đăng ký với ngân hàng kiểu ghi nợ một lần **[CM]**.

## 5. Lệnh chuyển tiền

### 5.1 Bảng

| Bảng | Nội dung |
|---|---|
| `fin.transfer_order` | Mã, quỹ, loại (`SUPPLIER`, `PAYROLL`), ngày, trạng thái (`OPEN`, `EXPORTED`, `CANCELLED`), lý do hủy |
| `fin.transfer_order_line` | Phiếu chi, số tiền, trạng thái (`ACTIVE`, `FAILED`, `CANCELLED`), lý do. Chỉ mục duy nhất theo phiếu chi khi `ACTIVE` |
| `fin.transfer_order_export` | Chỉ thêm: người, giờ, số dòng, tổng tiền, SHA-256 nội dung |

### 5.2 Thao tác

| Thao tác | Quyền | Điều kiện |
|---|---|---|
| Danh sách phiếu đưa vào được `GET /api/transfer-orders/candidates?cashAccountId=` | `:create` | Đã duyệt, quỹ ngân hàng, chưa khớp sao kê, chưa ở lệnh khác |
| Lập `POST /api/transfer-orders` | `:create` | Khóa các phiếu theo id rồi kiểm lại điều kiện trên |
| Xuất `POST …/{id}/exports` | `:export` | Không duyệt phiếu nào trong lệnh. Trả id của lần xuất, không trả tệp |
| Tải tệp `GET …/{id}/exports/{exportId}/file` | `:export` | Chính người đã xuất, trong 15 phút |
| Hủy lệnh chưa xuất `POST …/{id}/cancel` | `:create` | |
| Hủy lệnh đã xuất, cùng đường | `:cancel` | Lý do; khác người đã xuất; chưa dòng sao kê nào khớp lệnh hay phiếu của nó |
| Ngân hàng chưa trả một phiếu `POST …/{id}/lines/{lineId}/fail` | `:cancel` | Như trên, cho riêng phiếu đó |

Xuất và tải tách làm hai vì phản hồi của `POST` được lưu lại 24 giờ để chống gửi trùng (ADR 0014). Trả tệp ở đó thì số tài khoản và lương nằm lại trong bảng lưu.

Thêm khi cài đặt:

- Xuất, hủy và ghi phiếu chưa trả đều cần `If-Match`, nên người xuất biết khi lệnh vừa bị đổi.
- Lệnh đã khớp sao kê, hoặc có phiếu đã khớp riêng, thì không xuất lại được.
- Tệp không lưu mà dựng lại lúc tải, giống từng byte với lúc xuất; mã băm là của chính tệp đó. Mẫu tệp đổi giữa hai bước thì `409 MEP-FIN-TRANSFER-ORDER-STALE`.
- Lập, xuất, hủy lệnh và khớp sao kê xếp hàng ở cùng một khóa theo doanh nghiệp.

Lệnh `PAYROLL` khi xuất cần thêm ba quyền mà danh sách chi lương hiện đòi: `hr.payroll:export`, `hr.salary:read`, `hr.employee-bank-account:read`. Lệnh `SUPPLIER` cần thêm `masterdata.supplier-bank-account:read`.

### 5.3 Kiểm lúc lập và lúc xuất

- Hai phiếu cùng số tài khoản nhận không nằm chung một lệnh nhà cung cấp: có ngân hàng chỉ nhận mỗi tài khoản một lần trong tệp.
- Tổng danh sách người nhận do `hr` trả phải bằng số tiền phiếu chi, nếu không thì `409 MEP-FIN-TRANSFER-ORDER-STALE`.
- Mẫu có cột mã ngân hàng mà một tên ngân hàng chưa có mã thì từ chối và liệt kê các tên thiếu.
- Tài khoản nhà cung cấp trong danh mục đã đổi hoặc ngừng dùng sau khi duyệt: chỉ cảnh báo, tệp vẫn theo phiếu đã duyệt.
- Lệnh đã xuất trước đó: cho xuất lại, phản hồi nêu đây là lần thứ mấy.

### 5.4 Tệp

- Số tài khoản và nội dung là ô dạng chữ, số tiền là ô dạng số, tất cả ở trang tính đầu.
- Tên và nội dung bỏ dấu; ký tự ngoài chữ, số và `( ) _ ? ; : . = -` đổi thành khoảng trắng.
- Nội dung bắt đầu bằng số phiếu chi, rồi mã lệnh, rồi diễn giải, cắt ở giới hạn đã khai. Số phiếu luôn còn nguyên khi bị cắt.
- Có ngân hàng đòi giữ nguyên tệp mẫu của họ. Khi đó người dùng chép các dòng sang tệp mẫu. Làm đúng tệp của một ngân hàng cụ thể khi có mẫu thật.

Các giới hạn ở mục 5.3 và 5.4 lấy từ [hướng dẫn của VietABank](https://vietabank.com.vn/uploads/files/tap-tin/huong-dan-su-dung-internet-banking-doanh-nghiep.pdf) (trang 33–36). Ngân hàng khác có thể khác **[CM]**.

## 6. Chỗ cắm ngân hàng ở gateway

`POST /api/bank-statement-requests` (`finance.bank-statement:create`) với quỹ và khoảng ngày tạo một dòng `fin.bank_statement_request` và một việc tích hợp `BANK_STATEMENT_FETCH` (ADR 0049). Kết quả về thì bên nhận ở `finance` gọi cùng đường nạp sao kê ở mục 3.3; lỗi nghiệp vụ ghi vào yêu cầu.

- Gateway: interface `BankProvider`, bản giả lập chỉ chạy ở `dev`. Không có nhà cung cấp thì gateway **vẫn khởi động** và trả "chưa nối ngân hàng"; khác hóa đơn điện tử, vì ở đây còn đường nạp tệp.
- Bộ nhận việc của gateway hiện chỉ biết hóa đơn điện tử: tách để mỗi loại việc có một bên nhận riêng.
- Việc này chỉ đọc. Hỏi lại nhiều lần không gây hại.

Triển khai: gateway trước, rồi lõi, để không gửi loại việc mà gateway cũ chưa biết.

Thêm khi cài đặt:

- Khoảng ngày phải đã qua hết và tối đa 31 ngày. Sao kê của ngày đang chạy còn thiếu giao dịch.
- Ngân hàng không trả số hiệu sao kê nên đặt `NH-<ngày đầu>-<ngày cuối>`; lấy lại cùng khoảng thì bị nhận ra là trùng.
- Khoảng ngày không có giao dịch nào thì yêu cầu là `DONE` mà không có sao kê.
- Ngân hàng không trả lời năm lần (khoảng tám phút) thì gateway báo thất bại để người dùng nạp tệp. Hóa đơn điện tử không bao giờ làm vậy.
- Gateway không lưu giao dịch và không ghi số tài khoản vào nhật ký. Báo lõi không được thì hỏi lại ngân hàng.
- Yêu cầu đã báo "không gửi được" mà kết quả về muộn thì vẫn được nhập.
- Bộ nhận việc của gateway chuyển sang gói `job`, mỗi loại việc là một `JobReceiver`.

## 7. Quyền

| Quyền mới | Nhạy cảm | Hai lớp | Vai trò mẫu nhận |
|---|---|---|---|
| `finance.transfer-order:read` | | | Kế toán viên, Kế toán trưởng, Nhân sự |
| `finance.transfer-order:create` | | | Kế toán viên |
| `finance.transfer-order:export` | có | có | Kế toán viên, Nhân sự |
| `finance.transfer-order:cancel` | | có | Kế toán trưởng |

Kế toán viên không có quyền xem lương nên không xuất được lệnh lương; Nhân sự không có quyền xem tài khoản nhà cung cấp nên chỉ xuất được lệnh lương. Người không có `finance.payment:read` chỉ thấy lệnh lương. Doanh nghiệp đã có phải giao tay.

Nhân sự vừa tính lương vừa xuất tệp, nhưng bảng lương và phiếu chi đều do người khác duyệt, và tệp phải bằng số đã duyệt.

## 8. Chia lát và test

| Lát | Nội dung | Xong khi |
|---|---|---|
| **2a** | Mẫu sao kê, nạp tệp, tự khớp theo số phiếu và số tham chiếu, nhiều dòng một phiếu lương | Tệp mẫu ra đúng mục 7 của số liệu; nạp hai lần không trùng |
| **2b** | Lệnh chuyển tiền, xuất tệp, khớp theo lệnh | Tổng tệp bằng tổng phiếu chi; đúng mục 8 của số liệu |
| **2c** | `BANK_STATEMENT_FETCH` và bản giả lập | Lấy sao kê giả lập qua cả đường lõi – gateway – lõi |

Test bắt buộc ngoài đường thuận:

- Hai người cùng đưa một phiếu vào hai lệnh: đúng một người được.
- Người đã duyệt một cấp của một phiếu xuất tệp: bị từ chối.
- Hủy lệnh đã xuất rồi lập lại: chỉ khi người hủy khác người xuất và chưa khớp sao kê.
- Khớp lệnh rồi khớp riêng phiếu trong lệnh, và ngược lại: bị từ chối.
- Danh mục đổi tài khoản sau khi duyệt: tệp vẫn mang tài khoản cũ.
- Tệp lương không xuất hiện ở log, nhật ký thay đổi hay bảng chống gửi trùng.
- Nội dung `PC-2027-0000012` không khớp với phiếu `PC-2027-000001`.
- Tệp thiếu một dòng ở giữa: số dư không nối tiếp, bị từ chối.

## 9. Quyết định đã duyệt

| Mã | Quyết định | Vì sao | Mục |
|---|---|---|---|
| TK-17 | Khai cột theo tiêu đề của tệp, mỗi quỹ một mẫu | Ngân hàng thêm bớt dòng đầu tệp thì vẫn đọc được | 2 |
| TK-18 | Không đọc `.xls` cũ | Thư viện hiện có không đọc được; Excel lưu lại được trong vài giây | 1 |
| TK-19 | Tệp tối đa 1 MiB, vẫn có `Idempotency-Key` | 2.000 dòng nằm trong mức này; không phải mở thêm ngoại lệ | 3.1 |
| TK-20 | Có cột số dư thì kiểm nối tiếp từng dòng | Bắt được dòng bị sót hoặc bị xóa | 3.3 |
| TK-21 | Thiếu số tham chiếu thì cấm chồng kỳ | Không phân biệt được hai giao dịch giống nhau | 3.3 |
| TK-22 | Thêm số tham chiếu ngân hàng trên phiếu thu làm dấu hiệu tự khớp | Nếu không, tiền vào gần như không tự khớp được | 4.1 |
| TK-23 | Một dòng khớp cả lệnh; nhiều dòng khớp một phiếu lương **[CM]** | Chưa biết ngân hàng ghi nợ kiểu nào | 4.2 |
| TK-24 | Lệnh lương đứng riêng, mỗi lệnh một phiếu | Quyền xem khác nhau | 5.1 |
| TK-25 | Xuất và tải tệp là hai bước; tải trong 15 phút, đúng người xuất | Tệp không nằm lại trong bảng chống gửi trùng; mỗi lần cầm tệp có một dòng ghi nhận | 5.2 |
| TK-26 | Hủy lệnh đã xuất phải là người khác người xuất | Một người không tự mở được đường trả hai lần | 5.2 |
| TK-27 | Tài khoản đổi sau khi duyệt chỉ cảnh báo, tệp theo phiếu đã duyệt | Phiếu đã ghi sổ, không sửa được; người duyệt đã ký số đó | 5.3 |
| TK-28 | Một tài khoản nhận chỉ xuất hiện một lần trong lệnh nhà cung cấp | Có ngân hàng từ chối cả tệp | 5.3 |
| TK-29 | Nhân sự được xuất tệp lương, không phải Kế toán viên | Kế toán viên không được xem lương | 7 |
| TK-30 | Gateway chỉ lấy sao kê, không gửi lệnh | Đọc thì hỏi lại được; gửi sai là mất tiền | 6 |
