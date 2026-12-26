# Bổ sung sau GĐ 5 · Bản yêu cầu: nghiệp vụ còn thiếu trước khi dùng thật

- **Trạng thái:** Đã duyệt (2026-12-26): người dùng chốt cả 26 điểm ở mục 9 theo cột "Đề xuất". Chưa có code.
- **Nguồn:** [danh sách việc tồn](../viec-ton.md) mục B1; đặc tả [mục 4](../../spec/04-quy-trinh.md), [6](../../spec/06-hach-toan.md), [10](../../spec/10-phan-quyen.md), [12](../../spec/12-luu-tru.md); ADR dẫn ở từng mục.
- **Thứ tự tài liệu:** yêu cầu (tài liệu này) → ADR → thiết kế và số liệu tính tay → code từng lát.
- **Cách đọc:** yêu cầu có mã (`DC-…` đảo chứng từ tiền, `MH-…` mua hàng, `BH-…` bán hàng, `TS-…` tài sản, `TX-…` thuế và cuối năm). Điểm cần chốt có mã `Q-…`. **[CM]** là điểm cần kế toán đối chiếu.

## 1. Vì sao cần, và coi là xong khi nào

Hệ thống hiện ghi đúng khi mọi việc suôn sẻ. Khi có việc phải làm lại (thu nhầm, trả hàng, hóa đơn sai, bán máy cũ), kế toán phải tự lập phiếu kế toán. Cách đó sai ở ba chỗ:

- Phiếu kế toán chỉ sửa sổ cái. Số còn phải trả của đơn mua, thẻ tài sản, đợt chi lương vẫn giữ số cũ.
- Công nợ theo từng hóa đơn phải khớp lại bằng tay.
- Bộ phận nghiệp vụ không thấy việc đã được sửa.

**Xong khi** mỗi tình huống dưới đây làm được bằng chứng từ riêng, có duyệt, và sau đó sổ cái, công nợ, tồn kho, thẻ tài sản khớp nhau mà không cần phiếu kế toán.

## 2. Quy định đã đổi so với tài liệu cũ

Khi tra cứu cho tài liệu này (2026-12-26), tôi thấy quy định về hóa đơn đã thay:

- **Nghị định 254/2026/NĐ-CP** thay NĐ 123/2020 và NĐ 70/2025 từ 01/07/2026 ([THƯ VIỆN PHÁP LUẬT](https://thuvienphapluat.vn/phap-luat-doanh-nghiep/bai-viet/chinh-thuc-da-co-nghi-dinh-thay-the-nghi-dinh-123-va-nghi-dinh-70-ve-hoa-don-dien-tu-nghi-dinh-254-2026-nd-cp-22136.html), [MISA](https://amis.misa.vn/279369/nghi-dinh-254-2026/)).
- **Thông tư 91/2026/TT-BTC** hướng dẫn xử lý hóa đơn sai và trả lại hàng, chủ yếu ở Điều 10 ([LuatVietnam](https://luatvietnam.vn/thue-phi-le-phi/huong-dan-xu-ly-hoa-don-dien-tu-trong-truong-hop-tra-lai-hang-hoa-dich-vu-theo-thong-tu-91-2026-tt-btc-565-110601-article.html), [meInvoice](https://www.meinvoice.vn/tin-tuc/13508/xu-ly-hoa-don-dien-tu-co-sai-sot/)).

Cập nhật cùng ngày: đã đọc [Thông tư 91/2026 trên Công báo](https://congbao.chinhphu.vn/van-ban/thong-tu-so-91-2026-tt-btc-470171/67424.htm). Bốn dòng đầu của bảng dưới theo bản đó.

Đặc tả mục 14, ADR 0049, thiết kế và bản yêu cầu GĐ 2 còn dẫn hai nghị định cũ (Q-3).

| Quy định | Nội dung dùng ở đây | Mức chắc chắn |
|---|---|---|
| Trả lại hàng | Người bán lập hóa đơn điều chỉnh. Hai bên có thỏa thuận thì người mua lập hóa đơn trả lại | Đã đọc Thông tư 91, Điều 10 khoản 5c |
| Hóa đơn sai mã số thuế, số tiền, thuế suất, hàng hóa | Người bán chọn điều chỉnh hoặc thay thế; đã chọn cách nào thì các lần sau theo cách đó | Đã đọc, khoản 1b và 6a |
| Hóa đơn chỉ sai tên, địa chỉ người mua | Thông báo cho người mua và cơ quan thuế (mẫu 04/SS-HĐĐT), không lập lại hóa đơn | Đã đọc, khoản 1a |
| Văn bản thỏa thuận khi sửa hóa đơn | **Bắt buộc** khi người mua là tổ chức, hộ hoặc cá nhân kinh doanh; cá nhân thì chỉ thông báo | Đã đọc, khoản 1b |
| Thuế suất thu nhập doanh nghiệp | 15% khi doanh thu năm trước tới 3 tỷ, 17% khi trên 3 tới 50 tỷ, còn lại 20% ([LuatVietnam](https://luatvietnam.vn/thue-phi-le-phi/thue-suat-thue-tndn-moi-nhat-theo-luat-so-67-2025-qh15-565-104201-article.html), trích Điều 10 Luật 67/2025/QH15) | Khá chắc |
| Chuyển lỗ | Tối đa 5 năm liên tục, tính từ năm sau năm lỗ ([MISA](https://sme.misa.vn/350011/nghi-dinh-320-ve-thue-tndn/), NĐ 320/2025) | Bài phân tích |
| Tạm nộp theo quý | Hạn ngày 30 của tháng đầu quý sau; bốn quý phải đạt ít nhất 80% số quyết toán năm ([THƯ VIỆN PHÁP LUẬT](https://thuvienphapluat.vn/phap-luat-doanh-nghiep/bai-viet/quy-dinh-ve-tam-nop-thue-tndn-2026-han-nop-cach-tinh-huong-dan-nop-20725.html)) | Bài phân tích; luật quản lý thuế mới có hiệu lực từ 01/07/2026 nên phải đối chiếu lại |

Các con số này **không viết cứng**: nạp vào `plt.legal_param` như thuế suất GTGT.

## 3. Đảo phiếu thu, phiếu chi

| Mã | Yêu cầu |
|---|---|
| DC-1 | Phiếu thu, phiếu chi đã ghi sổ có nút "đảo": lập phiếu đảo nháp mang đúng số của phiếu gốc, kèm lý do, đi cùng luồng duyệt. Duyệt phiếu đảo cần đăng nhập hai lớp, như phiếu kế toán |
| DC-2 | Ghi sổ phiếu đảo thì bút toán đổi bên đúng số gốc, và hóa đơn mà phiếu gốc đã đóng **mở lại** đúng số tiền đó |
| DC-3 | Một phiếu chỉ đảo một lần, không đảo phiếu đảo |
| DC-4 | Phiếu chi lương, tạm ứng bị đảo thì đợt chi hoặc tạm ứng trở lại "chưa chi". Phiếu nộp bảo hiểm, thuế bị đảo thì số còn phải nộp tăng lại. Tạm ứng đã trừ vào bảng lương thì phải đảo bảng lương trước |
| DC-5 | Phiếu chi nằm trong lệnh chuyển tiền: lệnh chưa xuất tệp thì hủy lệnh trước; đã xuất thì phải ghi "ngân hàng chưa trả" trước, trừ trường hợp DC-6 |
| DC-6 | Tiền đã đi rồi ngân hàng trả lại: phiếu đảo khớp được với dòng tiền **vào** của sao kê, phiếu gốc vẫn khớp với dòng tiền ra |
| DC-7 | Ngân hàng trả lại lương của **một vài người**: lập phiếu thu hoàn lương (Nợ quỹ / Có 334) thay cho phiếu kế toán hiện nay ([ADR 0059](../../adr/0059-chi-luong-nop-bao-hiem-va-thue.md)) |
| DC-8 | Hủy tạm ứng lương đã duyệt mà chưa chi, kèm lý do. Đang có phiếu chi giữ thì không hủy được |

Hiện hóa đơn mở lại khi đảo mới chỉ làm cho chứng từ bù trừ. Phiếu thu, chi dùng loại khớp khác (`REFERENCE`) nên phải viết thêm.

## 4. Mua hàng

| Mã | Yêu cầu |
|---|---|
| MH-1 | **Đảo hóa đơn mua** ghi nhầm, cho cả ba loại hàng hóa, dịch vụ, tài sản. Số còn được lập hóa đơn của lần nhận hàng trở lại như trước |
| MH-2 | Không đảo được khi hóa đơn đã trả tiền hoặc bù trừ (phải đảo phiếu chi trước), dòng dịch vụ đã gắn phiếu bảo trì, tài sản đã khấu hao, hoặc đã có hàng trả lại theo hóa đơn đó |
| MH-3 | **Trả hàng cho nhà cung cấp:** xuất kho hàng trả từ đúng lần nhận, một phần hoặc toàn bộ. Số trả không vượt số đã nhận trừ số đã trả |
| MH-4 | Hàng trả đã có hóa đơn thì ghi giảm công nợ và thuế đầu vào theo hóa đơn điều chỉnh của nhà cung cấp. Chưa có hóa đơn thì chỉ giảm số còn chờ hóa đơn |
| MH-5 | **Giảm giá** của nhà cung cấp mà không trả hàng (hàng kém chất lượng, chiết khấu sau mua): ghi giảm công nợ, thuế và giá trị tồn |
| MH-6 | Đã trả tiền rồi mới trả hàng: nhà cung cấp hoàn tiền bằng phiếu thu (Nợ quỹ / Có 331), hoặc để trừ vào lần mua sau |
| MH-7 | **Chi phí mua hàng** (vận chuyển, bốc dỡ, bảo hiểm) chia vào giá trị tồn của một hoặc nhiều lần nhận. Phần của hàng đã xuất vào giá vốn, như cách hóa đơn mua xử lý lệch giá |

Bút toán trả hàng, ví dụ nhận 100 cái giá 10.000, thuế 10%, trả lại 20 cái, giá bình quân lúc trả là 10.200:

| Bước | Nợ | Có |
|---|---|---|
| Xuất kho hàng trả | 3388: 200.000; 632: 4.000 | 152: 204.000 |
| Hóa đơn điều chỉnh của nhà cung cấp | 331: 220.000 | 3388: 200.000; 1331: 20.000 |

Hai bước làm trước hay sau đều được, 3388 về 0 khi đủ cả hai. Đây là chiều ngược của cách ghi hàng mua ở [ADR 0048](../../adr/0048-hach-toan-mua-ban-hang.md).

## 5. Bán hàng

| Mã | Yêu cầu |
|---|---|
| BH-1 | **Trả lại tiền cho khách** bằng phiếu chi (Nợ 131 / Có quỹ), khi khách đã trả tiền rồi trả hàng, trả thừa, hoặc hủy đơn đã đặt cọc. Số chi không vượt số doanh nghiệp đang nợ khách, chỉ rõ từng khoản |
| BH-2 | Chi qua ngân hàng thì dùng tài khoản của khách trong danh mục, và có cùng kiểm soát như trả nhà cung cấp (bản chụp, thêm một cấp duyệt khi tài khoản mới đổi trong 7 ngày) |
| BH-3 | **Hủy hóa đơn bị từ chối phát hành:** số đã lập hóa đơn được trả lại, hóa đơn không còn tính vào hạn mức công nợ. Chỉ khi nhà cung cấp hóa đơn đã **từ chối rõ ràng**; chưa biết kết quả thì không cho hủy, vì có thể hóa đơn đã phát hành |
| BH-4 | **Hóa đơn thay thế** cho hóa đơn đã phát hành mà sai mã số thuế, đơn giá hoặc thuế suất. Hóa đơn cũ hết hiệu lực, công nợ và tiền đã thu chuyển sang hóa đơn mới |
| BH-5 | Sửa được **tên và mã số thuế** của khách hàng, nhà cung cấp đã duyệt. Hiện hai trường này khóa cứng, nên hóa đơn bị từ chối vì sai mã số thuế không có đường sửa |
| BH-6 | **Hóa đơn thu nhập khác:** bán tài sản thanh lý, phế liệu ngoài kho. Dòng ghi tay, doanh thu vào 711 |

## 6. Tài sản cố định và chi phí chờ phân bổ

| Mã | Yêu cầu |
|---|---|
| TS-1 | **Chứng từ thanh lý, nhượng bán** nhiều thẻ một lần: ngày, lý do, số biên bản. Lưu `R10` theo mục 12 |
| TS-2 | Ghi nốt khấu hao tới tháng thanh lý, rồi ghi Nợ 214, Nợ 811 giá trị còn lại / Có 211, 213. Thẻ chuyển "đã thanh lý", không khấu hao nữa |
| TS-3 | Tiền bán đi qua hóa đơn thu nhập khác (BH-6), chi phí thanh lý qua hóa đơn mua dịch vụ với tài khoản 811 |
| TS-4 | Đảo được chứng từ thanh lý khi chưa có tháng khấu hao nào chạy sau đó |
| TS-5 | **Đảo chứng từ ghi tăng tài sản** và **ghi nhận chi phí 242** khi thẻ chưa khấu hao, chưa phân bổ. Thẻ chuyển "đã hủy" |
| TS-6 | **Kết thúc sớm thẻ 242** (công cụ hỏng, mất): phần chưa phân bổ vào chi phí một lần. Hiện sửa bằng phiếu kế toán thì thẻ vẫn phân bổ tiếp, thành tính hai lần |
| TS-7 | Thiết bị của phân hệ bảo trì gắn thẻ đã thanh lý thì chỉ báo để người phụ trách ngừng dùng, không tự ngừng |

## 7. Thuế và cuối năm

| Mã | Yêu cầu |
|---|---|
| TX-1 | **Nộp thuế bằng phiếu chi:** chọn loại thuế (GTGT, thu nhập doanh nghiệp, loại khác của nhóm 333), kỳ và số tiền. Ghi Nợ 333x / Có quỹ. Thuế thu nhập cá nhân giữ đường riêng của bảng lương |
| TX-2 | Màn hình cho thấy số dư còn phải nộp của loại thuế đó trên sổ cái. Nộp nhiều hơn thì cảnh báo, không chặn |
| TX-3 | **Chứng từ thuế thu nhập doanh nghiệp** theo quý và theo năm. Hệ thống lấy lợi nhuận trước thuế từ sổ cái; kế toán nhập các khoản điều chỉnh tăng, giảm và lỗ được chuyển; hệ thống nhân thuế suất |
| TX-4 | Ghi Nợ 82111 / Có 3334. Chứng từ năm ghi phần chênh so với các quý, tăng hoặc giảm |
| TX-5 | Báo khi bốn quý chưa đạt 80% số cả năm |
| TX-6 | **Chuyển lợi nhuận đầu năm:** toàn bộ số dư 4212 của năm trước sang 4211, ngày 01/01. Lãi ghi Nợ 4212 / Có 4211, lỗ ghi ngược lại |
| TX-7 | Năm trước có bút toán bổ sung sau khi đã chuyển thì lập thêm chứng từ cho phần còn lại |

Thứ tự cuối kỳ: khấu hao, phân bổ, giá thành → thuế GTGT → **thuế thu nhập doanh nghiệp** → kết chuyển → khóa kỳ. Thuế phải ghi trước khi kết chuyển vì 821 cũng kết chuyển sang 911.

## 8. Những gì không làm ở đây

- Tờ khai thuế nộp cho cơ quan thuế, hoàn thuế, thuế tối thiểu toàn cầu (82112), thuế hoãn lại (8212).
- Thuế nhập khẩu và thuế GTGT hàng nhập khẩu trong chi phí mua hàng.
- Đánh giá lại tài sản, góp vốn bằng tài sản, sửa chữa lớn làm tăng nguyên giá.
- Bán dịch vụ thường xuyên (doanh thu 511 không qua kho). Hóa đơn thu nhập khác chỉ dành cho 711.
- Chia lợi nhuận, trích quỹ từ 421: vẫn dùng phiếu kế toán.
- Nối nhà cung cấp hóa đơn thật. Hóa đơn thay thế chạy với bản giả lập, như hóa đơn thường hiện nay.
- Giao diện: làm ở nhóm C ngay sau đợt này.

## 9. Điểm cần chốt

Người dùng chốt cả 26 điểm theo cột "Đề xuất" ngày 2026-12-26.

### 9.1 Phạm vi

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-1 | **Làm hết hay làm một phần** | (a) Cả chín việc của B1. (b) Chỉ đảo phiếu thu chi, trả hàng, trả tiền khách; phần tài sản và thuế vẫn dùng phiếu kế toán | **(a)**, chia năm lát, dừng được sau mỗi lát. Tài sản và thuế đứng sau vì mỗi năm chỉ làm vài lần |
| Q-2 | **Thêm ba việc ngoài danh sách** | Khi viết mới thấy thiếu: sửa mã số thuế đối tác đã duyệt (BH-5), hóa đơn thu nhập khác (BH-6), kết thúc sớm thẻ 242 (TS-6) | **Thêm cả ba.** Thiếu BH-5 thì hủy rồi lập lại hóa đơn vẫn sai như cũ; thiếu BH-6 thì bán tài sản không có hóa đơn |
| Q-3 | **Tài liệu còn dẫn nghị định đã hết hiệu lực** | (a) Sửa ngay ở đầu lát 1. (b) Để tới khi nối nhà cung cấp hóa đơn thật | **(a)**: sửa đặc tả mục 14 (cả docx), ADR 0049 thêm mục cập nhật. Đọc văn bản gốc NĐ 254/2026 và TT 91/2026 trước khi thiết kế lát 3 |

### 9.2 Đảo phiếu thu, phiếu chi

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-4 | **Bút toán đảo lập thế nào** | (a) Mỗi loại phiếu một quy tắc hạch toán "đảo", doanh nghiệp đã có phải thêm tay. (b) Hệ thống lấy đúng bút toán gốc rồi đổi bên | **ADR. (b)**: luôn đúng số kể cả khi quy tắc đã đổi, và không phải thêm quy tắc. Riêng hóa đơn mua hàng hóa vẫn cần quy tắc, vì phần lệch giá phải tính lại theo tồn hiện tại |
| Q-5 | **Ngày của phiếu đảo** **[CM]** | (a) Buộc trùng ngày phiếu gốc. (b) Người lập chọn, không trước ngày gốc, trong kỳ còn mở | **(b)**: phiếu tháng trước sai mà tháng đã khóa thì đảo ở tháng này; ngân hàng trả tiền lại cũng là ngày khác |
| Q-6 | **Khoản công nợ đã khớp tay sau đó** | Phiếu thu có phần ứng trước, kế toán đã khớp tay với hóa đơn khác. (a) Hệ thống tự gỡ. (b) Từ chối, chỉ ra lần khớp phải hủy trước | **(b)**. Phần do chính phiếu đóng thì tự gỡ; phần người khác làm thì người đó phải biết |
| Q-7 | **Ai được đảo** | (a) Thêm quyền riêng. (b) Quyền lập và quyền duyệt sẵn có, duyệt cần đăng nhập hai lớp | **(b)**, như phiếu kế toán, bảng lương |

### 9.3 Mua hàng

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-8 | **Giá của hàng trả lại** **[CM]** | (a) Xuất theo giá xuất kho hiện tại, chênh so với giá hóa đơn vào 632. (b) Xuất đúng giá đã mua: tồn có thể âm giá trị khi giá đã trộn | **(a)**: công nợ giảm đúng giá hóa đơn, tồn kho giảm đúng cách tính giá |
| Q-9 | **Trả hàng gồm mấy chứng từ** | (a) Một. (b) Phiếu xuất trả hàng ở kho và chứng từ giảm công nợ ở mua hàng, hai người làm | **(b)**, giống hàng bán bị trả lại. Kho không cần biết giá, kế toán không cần đụng vào hàng |
| Q-10 | **Ai lập hóa đơn khi trả hàng** **[CM]** | Mặc định nhà cung cấp lập hóa đơn điều chỉnh; hai bên có thể thỏa thuận để bên mua lập. (a) Chỉ hỗ trợ trường hợp mặc định, nhập số hóa đơn nhận được. (b) Cả hai | **(a)**. Trường hợp bên mua lập thì lập ở phần mềm của nhà cung cấp hóa đơn rồi nhập số vào |
| Q-11 | **Trả hàng xong có được nhận bù theo đơn cũ không** | (a) Không, lập đơn mua mới. (b) Có, tùy chọn trên phiếu trả | **(a)**: đơn mua giữ nguyên nghĩa "đã nhận đủ". Có thể xem lại khi khách hay đổi hàng |
| Q-12 | **Chia chi phí mua hàng theo gì** **[CM]** | (a) Giá trị hàng. (b) Số lượng. (c) Người lập chọn một trong hai, rồi sửa được từng dòng | **(c)**, mặc định theo giá trị. Tổng các dòng phải bằng đúng số trên hóa đơn |
| Q-13 | **Đảo hóa đơn mua hàng hóa khi hàng đã xuất bớt** | (a) Từ chối. (b) Cho đảo, phần lệch giá chia lại theo số còn tồn lúc đảo | **(b)**: từ chối thì gần như không đảo được. Số lệch rơi vào 632 là phần của hàng đã xuất |

### 9.4 Bán hàng

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-14 | **Biết khách còn dư bao nhiêu để trả lại** | Tài chính không được gọi kế toán. (a) Không kiểm, để kế toán tự xem. (b) Cổng do `finance` khai, `accounting` cài, như kiểm hạn mức công nợ | **ADR. (b)**: chi nhầm cho khách là mất tiền thật nên phải chặn |
| Q-15 | **Ai hủy hóa đơn bị từ chối** | (a) Người có quyền duyệt hóa đơn, kèm lý do, một bước. (b) Lập phiếu hủy có duyệt | **(a)**: hóa đơn chưa phát hành, chưa vào sổ. Số `HDB-…` đã cấp vẫn giữ, ghi "đã hủy" |
| Q-16 | **Sai thì điều chỉnh hay thay thế** **[CM]** | Hiện chỉ điều chỉnh **giảm** được, qua hàng trả lại và giảm giá. (a) Thêm thay thế, dùng cho mọi sai sót khác. (b) Thêm cả điều chỉnh tăng | **(a)**: một cách làm cho sai mã số thuế, đơn giá, thuế suất. Hóa đơn đã từng điều chỉnh thì không thay thế được nữa, theo Thông tư 91 |
| Q-17 | **Bút toán của hóa đơn thay thế** **[CM]** | (a) Đảo bút toán cũ và ghi bút toán mới, cùng ngày hóa đơn thay thế. (b) Chỉ ghi phần chênh | **(a)**: sổ rõ ràng. Tiền khách đã trả tự khớp sang hóa đơn mới, thừa thì thành trả trước. Có thể phải khai bổ sung thuế của tháng cũ, kế toán tự làm |
| Q-18 | **Sửa mã số thuế, tên đối tác đã duyệt** | (a) Sửa thẳng, có nhật ký. (b) Lập đề nghị sửa, người khác duyệt, như tăng hạn mức công nợ | **(b)**: đổi tên và mã số thuế nhà cung cấp là một đường lừa đảo quen thuộc. Chứng từ cũ giữ thông tin cũ |

### 9.5 Tài sản

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-19 | **Tháng thanh lý có khấu hao không** **[CM]** | (a) Có, đủ tháng đó. (b) Không, dừng ở tháng trước | **(a)**: hiện khấu hao bắt đầu từ **tháng sau** tháng đưa vào dùng, nên dừng sau tháng thanh lý là đủ số tháng |
| Q-20 | **Ghi lãi lỗ thanh lý** **[CM]** | (a) Thu vào 711, giá trị còn lại và chi phí vào 811, báo cáo tự bù trừ. (b) Bù trừ ngay lúc ghi sổ | **(a)**: theo hướng dẫn chung về 711 và 811, và tra lại được từng phần |
| Q-21 | **Hóa đơn bán tài sản nối với chứng từ thanh lý thế nào** | `sales` không được gọi `accounting`. (a) Hai chứng từ độc lập, chứng từ thanh lý ghi số hóa đơn. (b) Một chứng từ làm cả hai | **(a)**. Màn hình thanh lý báo khi có hình thức "nhượng bán" mà chưa có số hóa đơn |
| Q-22 | **Kết thúc sớm thẻ 242** | (a) Dùng chung chứng từ thanh lý. (b) Chứng từ riêng | **(a)**: cùng một việc "ghi giảm", dòng là thẻ tài sản hoặc thẻ 242 |

### 9.6 Thuế và cuối năm

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-23 | **Tính thuế thu nhập doanh nghiệp tới đâu** **[CM]** | (a) Chỉ ghi số kế toán đã tính ở ngoài. (b) Hệ thống lấy lợi nhuận, kế toán nhập điều chỉnh và lỗ chuyển, hệ thống tính ra thuế. (c) Tự nhận ra chi phí không được trừ | **ADR. (b)**. (c) cần biết từng khoản chi có đủ chứng từ, trả bằng gì, nên không làm được chắc chắn |
| Q-24 | **Chọn mức 15%, 17%, 20%** **[CM]** | (a) Hệ thống tự chọn theo doanh thu năm trước trên sổ. (b) Hệ thống gợi ý, kế toán xác nhận | **(b)**: năm đầu dùng hệ thống thì sổ chưa có doanh thu năm trước, và công ty con, công ty liên kết có thể không được mức thấp |
| Q-25 | **Tính cho cả doanh nghiệp hay từng pháp nhân** | (a) Cả doanh nghiệp, như báo cáo tài chính hiện nay. (b) Từng pháp nhân | **(a)**. Sổ cái hiện chưa lập báo cáo tài chính riêng cho từng pháp nhân |
| Q-26 | **Chuyển 4212 sang 4211: bắt buộc trước khi khóa tháng 1 không** **[CM]** | (a) Bắt buộc. (b) Chỉ nhắc | **(a)**: quên thì báo cáo cả năm lẫn lợi nhuận hai năm. Năm trước còn sửa thì lập chứng từ bổ sung (TX-7) |

## 10. Cổng kiểm tra

Test cổng `BoSungGateIT` chạy qua REST như `Gd2GateIT`, so với số tính tay viết **trước** khi code:

1. Thu tiền một hóa đơn, đảo, thu lại: công nợ và tiền đúng ở cả ba thời điểm.
2. Chi lương, ngân hàng trả lại toàn bộ và trả lại một người: 334 và đợt chi khớp nhau.
3. Mua 100, nhập hóa đơn, cộng chi phí vận chuyển, trả lại 20, được hoàn tiền: tồn kho bằng sổ cái, 3388 và công nợ nhà cung cấp về 0.
4. Hóa đơn bán bị từ chối, sửa mã số thuế, hủy, lập lại; một hóa đơn khác bị thay thế sau khi khách đã trả tiền.
5. Bán một máy đã khấu hao dở: 211 và 214 hết số của máy đó, báo cáo kết quả kinh doanh ra đúng lãi lỗ.
6. Bốn quý và quyết toán thuế, nộp thuế, kết chuyển, chuyển 4211: báo cáo tài chính năm sau có số đầu năm đúng.
7. Đối chiếu tồn kho, đối chiếu lương và báo cáo lãi gộp của các giai đoạn trước vẫn khớp.

## 11. Dự kiến ADR và các lát

| Lát | Nội dung | ADR dự kiến |
|---|---|---|
| 1 | Đảo phiếu thu, phiếu chi các loại; hoàn lương; hủy tạm ứng; khớp sao kê cho phiếu đảo | 0067 Đảo chứng từ đã hạch toán theo sự kiện |
| 2 | Đảo hóa đơn mua; trả hàng, giảm giá; nhà cung cấp hoàn tiền; chi phí mua hàng | 0068 Hàng trả nhà cung cấp và chi phí mua hàng |
| 3 | Trả tiền khách; sửa thông tin đối tác; hủy, thay thế hóa đơn; hóa đơn thu nhập khác | 0069 Hủy và thay thế hóa đơn bán |
| 4 | Thanh lý, ghi giảm; đảo ghi tăng tài sản và 242 | 0070 Ghi giảm tài sản cố định và chi phí chờ phân bổ |
| 5 | Nộp thuế; thuế thu nhập doanh nghiệp; chuyển 4211; test cổng | 0071 Thuế thu nhập doanh nghiệp và chuyển lợi nhuận đầu năm |

Lát 1 đi trước vì lát 2 và 3 dùng lại cơ chế đảo và gỡ khớp công nợ của nó. Mỗi lát viết thiết kế và số tính tay rồi mới code.
