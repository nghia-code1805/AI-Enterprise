# 6. Ma trận hạch toán tự động

Mỗi sự kiện nghiệp vụ được ánh xạ sang bút toán theo hệ thống tài khoản Thông tư 99/2025; quy tắc lưu trong bảng `acc.posting_rule` nên mỗi doanh nghiệp thuê có thể đổi sang tài khoản chi tiết của mình mà không sửa code.

| Mã sự kiện | Nghiệp vụ | Nợ | Có | Ghi chú |
|---|---|---|---|---|
| SAL-DLV | Xuất kho giao hàng | 632 | 152, 153, 154, 155, 156 (theo nhóm của mặt hàng); 157 khi xuất từ kho gửi bán | Giá xuất kho, theo đơn bán; hàng gửi đại lý đã vào 157 bằng INV-CSG-OUT, giao cho khách thì Có 157 |
| SAL-DLV-REV | Đảo phiếu xuất bán chưa có hóa đơn | 152, 153, 154, 155, 156 (theo nhóm của mặt hàng); 157 | 632 | Đúng số của phiếu gốc; phiếu đã có hóa đơn bán thì không đảo được |
| SAL-INV | Hóa đơn bán hàng | 131 | 511, 33311 | Ghi khi hóa đơn điện tử đã phát hành, theo ngày hóa đơn; sinh một dòng công nợ mở (`open_item`) cho hóa đơn |
| SAL-INV-REV | Đảo hóa đơn bán bị thay thế | 511, 33311 | 131 | Ảnh đổi bên của bút toán hóa đơn cũ, ghi ở ngày hóa đơn thay thế; tiền đã thu chuyển sang hóa đơn thay thế |
| SAL-OTH | Hóa đơn thu nhập khác (bán máy cũ, thanh lý) | 131 | 711 theo dòng, 33311 | Ghi khi hóa đơn điện tử đã phát hành, theo ngày hóa đơn; không phải doanh thu |
| SAL-RET | Hàng bán bị trả lại, giảm giá | 521, 33311 | 131 | Khi hóa đơn điều chỉnh đã phát hành; đóng công nợ của hóa đơn gốc |
| SAL-RET-GR | Nhập kho hàng bán bị trả lại | 152, 153, 154, 155, 156 (theo nhóm của mặt hàng) | 632 | Theo giá vốn của lần giao gốc |
| SAL-RET-REV | Đảo phiếu nhập kho hàng bán bị trả lại | 632 | 152, 153, 154, 155, 156 (theo nhóm của mặt hàng) | Đúng số của phiếu gốc |
| FIN-RCV | Thu tiền khách hàng | 111, 112 | 131 | Đóng dòng công nợ mở của hóa đơn |
| FIN-RCV-REV | Đảo phiếu thu | 131 | 111, 112 | Ảnh đổi bên của bút toán gốc, không theo quy tắc; hóa đơn đã đóng mở lại |
| PUR-GR | Nhập kho hàng mua | 152, 153, 154, 155, 156 (theo nhóm của mặt hàng) | 3388 | Theo giá đơn mua (giá tạm), theo nhà cung cấp; hàng không đạt kiểm tra đầu vào không vào kho, không vào sổ (ADR 0048) |
| PUR-GR-REV | Đảo phiếu nhập mua chưa có hóa đơn | 3388 | 152, 153, 154, 155, 156 (theo nhóm của mặt hàng) | Đúng số của phiếu gốc; phiếu đã có hóa đơn mua thì không đảo được |
| PUR-INV | Hóa đơn mua vào | 3388, 1331; chênh lệch tăng: 152–156, 632 | 331; chênh lệch giảm: 152–156, 632 | 3388 theo giá tạm của dòng nhận hàng; chênh lệch so với giá tạm chia theo số còn tồn: phần còn tồn vào tài khoản của nhóm hàng, phần đã xuất vào 632; một dòng công nợ mở 331 mỗi hóa đơn, mang hạn thanh toán |
| PUR-SVC | Hóa đơn dịch vụ mua ngoài (điện, vận chuyển, sửa chữa) | 627, 641, 642, 811, 133; chi phí mua hàng: 152–156, 632 | 331 | Theo bộ phận sử dụng dịch vụ, 811 là chi phí thanh lý tài sản; chi phí mua hàng chia cho các lần nhận, phần còn tồn vào tài khoản của nhóm hàng, phần đã xuất vào 632 |
| FA-ACQ | Mua tài sản cố định | 211, 213, 133 | 331 | Đồng thời tạo thẻ TSCĐ (mỗi tài sản một thẻ) để ACC-DEP tính khấu hao |
| PUR-INV-REV, PUR-SVC-REV, FA-ACQ-REV | Đảo hóa đơn mua hàng hóa, dịch vụ, tài sản | 331 | Tài khoản bên Nợ của bút toán gốc | Ảnh đổi bên của bút toán gốc, không theo quy tắc; đảo tài sản thì hủy thẻ TSCĐ |
| PUR-REVAL | Chia lại chênh lệch giá lúc đảo hóa đơn mua hàng hóa | 152, 153, 154, 155, 156 (theo nhóm của mặt hàng); 632 | 632; 152, 153, 154, 155, 156 (theo nhóm của mặt hàng) | Chỉ có khi số còn tồn đã khác lúc ghi hóa đơn |
| PUR-RET | Xuất trả hàng nhà cung cấp | 3388; giá xuất cao hơn giá tạm: 632 | 152, 153, 154, 155, 156 (theo nhóm của mặt hàng); giá xuất thấp hơn giá tạm: 632 | 3388 theo giá tạm của lần nhận; công nợ chưa đổi tới khi có hóa đơn điều chỉnh |
| PUR-CN | Giảm công nợ nhà cung cấp (trả hàng, giảm giá) | 331; giá tạm cao hơn giá hóa đơn: 632 | 1331; trả hàng: 3388, 632; giảm giá: 152–156, 632 | Theo hóa đơn điều chỉnh; đóng công nợ của hóa đơn gốc; giảm giá chia theo số còn tồn |
| PUR-RET-REV, PUR-CN-REV | Đảo phiếu xuất trả hàng, chứng từ giảm công nợ | (đảo bên của bút toán gốc) | (đảo bên của bút toán gốc) | Không theo quy tắc; giảm giá thì chia lại bằng PUR-REVAL |
| FIN-PAY | Trả tiền nhà cung cấp | 331 | 111, 112 | |
| FIN-PAY-REV | Đảo phiếu chi | 111, 112 | 331 | Như FIN-RCV-REV |
| ACC-NET | Bù trừ công nợ giữa khách hàng và nhà cung cấp đã liên kết | 331 | 131 | Số tiền = số nhỏ hơn giữa phải thu và phải trả; đóng dòng công nợ mở ở cả hai bên |
| MFG-ISS | Xuất NVL cho lệnh sản xuất | 621 | 152, 153, 154, 155, 156 (theo nhóm của mặt hàng) | Chi tiết theo mã lệnh; đảo phiếu trả NVL cũng ghi theo sự kiện này |
| MFG-RET | Trả NVL thừa của lệnh về kho | 152, 153, 154, 155, 156 (theo nhóm của mặt hàng) | 621 | Theo giá xuất bình quân của chính lệnh; đảo phiếu xuất NVL cũng ghi theo sự kiện này |
| INV-OH | Xuất vật tư, CCDC dùng chung | 627, 641, 642 (theo dòng), hoặc 242 | 152, 153 | CCDC dùng nhiều kỳ: qua 242, tạo thẻ chi phí chờ phân bổ rồi phân bổ |
| INV-OH-REV | Đảo phiếu xuất dùng chung | 152, 153 | 627, 641, 642 | Đúng số của phiếu gốc; phiếu có dòng qua 242 không đảo được |
| INV-ADJ | Kiểm kê: thiếu hoặc thừa so với sổ | Thiếu: 1381 · Thừa: 152, 153, 154, 155, 156 (theo nhóm của mặt hàng) | Thiếu: 152, 153, 154, 155, 156 (theo nhóm của mặt hàng) · Thừa: 3381 | Chờ xử lý theo biên bản kiểm kê, sau đó kết chuyển theo quyết định xử lý |
| INV-TRF | Chuyển kho giữa hai đơn vị | 152, 153, 154, 155, 156 (đơn vị đến) | 152, 153, 154, 155, 156 (đơn vị đi) | Theo nhóm hạch toán của mặt hàng, giá xuất kho; chuyển giữa hai kho cùng đơn vị không có bút toán |
| INV-CSG-OUT | Chuyển hàng vào kho gửi bán (đại lý) | 157 | 155, 156 (theo nhóm của mặt hàng) | Giá xuất kho; hàng vào kho gửi bán chỉ qua phiếu chuyển kho |
| INV-CSG-IN | Nhận hàng gửi bán về kho thường | 155, 156 (theo nhóm của mặt hàng) | 157 | Đảo phiếu chuyển hàng gửi bán cũng ghi theo sự kiện này |
| MFG-RCV | Nhập kho sản phẩm | 155 (154 với bán thành phẩm) | 154 | Giá tạm tính, điều chỉnh ở MFG-CLOSE |
| MFG-RCV-REV | Đảo phiếu nhập kho sản phẩm | 154 | 155 (154 với bán thành phẩm) | Đúng số của phiếu gốc; tháng đã chốt giá thành thì không đảo được |
| MFG-SCR | Nhập kho phế liệu thu hồi | 152, 153, 154, 155, 156 (theo nhóm của mặt hàng) | 154 | Theo giá ước tính; trừ vào giá thành của lệnh |
| MFG-SCR-REV | Đảo phiếu nhập phế liệu | 154 | 152, 153, 154, 155, 156 (theo nhóm của mặt hàng) | Đúng số của phiếu gốc |
| MFG-CLOSE | Kết chuyển chi phí, giá thành | 154; phần vượt mức bình thường: 632 | 621, 622, 627 | Chứng từ giá thành chạy tháng; chênh lệch giá thực tế so với tạm tính: điều chỉnh 155 (154, 157) và 632, phần bán thành phẩm đã dùng vào lệnh cấp trên |
| HR-PAY | Lương phải trả | 622, 627, 641, 642 | 334 | Theo nhóm chi phí của nhân viên; lương sản phẩm vào 622 theo lệnh, phần còn lại theo đơn vị |
| HR-INS | Trích bảo hiểm, KPCĐ phần doanh nghiệp | 622, 627, 641, 642 | 338 | 21,5% bảo hiểm + 2% KPCĐ |
| HR-INS | Khấu trừ lương nhân viên | 334 | 338, 3335 | 10,5% bảo hiểm; thuế TNCN vào 3335; khấu trừ khác theo tài khoản của khoản lương |
| HR-PAY-REV, HR-INS-REV | Đảo bảng lương | (đảo bên của bút toán gốc) | (đảo bên của bút toán gốc) | Chỉ khi chưa chi lương và chưa chốt giá thành tháng đó |
| FIN-SAL | Chi lương và tạm ứng lương, nộp bảo hiểm, nộp thuế TNCN | 334, 338, 3335 | 111, 112 | |
| FIN-SAL-RET | Ngân hàng trả lại lương | 112 | 334 | Phiếu thu hoàn lương |
| FIN-SUP-REF | Nhà cung cấp hoàn tiền | 111, 112 | 331 | Đóng khoản nhà cung cấp còn nợ của chứng từ giảm công nợ |
| FIN-CUS-REF | Trả tiền cho khách hàng | 131 | 111, 112 | Đóng từng khoản doanh nghiệp đang nợ khách: phần dư của phiếu thu, hàng trả lại, giảm giá |
| FIN-TAX | Nộp thuế | 33311, 33312, 3332, 3333, 3334, 3336, 3337, 3338, 3339 | 111, 112 | Mỗi dòng một loại thuế, một kỳ; thuế TNCN theo bảng lương ở FIN-SAL |
| INCOME_TAX_RUN | Thuế thu nhập doanh nghiệp theo quý, năm | 82111 (thuế tăng); 3334 (thuế giảm) | 3334; 82111 | Thuế tính lũy kế từ đầu năm, ghi phần chênh so với các chứng từ trước; làm trước khi kết chuyển |
| ACC-DEP | Khấu hao TSCĐ | 627, 641, 642 | 214 | Theo bộ phận sử dụng tài sản |
| ASSET_DISPOSAL | Ghi giảm tài sản cố định, chi phí chờ phân bổ (thanh lý, bán, mất, hỏng) | 214; 811 hoặc 1381; 627, 641, 642 | 211, 213; 214; 242 | Khấu hao còn thiếu tới hết tháng ghi giảm ghi trước; phần chưa phân bổ của thẻ 242 vào chi phí của thẻ hoặc 811; gắn hóa đơn bán (711) và chi phí thanh lý (811) để tính lãi, lỗ và trình bày B02, B03 theo số thuần |
| ACC-ALLOC | Phân bổ chi phí chờ phân bổ | 627, 641, 642 | 242 | TT99 đổi tên 242 thành "Chi phí chờ phân bổ" |
| ACC-VAT | Khấu trừ thuế GTGT cuối tháng | 3331 | 133 | |
| ACC-FX | Đánh giá lại ngoại tệ | 413 | 515 hoặc 635 | Kết chuyển chênh lệch sau khi đánh giá lại |
| ACC-CLOSE | Kết chuyển xác định kết quả | 521 → 511; 511, 515, 711 → 911; 911 → 632, 635, 641, 642, 811, 821 | | Lãi/lỗ cuối cùng vào 4212 (lợi nhuận chưa phân phối năm nay) |
| PROFIT_TRANSFER | Chuyển lợi nhuận đầu năm | 4212 (năm trước lãi); 4211 (năm trước lỗ) | 4211; 4212 | Ngày 01/01, sau khi năm trước kết chuyển xong; từng tài khoản chi tiết 4212; phải xong trước khi khóa tháng 1 |

**Không dùng TK 611 và 631:** Thông tư 99 đã bỏ hai tài khoản này, nên hệ thống chỉ hỗ trợ kê khai thường xuyên.

## Quy tắc hạch toán mẫu

Mỗi dòng là một bản ghi của `acc.posting_rule`:

```yaml
event: SAL-INV
lines:
  - debit:  "${customer.receivableAccount}"   # mặc định 131
    amount: "${invoice.totalWithTax}"
    dims:   [customer, invoice]
  - credit: "${line.item.revenueAccount}"     # mặc định 511
    amount: "${line.amountBeforeTax}"
    dims:   [item, costCenter]
  - credit: "${line.taxCode.outputAccount}"   # mặc định 3331
    amount: "${line.taxAmount}"
```

Bộ hạch toán luôn kiểm tra **tổng Nợ = tổng Có** và **kỳ chưa khóa** trước khi ghi; sự kiện lỗi nằm lại trong hàng đợi để kế toán xử lý, không chặn nghiệp vụ ở kho hay bán hàng.
