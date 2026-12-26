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
