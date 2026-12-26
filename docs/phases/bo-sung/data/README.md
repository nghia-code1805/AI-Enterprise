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
