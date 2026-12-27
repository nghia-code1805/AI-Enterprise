# Bổ sung · Số liệu tính tay

Viết trước khi code. Test đỏ thì xem lại phép tính của chương trình, không sửa số ở đây. Đơn vị: đồng.

## Lát 1 – Đảo phiếu thu, phiếu chi

### 1. Đảo phiếu thu có phần ứng trước

Khách K, hóa đơn H1 110.000.000 ngày 10/01. Phiếu thu T1 ngày 15/01: 80.000.000, trong đó 60.000.000 đóng H1. Đảo T1 ngày 20/01. Thu lại T2 ngày 21/01: 110.000.000 đóng H1.

| Sau khi | H1 còn mở | Ứng trước còn mở | Số dư 131 (Nợ) | Số dư 1121 (Nợ) |
|---|---|---|---|---|
| Ghi H1 | 110.000.000 | 0 | 110.000.000 | 0 |
| Thu T1 | 50.000.000 | 20.000.000 | 30.000.000 | 80.000.000 |
| Đảo T1 | 110.000.000 | 0 | 110.000.000 | 0 |
| Thu T2 | 0 | 0 | 0 | 110.000.000 |

Bút toán đảo: Nợ 131 60.000.000; Nợ 131 20.000.000 / Có 1121 80.000.000.

### 2. Hai phiếu nằm chung một lần khớp

Phiếu thu A 30.000.000 và B 50.000.000 cùng chỉ đích danh H2, vào sổ **trước** H2. H2 100.000.000 vào sổ sau: một lần khớp 80.000.000 gồm H2, A, B.

| Sau khi | H2 còn mở | A còn mở | B còn mở | Số dư 131 (Nợ) |
|---|---|---|---|---|
| Ghi H2 | 20.000.000 | 0 | 0 | 20.000.000 |
| Đảo A | 50.000.000 | 0 | 0 | 50.000.000 |

Lần khớp cũ 80.000.000 thành đã hủy; có lần khớp mới 50.000.000 giữa H2 và B, và lần khớp 30.000.000 giữa A và phiếu đảo của A.

### 3. Phiếu chi nhà cung cấp đã khớp tay

Hóa đơn mua M1 55.000.000. Phiếu chi C1 70.000.000 đóng M1, dư 15.000.000 ứng trước. Hóa đơn M2 40.000.000 đến sau, kế toán khớp tay 15.000.000 ứng trước với M2.

| Sau khi | M1 còn mở | M2 còn mở | Ứng trước | Số dư 331 (Có) |
|---|---|---|---|---|
| Khớp tay | 0 | 25.000.000 | 0 | 25.000.000 |
| Đảo C1 | bị từ chối, nêu lần khớp tay | | | 25.000.000 |
| Hủy khớp tay | 0 | 40.000.000 | 15.000.000 | 25.000.000 |
| Đảo C1 | 55.000.000 | 40.000.000 | 0 | 95.000.000 |

### 4. Ngân hàng trả lại lương của một người

Bảng lương tháng 1, thực nhận: P1 10.000.000, P2 12.000.000, P3 8.000.000. Chi 05/02 một phiếu 30.000.000. Nhân sự ghi P2 bị trả lại ngày 07/02. Phiếu thu hoàn lương ngày 08/02. Đợt chi mới cho P2 ngày 10/02.

| Cuối ngày | 334 trên sổ cái (Có) | Còn phải trả theo nhân sự | Lệch |
|---|---|---|---|
| 31/01 | 30.000.000 | 30.000.000 | 0 |
| 05/02 | 0 | 0 | 0 |
| 07/02 | 0 | 12.000.000 | 12.000.000 |
| 08/02 | 12.000.000 | 12.000.000 | 0 |
| 10/02 | 0 | 0 | 0 |

Sao kê: một dòng ra 30.000.000 ngày 05/02 khớp phiếu chi, một dòng vào 12.000.000 khớp phiếu thu, một dòng ra 12.000.000 khớp phiếu chi mới.

### 5. Đảo cả phiếu chi lương

Cùng bảng lương trên. Chi 05/02, ngân hàng trả lại toàn bộ, đảo ngày 06/02, chi lại 09/02.

| Cuối ngày | 334 trên sổ cái (Có) | Còn phải trả theo nhân sự |
|---|---|---|
| 05/02 | 0 | 0 |
| 06/02 | 30.000.000 | 30.000.000 |
| 09/02 | 0 | 0 |

Xem lại ngày 05/02 **sau khi** đã đảo: vẫn 0 ở cả hai bên. Sao kê: ba dòng vào 10.000.000, 12.000.000, 8.000.000 cùng khớp phiếu đảo.

### 6. Đảo phiếu chi tạm ứng

Tạm ứng 5.000.000 cho P1 và 3.000.000 cho P2, chi 15/01, đảo 16/01.

| Cuối ngày | 334 trên sổ cái (Nợ) | Bảng lương tháng 1 trừ tạm ứng |
|---|---|---|
| 15/01 | 8.000.000 | 5.000.000 và 3.000.000 |
| 16/01 | 0 | không trừ |

Bảng lương tính trước ngày đảo thì lúc trình bị báo số liệu đã đổi, phải tính lại. Bảng lương đã duyệt và đã trừ tạm ứng thì phiếu chi không đảo được.

### 7. Đảo phiếu nộp bảo hiểm

Một người lương đóng 20.000.000, không tính kinh phí công đoàn.

| Khoản | Người lao động | Doanh nghiệp | Phải nộp |
|---|---|---|---|
| Bảo hiểm xã hội | 1.600.000 | 3.500.000 | 5.100.000 |
| Bảo hiểm y tế | 300.000 | 600.000 | 900.000 |
| Bảo hiểm thất nghiệp | 200.000 | 200.000 | 400.000 |
| Cộng | 2.100.000 | 4.300.000 | 6.400.000 |

Nộp 6.400.000 ngày 20/02, đảo ngày 25/02.

| Cuối ngày | Còn phải nộp | 3383 (Có) | 3384 (Có) | 3386 (Có) |
|---|---|---|---|---|
| 31/01 | 6.400.000 | 5.100.000 | 900.000 | 400.000 |
| 20/02 | 0 | 0 | 0 | 0 |
| 25/02 | 6.400.000 | 5.100.000 | 900.000 | 400.000 |

Nộp lại 6.400.000 sau ngày 25/02 được; nộp 6.400.001 thì bị từ chối.

## Lát 2 – Đảo hóa đơn mua, hàng trả, chi phí mua hàng

Số dương là dư Nợ, số âm là dư Có. Mọi mặt hàng thuộc nhóm nguyên vật liệu (152), thuế 10%. Không ghi gì thêm thì giá bình quân di động. Tài khoản không nêu là không đổi.

### 8. Trả hàng đã có hóa đơn, hai thứ tự

Tồn sẵn 100 cái giá 10.400. Nhận 100 × 10.000, hóa đơn 1.000.000 + thuế 100.000. Trả 20 cái, hóa đơn điều chỉnh 200.000 + thuế 20.000. Giá bình quân lúc trả là 10.200.

| Sau khi | Tồn | 152 | 3388 | 632 | 1331 | 331 |
|---|---|---|---|---|---|---|
| Ghi hóa đơn | 200 | 2.040.000 | 0 | 0 | 100.000 | −1.100.000 |
| Thứ tự 1: xuất trả | 180 | 1.836.000 | 200.000 | 4.000 | 100.000 | −1.100.000 |
| Thứ tự 1: giảm công nợ | 180 | 1.836.000 | 0 | 4.000 | 80.000 | −880.000 |
| Thứ tự 2: giảm công nợ | 200 | 2.040.000 | −200.000 | 0 | 80.000 | −880.000 |
| Thứ tự 2: xuất trả | 180 | 1.836.000 | 0 | 4.000 | 80.000 | −880.000 |

FIFO: xuất trả lấy lớp cũ 20 × 10.400 = 208.000, nên cuối cùng 152 là 1.832.000 và 632 là 8.000; các cột khác như trên.

Đảo phiếu xuất trả sau thứ tự 1: 152 về 2.040.000, 632 về 0, 3388 là −200.000. Xuất trả 81 cái nữa thì bị từ chối.

### 9. Trả hàng khi chưa có hóa đơn, giá hóa đơn khác giá đơn mua

Kho trống. Nhận 100 × 10.000, trả 20. Hóa đơn về với giá 10.300, theo một trong hai cách.

| Sau khi | Tồn | 152 | 3388 | 632 | 1331 | 331 |
|---|---|---|---|---|---|---|
| Xuất trả | 80 | 800.000 | −800.000 | 0 | 0 | 0 |
| Cách 1: hóa đơn 80 cái | 80 | 824.000 | 0 | 0 | 82.400 | −906.400 |
| Cách 2: hóa đơn 100 cái | 80 | 824.000 | 200.000 | 6.000 | 103.000 | −1.133.000 |
| Cách 2: giảm 20 cái | 80 | 824.000 | 0 | 0 | 82.400 | −906.400 |

Hai cách ra cùng số. Cách 1 chia lệch giá 24.000 với mẫu số 80; cách 2 chia 30.000 với mẫu số 100.

### 10. Đảo hóa đơn hàng hóa khi hàng đã xuất bớt

Kho trống. Nhận 100 × 10.000. Hóa đơn ghi nhầm giá 10.500, giá đúng là 10.200. Đã xuất 60 cái dùng chung vào 642.

| Sau khi | Tồn | 152 | 3388 | 632 | 642 | 1331 | 331 |
|---|---|---|---|---|---|---|---|
| Hóa đơn nhầm | 100 | 1.050.000 | 0 | 0 | 0 | 105.000 | −1.155.000 |
| Xuất 60 | 40 | 420.000 | 0 | 0 | 630.000 | 105.000 | −1.155.000 |
| Đảo hóa đơn | 40 | 400.000 | −1.000.000 | −30.000 | 630.000 | 0 | 0 |
| Hóa đơn đúng, cùng số | 40 | 408.000 | 0 | −18.000 | 630.000 | 102.000 | −1.122.000 |

Lúc đảo có hai bút toán: ảnh của hóa đơn (Có 152 50.000) và chia lại (Nợ 152 30.000 / Có 632 30.000). Cộng 152, 632 và 642 ở dòng cuối được 1.020.000, đúng giá mua.

### 11. Giảm giá không trả hàng, đã trả tiền

Kho trống. Nhận 100 × 10.000, hóa đơn 1.100.000 cả thuế. Đã bán 70, đã trả đủ tiền. Nhà cung cấp giảm 100.000 + thuế 10.000 rồi hoàn tiền.

| Sau khi | Tồn | 152 | 632 | 1331 | 331 | 112 |
|---|---|---|---|---|---|---|
| Trả tiền | 30 | 300.000 | 700.000 | 100.000 | 0 | −1.100.000 |
| Giảm giá | 30 | 270.000 | 630.000 | 90.000 | 110.000 | −1.100.000 |
| Hoàn tiền | 30 | 270.000 | 630.000 | 90.000 | 0 | −990.000 |
| Đảo hoàn tiền, bán thêm 10 | 20 | 180.000 | 720.000 | 90.000 | 110.000 | −1.100.000 |
| Đảo giảm giá | 20 | 200.000 | 800.000 | 100.000 | 0 | −1.100.000 |

Chưa đảo hoàn tiền thì chứng từ giảm giá không đảo được. Lúc đảo giảm giá, bút toán chia lại là Nợ 632 10.000 / Có 152 10.000.

### 12. Đảo hóa đơn dịch vụ và tài sản

Dịch vụ sửa máy 10.000.000 + thuế 1.000.000, đang gắn vào một phiếu bảo trì: không đảo được; gỡ dòng khỏi phiếu bảo trì thì đảo được, 627, 1331 và 331 về 0.

Tài sản 120.000.000 + thuế 12.000.000, dùng 60 tháng, đã khấu hao một tháng 2.000.000.

| Sau khi | 211 | 214 | 1332 | 331 | Thẻ |
|---|---|---|---|---|---|
| Khấu hao | 120.000.000 | −2.000.000 | 12.000.000 | −132.000.000 | Đang dùng |
| Đảo hóa đơn | bị từ chối, nêu tháng khấu hao | | | | |
| Đảo khấu hao | 120.000.000 | 0 | 12.000.000 | −132.000.000 | Đang dùng |
| Đảo hóa đơn | 0 | 0 | 0 | 0 | Đã hủy |

Chạy khấu hao tháng sau: không có dòng nào cho thẻ này.

### 13. Chi phí vận chuyển chia cho hai lần nhận

Lần nhận A: 100 × 10.000, đã bán 60. Lần nhận B, mặt hàng khác: 50 × 40.000, còn đủ. Hóa đơn vận chuyển 300.000 + thuế 30.000.

| Cách chia | A | B |
|---|---|---|
| Theo giá trị | 100.000 | 200.000 |
| Theo số lượng | 200.000 | 100.000 |

Chọn theo giá trị. Nợ 152 240.000, Nợ 632 60.000, Nợ 1331 30.000 / Có 331 330.000.

| Sau khi | A còn 40 | B | 632 |
|---|---|---|---|
| Trước hóa đơn | 400.000 | 50 cái: 2.000.000 | 600.000 |
| Ghi hóa đơn | 440.000 | 50 cái: 2.200.000 | 660.000 |
| Bán 30 cái B | 440.000 | 20 cái: 880.000 | 1.980.000 |
| Đảo hóa đơn vận chuyển | 400.000 | 20 cái: 800.000 | 1.800.000 |

Bút toán chia lại lúc đảo: Nợ 152 120.000 / Có 632 120.000. Chia 100.000 cho ba lần nhận bằng nhau được 33.334, 33.333, 33.333.

### 14. Không sót đồng nào ở 3388

Nhận 3 cái, giá tạm cả dòng 100.001. Trả 1 cái: 33.334. Hóa đơn 1 cái: 33.334. Hóa đơn cái cuối: 33.333. Cộng đúng 100.001, 3388 về 0.

## Lát 3 – Trả tiền khách, hủy và thay thế hóa đơn, thu nhập khác

### 15. Trả tiền cho khách từ hai khoản

Khách K: H1 110.000.000 (100.000.000 + thuế 10.000.000). Phiếu thu T1 120.000.000, đóng H1. Trả hàng TL1 20.000.000 + thuế 2.000.000. Phiếu chi C1 25.000.000: 10.000.000 của T1, 15.000.000 của TL1.

| Sau khi | H1 còn mở | T1 còn dư | TL1 còn dư | 131 (Nợ) | 1121 (Nợ) |
|---|---|---|---|---|---|
| Ghi H1 | 110.000.000 | | | 110.000.000 | 0 |
| Thu T1 | 0 | 10.000.000 | | −10.000.000 | 120.000.000 |
| Trả hàng TL1 | 0 | 10.000.000 | 22.000.000 | −32.000.000 | 120.000.000 |
| Chi C1 | 0 | 0 | 7.000.000 | −7.000.000 | 95.000.000 |
| Đảo C1 | 0 | 10.000.000 | 22.000.000 | −32.000.000 | 120.000.000 |

Sau C1, trước khi đảo: phiếu 8.000.000 của TL1 bị từ chối. Phiếu 7.000.000 đang chờ duyệt thì phiếu thứ hai 1.000.000 của TL1 cũng bị từ chối.

### 16. Hủy hóa đơn bị từ chối rồi lập lại

Đơn 100 cái × 100.000, thuế 10%, đã giao đủ. Hóa đơn `HDB-…1` lập cho 40 cái, bị từ chối. Hủy, lập `HDB-…2` cho 100 cái.

| Sau khi | Đã lập hóa đơn | Chưa lập (gồm thuế) | Hóa đơn chờ | 131 | Mức dùng hạn mức |
|---|---|---|---|---|---|
| Giao hàng | 0 | 11.000.000 | 0 | 0 | 11.000.000 |
| Duyệt HDB 1 | 40 | 6.600.000 | 4.400.000 | 0 | 11.000.000 |
| Hủy HDB 1 | 0 | 11.000.000 | 0 | 0 | 11.000.000 |
| Duyệt HDB 2 | 100 | 0 | 11.000.000 | 0 | 11.000.000 |
| Phát hành HDB 2 | 100 | 0 | 0 | 11.000.000 | 11.000.000 |

HDB 1 không có bút toán nào, vẫn giữ số.

### 17. Thay thế tăng giá, khách đã trả một phần

H1 ngày 10/01: 100 cái × 1.000.000, thuế 10%: 110.000.000. T1 ngày 15/01 thu 60.000.000 đóng H1. Đơn giá đúng là 1.100.000. Hóa đơn thay thế R1 ngày 20/01: 110.000.000 + 11.000.000.

| Bút toán ngày 20/01 | Nợ | Có |
|---|---|---|
| Đảo H1 | 511 100.000.000; 33311 10.000.000 | 131 110.000.000 |
| Ghi R1 | 131 121.000.000 | 511 110.000.000; 33311 11.000.000 |

| Sau khi | H1 còn mở | R1 còn mở | T1 còn dư | 131 (Nợ) |
|---|---|---|---|---|
| Thu T1 | 50.000.000 | | 0 | 50.000.000 |
| R1 phát hành | 0 | 61.000.000 | 0 | 61.000.000 |
| Đảo T1 | 0 | 121.000.000 | 0 | 121.000.000 |

### 18. Thay thế giảm, khách đã trả đủ

H1 110.000.000, T1 thu đủ 110.000.000.

| Sai gì | Hóa đơn thay thế | Hóa đơn mới còn mở | T1 còn dư | 131 (Nợ) |
|---|---|---|---|---|
| Đơn giá, đúng là 900.000 | 90.000.000 + 9.000.000 = 99.000.000 | 0 | 11.000.000 | −11.000.000 |
| Thuế suất, đúng là 8% | 100.000.000 + 8.000.000 = 108.000.000 | 0 | 2.000.000 | −2.000.000 |
| Mã số thuế | 100.000.000 + 10.000.000 = 110.000.000 | 0 | 0 | 0 |

Trường hợp đầu: chi trả khách 11.000.000 từ T1 thì 131 về 0.

### 19. Thay thế sang tháng sau và báo cáo doanh thu

Như tình huống 17, giá vốn 60.000.000, nhưng R1 ngày 05/02.

| Tháng | Số lượng | Doanh thu | Giá vốn | Lãi gộp | Phát sinh Có trừ Nợ 33311 |
|---|---|---|---|---|---|
| 01 | 100 | 100.000.000 | 60.000.000 | 40.000.000 | 10.000.000 |
| 02 | −100 + 100 = 0 | −100.000.000 + 110.000.000 = 10.000.000 | −60.000.000 + 60.000.000 = 0 | 10.000.000 | 1.000.000 |

### 20. Thay thế hai lần, phiếu thu nêu hóa đơn cũ vào sổ sau cùng

Tiếp tình huống 17 trước khi đảo T1. R1 vẫn sai, đơn giá đúng là 1.050.000. R2: 105.000.000 + 10.500.000 = 115.500.000. Phiếu thu T2 55.500.000 lập từ trước, nêu H1, nay mới duyệt.

| Sau khi | H1 | R1 | R2 | 131 (Nợ) |
|---|---|---|---|---|
| R2 phát hành | 0 | 0 | 55.500.000 | 55.500.000 |
| Thu T2 | 0 | 0 | 0 | 0 |

### 21. Hóa đơn thu nhập khác

Bán máy cũ 30.000.000 + thuế 3.000.000. Nợ 131 33.000.000 / Có 711 30.000.000, Có 33311 3.000.000. Thu 33.000.000 thì 131 về 0. Báo cáo doanh thu không đổi; lợi nhuận khác tăng 30.000.000.

### 22. Sửa mã số thuế

Khách K mã số thuế `0101234567`, đã có H1 phát hành, đang liên kết bù trừ với nhà cung cấp cùng mã.

| Đề nghị | Kết quả |
|---|---|
| `0101234567-001` | Duyệt được: cùng 10 số đầu |
| `0109876543` | Bị từ chối: phải ngừng liên kết bù trừ |
| `0109876543`, sau khi ngừng liên kết | Duyệt được bởi người khác người đề nghị |

Sau khi đổi sang `0109876543`: giảm giá trên H1 phát hành với mã cũ `0101234567`; hóa đơn mới dùng `0109876543`; hóa đơn thay thế H1 dùng `0109876543` và bắt nhập văn bản thỏa thuận.

## Lát 4 – Ghi giảm tài sản và chi phí 242

Dùng chung: máy M1 nguyên giá 120.000.000, 60 tháng, đưa vào dùng 15/01/2026. Khấu hao từ tháng 2, mỗi tháng 2.000.000 vào 627 của xưởng. Tới hết tháng 5 đã khấu hao 8.000.000.

### 23. Bán máy đang khấu hao dở

Ghi giảm ngày 10/06/2026, chưa chạy khấu hao tháng 6. Khấu hao còn thiếu: tháng 6, 2.000.000. Hao mòn 10.000.000, giá trị còn lại 110.000.000.

| Dòng | Nợ | Có |
|---|---|---|
| 627 | 2.000.000 | |
| 214 | | 2.000.000 |
| 214 | 10.000.000 | |
| 811 | 110.000.000 | |
| 211 | | 120.000.000 |
| Cộng | 122.000.000 | 122.000.000 |

Số dư 211 và 214 của M1 về 0. Bảng khấu hao tháng 6 chạy sau đó không có M1.

### 24. Chạy khấu hao tháng 6 trước

Bảng tháng 6 đã ghi 2.000.000 cho M1, rồi mới ghi giảm ngày 10/06. Khấu hao còn thiếu 0. Bút toán: Nợ 214 10.000.000, Nợ 811 110.000.000 / Có 211 120.000.000. Chi phí 627 tháng 6 vẫn là 2.000.000, 811 vẫn là 110.000.000.

Nếu bảng tháng 7 cũng đã ghi sổ: ghi giảm ngày 10/06 bị từ chối. Ghi giảm ngày 10/07 thì qua: hao mòn 12.000.000, giá trị còn lại 108.000.000.

### 25. Đưa vào dùng và bán trong cùng tháng

Máy M3 90.000.000, đưa vào dùng 05/06, ghi giảm 20/06. Khấu hao 0. Nợ 811 90.000.000 / Có 211 90.000.000, không có dòng 214.

### 26. Tháng khấu hao cuối cùng

Máy M4 100.000.000, 36 tháng, khấu hao từ 01/2024. Mỗi tháng 2.777.778; 35 tháng là 97.222.230. Ghi giảm trong tháng 12/2026, là tháng thứ 36.

Khấu hao còn thiếu 2.777.770. Hao mòn 100.000.000, giá trị còn lại 0. Nợ 627 2.777.770 / Có 214 2.777.770; Nợ 214 100.000.000 / Có 211 100.000.000. Không có dòng 811.

### 27. Công cụ hỏng, và một chứng từ nhiều thẻ

Thẻ 242 C1 24.000.000, 12 tháng từ 03/2026, mỗi tháng 2.000.000 vào 627. Hết tháng 5 đã phân bổ 6.000.000. Máy M5 60.000.000, hao mòn tới hết tháng 6 là 45.000.000 và tháng 6 đã chạy.

Chứng từ `LOSS` ngày 15/06 gồm C1 và M5, giá trị còn lại của M5 vào 1381:

| Dòng | Nợ | Có |
|---|---|---|
| 627 (C1, cả phần tháng 6) | 18.000.000 | |
| 242 | | 18.000.000 |
| 214 | 45.000.000 | |
| 1381 | 15.000.000 | |
| 211 | | 60.000.000 |
| Cộng | 78.000.000 | 78.000.000 |

Bảng phân bổ tháng 6 chạy sau đó không có C1.

### 28. Đảo chứng từ ghi giảm

Tiếp tình huống 23, đảo ngày 25/06.

| Sau khi | 211 | 214 (Có) | 627 tháng 6 | 811 |
|---|---|---|---|---|
| Ghi giảm | 0 | 0 | 2.000.000 | 110.000.000 |
| Đảo | 120.000.000 | 8.000.000 | 0 | 0 |
| Chạy khấu hao tháng 6 | 120.000.000 | 10.000.000 | 2.000.000 | 0 |

Nếu bảng tháng 6 đã ghi sổ sau chứng từ ghi giảm (có máy khác) thì chưa đảo được; đảo bảng tháng 6 trước.

### 29. Lãi, lỗ và báo cáo

Tiếp tình huống 23. Chi phí tháo dỡ ngày 12/06: 3.000.000 + thuế 300.000 (Nợ 811, 1331 / Có 331). Hóa đơn bán ngày 15/06: 100.000.000 + thuế 10.000.000. Cả hai đã gắn, đã thu đủ 110.000.000 và trả đủ 3.300.000 trong tháng 6.

Lỗ: 100.000.000 − 110.000.000 − 3.000.000 = −13.000.000.

| Báo cáo tháng 6 | Chưa gắn hóa đơn | Đã gắn |
|---|---|---|
| B02 chỉ tiêu 31 | 100.000.000 | 0 |
| B02 chỉ tiêu 32 | 113.000.000 | 13.000.000 |
| Lợi nhuận khác | −13.000.000 | −13.000.000 |
| B03 chỉ tiêu 01 | 110.000.000 | 0 |
| B03 chỉ tiêu 02 | −3.300.000 | 0 |
| B03 chỉ tiêu 22 | 0 | 106.700.000 |

Bán 150.000.000 thay cho 100.000.000: chỉ tiêu 31 là 37.000.000, chỉ tiêu 32 là 0.

### 30. Hóa đơn bán ở tháng sau

Như tình huống 29 nhưng hóa đơn bán ngày 05/07.

| Khoảng xem | Chỉ tiêu 31 | Chỉ tiêu 32 |
|---|---|---|
| Tháng 6 | 0 | 113.000.000 |
| Tháng 7 | 100.000.000 | 0 |
| Tháng 6–7 | 0 | 13.000.000 |

Tháng 6 đã khóa vẫn gắn được hóa đơn tháng 7, và báo cáo tháng 6 không đổi.

### 31. Đảo chứng từ ghi tăng

Máy M6 50.000.000 + thuế 5.000.000, mã `MAY-06`, ghi tăng 10/06: Nợ 211 50.000.000, Nợ 1332 5.000.000 / Có 331 55.000.000.

| Tình huống | Kết quả |
|---|---|
| Chưa khấu hao, công nợ còn 55.000.000 | Đảo được: 211, 1332, 331 về 0, khoản mở 331 đóng, thẻ "đã hủy", lập lại được mã `MAY-06` |
| Đã khớp tay 20.000.000 | Từ chối. Hủy lần khớp thì đảo được |
| Đã khấu hao tháng 7 | Từ chối. Đảo bảng tháng 7 thì đảo được |
| Đã khớp tay và đã khấu hao | Từ chối, nêu cả hai lý do |

### 32. Đảo chứng từ ghi nhận chi phí 242

Bảo hiểm 12.000.000 + thuế 1.200.000, 12 tháng từ tháng 6. Đảo trước khi phân bổ: 242, 1331, 331 về 0, bảng phân bổ tháng 6 không có thẻ này. Đã phân bổ 1.000.000 thì từ chối.

## Lát 5 – Thuế, chuyển lợi nhuận đầu năm

### 33. Nộp thuế GTGT

Cuối tháng 6 sau khi khấu trừ, 33311 dư Có 20.000.000. Từ 01/07 tới 19/07 bán hàng thêm 8.000.000 thuế đầu ra.

| Việc | Còn phải nộp kỳ `2026-06` | Số dư 33311 (Có) |
|---|---|---|
| Trước khi nộp, ngày 20/07 | 20.000.000 | 28.000.000 |
| Nộp 20.000.000 ngày 20/07 | 0 | 8.000.000 |
| Lập thêm phiếu 5.000.000 cho kỳ `2026-06` | cảnh báo nộp thừa 5.000.000 | 8.000.000 |
| Xóa phiếu đó, đảo phiếu 20.000.000 | 20.000.000 | 28.000.000 |

Nếu tháng 6 chưa chạy khấu trừ (đầu ra 50.000.000, đầu vào 30.000.000): còn phải nộp hiện 50.000.000 kèm cảnh báo còn 30.000.000 thuế đầu vào chưa khấu trừ.

Phiếu hai dòng: GTGT kỳ `2026-06` 20.000.000 và tiền chậm nộp (3339) 1.000.000. Nợ 33311 20.000.000, Nợ 3339 1.000.000 / Có 1121 21.000.000. B03 chỉ tiêu 07: −21.000.000, chỉ tiêu 01 không đổi. Đảo cùng tháng thì chỉ tiêu 07 về 0.

### 34. Thuế bốn quý và cả năm

Thuế suất 20%. Điều chỉnh tăng 20.000.000 từ quý 1. Chứng từ năm: điều chỉnh tăng 50.000.000, chuyển lỗ năm 2024 150.000.000.

| Chứng từ | Lợi nhuận lũy kế | Thu nhập tính thuế | Thuế lũy kế | Số ghi | Bút toán |
|---|---|---|---|---|---|
| Quý 1 | 300.000.000 | 320.000.000 | 64.000.000 | 64.000.000 | Nợ 82111 / Có 3334 |
| Quý 2 | −200.000.000 | 0 (tính ra −180.000.000) | 0 | −64.000.000 | Nợ 3334 / Có 82111 |
| Quý 3 | 200.000.000 | 220.000.000 | 44.000.000 | 44.000.000 | Nợ 82111 / Có 3334 |
| Quý 4 | 800.000.000 | 820.000.000 | 164.000.000 | 120.000.000 | Nợ 82111 / Có 3334 |
| Năm | 800.000.000 | 700.000.000 | 140.000.000 | −24.000.000 | Nợ 3334 / Có 82111 |

B02 cả năm: chỉ tiêu 50 là 800.000.000, 51 là 140.000.000, 60 là 660.000.000.

Mức 80%: phải nộp ít nhất 112.000.000 tới 31/01.

| Đã nộp | Tổng bốn quý | Thiếu so với 80% | 3334 sau chứng từ năm |
|---|---|---|---|
| Quý 1 64.000.000; quý 4 100.000.000 ngày 28/01 | 164.000.000 | 0 | dư Nợ 24.000.000 |
| Quý 1 64.000.000; quý 4 40.000.000 ngày 28/01 | 104.000.000 | 8.000.000 | dư Có 36.000.000 |
| Quý 1 64.000.000; quý 4 100.000.000 ngày 02/02 | 64.000.000 | 48.000.000 | dư Nợ 24.000.000 |

Trước khi nộp quý 4 và trước chứng từ năm, còn phải nộp của kỳ `2026-Q4` là 100.000.000.

### 35. Gợi ý thuế suất

| Doanh thu năm trước (Có 511 + 515 + 711) | Gợi ý |
|---|---|
| 511 2.600.000.000, 515 50.000.000, 711 400.000.000; giảm trừ 521 100.000.000 | 3.050.000.000: 17% |
| Đúng 3.000.000.000 | 15% |
| Đúng 50.000.000.000 | 17% |
| 50.000.000.001 | 20% |
| Sổ bắt đầu từ tháng 4 năm trước, 2.600.000.000 | Không gợi ý (quy ra 12 tháng là 3.466.666.667, kế toán tự chọn 17%) |

Nhập 15% khi gợi ý 17% mà không có lý do thì bị từ chối.

### 36. Giảm thuế và làm tròn

Thu nhập tính thuế 123.456.789, thuế suất 17%.

| Giảm | Thuế |
|---|---|
| 0% | 20.987.654 (từ 20.987.654,13) |
| 30% | 14.691.358 (từ 14.691.357,891) |

### 37. Lỗ được chuyển

Chứng từ năm 2026, thu nhập trước khi trừ lỗ 100.000.000.

| Nhập | Kết quả |
|---|---|
| Lỗ 2024 150.000.000 | Từ chối: tối đa 100.000.000 |
| Lỗ 2021 40.000.000 và 2024 60.000.000 | Nhận, thu nhập tính thuế 0 |
| Lỗ 2020 10.000.000 | Từ chối: năm cuối được chuyển là 2025 |

Năm 2026 có chứng từ năm ra −90.000.000: số lỗ hệ thống biết là 90.000.000, chuyển được tới hết năm 2031. Năm 2027 chuyển 50.000.000 thì còn 40.000.000; năm 2028 nhập 60.000.000 thì nhận kèm cảnh báo vượt 20.000.000.

### 38. Chuyển lãi và chứng từ bổ sung

Tiếp tình huống 34: 4212 dư Có 660.000.000 ngày 31/12/2026.

| Việc | Bút toán ngày 01/01/2027 | 4212 | 4211 |
|---|---|---|---|
| Chuyển | Nợ 4212 / Có 4211 660.000.000 | 0 | 660.000.000 |
| Mở lại tháng 1 và 12, ghi thêm chi phí 10.000.000 được trừ thuế; chứng từ năm bổ sung −2.000.000; kết chuyển bổ sung −8.000.000 | | −8.000.000 | 660.000.000 |
| Chuyển bổ sung | Nợ 4211 / Có 4212 8.000.000 | 0 | 652.000.000 |

B01 ngày 31/01/2027, tháng 1 lãi 5.000.000 đã kết chuyển: 421a là 652.000.000, 421b là 5.000.000. Trước chứng từ bổ sung, hai số này cũng đúng như vậy.

### 39. Chuyển lỗ và nhiều tài khoản chi tiết

| Số dư cuối năm trước | Bút toán |
|---|---|
| 4212 dư Nợ 90.000.000 | Nợ 4211 / Có 4212 90.000.000 |
| 42121 dư Có 100.000.000; 42122 dư Nợ 30.000.000 | Nợ 42121 / Có 4211 100.000.000; Nợ 4211 / Có 42122 30.000.000 |
| 4212 dư Có 100.000.000, kế toán đã ghi tay Nợ 4212 / Có 4211 60.000.000 ngày 05/01 | Nợ 4212 / Có 4211 40.000.000 |

### 40. Khóa tháng 1

| Tình trạng | Khóa tháng 1 |
|---|---|
| 4212 cuối năm trước 660.000.000, chưa chuyển | Từ chối, nêu số còn phải chuyển |
| Chứng từ chuyển đang chờ duyệt | Từ chối, nêu cả hai lý do |
| Đã chuyển đủ | Được |
| 4212 cuối năm trước bằng 0 | Được |

## Cổng – `BoSungGateIT`

### A. Thương mại, năm 2026

Doanh nghiệp mới, thuế GTGT 10%, một kho, giá bình quân di động, khấu hao 60 tháng. Mặt hàng A thuộc nhóm hàng hóa (156).

| # | Ngày | Nghiệp vụ |
|---|---|---|
| 1 | 01/01 | Góp vốn 2.000.000.000 vào ngân hàng |
| 2 | 05/01 | Nhận 100 cái × 1.000.000; hóa đơn 100.000.000 + 10.000.000; trả đủ ngày 07/01 |
| 3 | 08/01 | Vận chuyển 2.000.000 + 200.000 chia vào lần nhận; trả ngày 15/01 |
| 4 | 10/01 | Trả lại 20 cái, giảm công nợ 20.000.000 + 2.000.000; nhà cung cấp hoàn 22.000.000 ngày 15/01 |
| 5 | 10/01 | Mua máy 60.000.000 + 6.000.000 bằng hóa đơn mua tài sản; trả ngày 31/01 |
| 6 | 20/01 | Bán 30 cái × 2.000.000, hóa đơn H1 66.000.000; thu 22/01, đảo 23/01, thu lại 24/01 |
| 7 | 25/01 | Bán 10 cái, H2 bị từ chối vì sai mã số thuế; sửa mã, hủy, lập lại 22.000.000 ngày 26/01; thu 30/01 |
| 8 | 27/01 | Bán 10 cái, H3 22.000.000, thu 28/01; thay thế ngày 29/01 bằng đơn giá 1.900.000; trả khách 1.100.000 ngày 30/01 |
| 9 | Tháng 2–5 | Khấu hao mỗi tháng 1.000.000 vào 642 |
| 10 | 10/06 | Nhượng bán máy; hóa đơn 50.000.000 + 5.000.000 ngày 15/06, thu đủ |
| 11 | Mỗi tháng | Khấu trừ GTGT, thuế thu nhập doanh nghiệp cuối quý, kết chuyển, khóa kỳ |
| 12 | 28/04, 20/07 | Nộp thuế thu nhập doanh nghiệp quý 1; nộp GTGT tháng 6 |
| 13 | 31/12 | Chứng từ thuế năm: điều chỉnh tăng 2.400.000 |
| 14 | 01/01/2027 | Chuyển lợi nhuận, khóa tháng 1 |

**Tồn kho và giá vốn**

| Sau khi | Số lượng | Giá trị | Giá vốn 632 |
|---|---|---|---|
| Nhận và vận chuyển | 100 | 102.000.000 | 0 |
| Trả hàng 20 | 80 | 81.600.000 | 400.000 |
| Bán 50 | 30 | 30.600.000 | 51.400.000 |

Sau dòng 5 của bảng nghiệp vụ và khi trả tiền xong: 3388 và 331 bằng 0.

**Thuế GTGT**

| | Đầu ra | Đầu vào | Khấu trừ | Còn lại |
|---|---|---|---|---|
| Tháng 1 | 6.000.000 + 2.000.000 + 1.900.000 = 9.900.000 | 8.200.000 (1331) + 6.000.000 (1332) = 14.200.000 | 9.900.000 | 1332 còn 4.300.000 |
| Tháng 6 | 5.000.000 | 4.300.000 | 4.300.000 | Phải nộp 700.000 |

**Máy:** hao mòn tới hết tháng 6 là 5.000.000, giá trị còn lại 55.000.000, lỗ nhượng bán 5.000.000. 211 và 214 về 0.

**Thuế thu nhập doanh nghiệp**, thuế suất 15% (năm đầu, nhập kèm lý do)

| Chứng từ | Lợi nhuận lũy kế | Thuế lũy kế | Số ghi |
|---|---|---|---|
| Quý 1 | 45.600.000 | 6.840.000 | 6.840.000 |
| Quý 2 | 37.600.000 | 5.640.000 | −1.200.000 |
| Quý 3, quý 4 | 37.600.000 | 5.640.000 | 0 |
| Năm | 37.600.000 + 2.400.000 = 40.000.000 | 6.000.000 | 360.000 |

Đã nộp 6.840.000, trên mức 80% là 4.800.000. 3334 dư Nợ 840.000.

**B02 năm 2026**

| Chỉ tiêu | Số |
|---|---|
| Doanh thu bán hàng (01) | 99.000.000 |
| Giá vốn (11) | 51.400.000 |
| Lợi nhuận gộp (20) | 47.600.000 |
| Chi phí quản lý | 5.000.000 |
| Thu nhập khác (31), chi phí khác (32) | 0; 5.000.000 |
| Lợi nhuận trước thuế (50) | 37.600.000 |
| Thuế hiện hành (51) | 6.000.000 |
| Lợi nhuận sau thuế (60) | 31.600.000 |

**B03 năm 2026**

| Chỉ tiêu | Cách ra | Số |
|---|---|---|
| 01 | 66 − 66 + 66 + 22 + 22 − 1,1 (triệu) | 108.900.000 |
| 02 | −(110 + 2,2 − 22 + 66) (triệu) | −156.200.000 |
| 05 | Thuế quý 1 | −6.840.000 |
| 07 | GTGT tháng 6 | −700.000 |
| 22 | Bán máy | 55.000.000 |
| 31 | Góp vốn | 2.000.000.000 |
| 70 | Tiền cuối kỳ | 2.000.160.000 |

**B01 ngày 31/12/2026**

| Tài sản | Số | Nguồn vốn | Số |
|---|---|---|---|
| Tiền | 2.000.160.000 | Vốn góp | 2.000.000.000 |
| Thuế nộp thừa (153) | 840.000 | 421a | 0 |
| Hàng tồn kho | 30.600.000 | 421b | 31.600.000 |
| **Cộng** | **2.031.600.000** | **Cộng** | **2.031.600.000** |

Ngày 31/01/2027, tháng 1 không có nghiệp vụ: 421a 31.600.000, 421b 0, tổng không đổi.

**Đối chiếu:** tồn kho với sổ cái lệch 0. Báo cáo lãi gộp: doanh thu 99.000.000, giá vốn theo khách hàng 51.000.000, dòng "Chưa phân bổ" 400.000, đối chiếu với 511 và 632 lệch 0.

### B. Lương, tháng 1/2027

Doanh nghiệp khác, chỉ có `NV01` và `NV02` của [bộ số liệu GĐ 4](../../gd4/data/README.md): thực nhận 17.780.000 và 32.805.000, cộng 50.585.000. Cả hai nhận chuyển khoản.

| Cuối ngày | Nghiệp vụ | 334 trên sổ cái (Có) | Còn phải trả theo nhân sự |
|---|---|---|---|
| 31/01 | Bảng lương ghi sổ; chi 50.585.000; ngân hàng trả lại toàn bộ, đảo phiếu; chi lại 50.585.000 | 0 | 0 |
| 02/02 | Ngân hàng trả lại lương của `NV02` | 0 | 32.805.000 |
| 03/02 | Phiếu thu hoàn lương 32.805.000 | 32.805.000 | 32.805.000 |
| 04/02 | Chi lại cho `NV02`, kèm lý do chi muộn | 0 | 0 |

Trong ngày 31/01, ngay sau khi đảo phiếu: cả hai số đều là 50.585.000. Tổng tiền ra trừ tiền vào của lương là 50.585.000.
