# Bộ số liệu mẫu của GĐ 5

Số tính tay để so với chương trình. Mục 1–6 (báo cáo và sổ kế toán, lát 0–1) không có nghiệp vụ mới: dùng lại dữ liệu của [GĐ 1](../../gd1/data/README.md), [GĐ 2](../../gd2/data/README.md) và [GĐ 3](../../gd3/data/README.md), nên số của báo cáo phải khớp với sổ cái đã đối chiếu ở đó. Cách tính ở [bản thiết kế](../thiet-ke.md).

Test đỏ thì đối chiếu lại số tính tay, không sửa số cho khớp chương trình.

## 1. Doanh thu và lãi gộp, dữ liệu GĐ 2 (bình quân di động)

**Theo tháng:**

| Tháng | Doanh thu | Giảm trừ | Thuần | Giá vốn | Lãi gộp | % |
|---|---|---|---|---|---|---|
| 1 | 45.000.000 | 0 | 45.000.000 | 30.000.000 | 15.000.000 | 33,33 |
| 2 | 81.000.000 | 7.500.000 | 73.500.000 | 50.400.000 | 23.100.000 | 31,43 |
| Cộng | 126.000.000 | 7.500.000 | 118.500.000 | 80.400.000 | 38.100.000 | 32,15 |

Giá vốn tháng 2 = 51.428.571 + 4.114.286 − 5.142.857.

**Theo khách hàng:**

| Khách | Thuần | Giá vốn | Lãi gộp | % |
|---|---|---|---|---|
| KH1 | 112.500.000 | 76.285.714 | 36.214.286 | 32,19 |
| KH2 | 6.000.000 | 4.114.286 | 1.885.714 | 31,43 |

**Theo mặt hàng:** chỉ HH01, số lượng thuần 30 + 50 + 4 − 5 = 79.

**Đối chiếu quý 1:** 511 trừ 521 = 118.500.000, chênh 0. 632 = 80.400.000, lệch thời điểm 0, chênh 0. Đã giao chưa xuất hóa đơn: 0.

**FIFO:** giá vốn 80.100.000, lãi gộp 38.400.000.

## 2. Doanh thu và lãi gộp, dữ liệu GĐ 3

| Tháng | Thuần | Giá vốn | Lãi gộp | % |
|---|---|---|---|---|
| 1 | 40.000.000 | 31.000.000 + 1.000.000 = 32.000.000 | 8.000.000 | 20,00 |
| 2 | 14.000.000 | 9.300.000 + 1.600.000 + 300.000 = 11.200.000 | 2.800.000 | 20,00 |
| Cộng | 54.000.000 | 43.200.000 | 10.800.000 | 20,00 |

1.000.000 là chênh lệch giá thành tháng 1 vào giá vốn (ngày 31/01); 300.000 là phần của 60 ghế bán ngày 05/02 (ngày 08/02). Theo khách hàng, 1.300.000 này nằm ở "Chưa phân bổ".

**Đối chiếu:**

| Khoảng | Báo cáo | Lệch thời điểm | Vượt mức | 632 sổ cái | Chênh |
|---|---|---|---|---|---|
| 01/01–31/01 | 32.000.000 | 0 | 800.000 | 32.800.000 | 0 |
| 01/02–20/02 | 300.000 | 10.900.000 | 0 | 11.200.000 | 0 |
| 01/02–28/02 | 11.200.000 | 0 | 0 | 11.200.000 | 0 |

Tới 20/02: đã giao chưa xuất hóa đơn hai dòng, 70 ghế, giá vốn 10.900.000.

## 3. Vòng quay tồn kho, dữ liệu GĐ 2, quý 1 (90 ngày)

| Mặt hàng | Tồn 01/01; 31/01; 28/02; 31/03 | Bình quân | Giá trị xuất | Vòng quay | Số ngày tồn |
|---|---|---|---|---|---|
| HH01 | 0; 72.000.000; 21.600.000; 21.600.000 | 28.800.000 | 80.400.000 | 2,79 | 32,2 |
| NVL01 | 0; 19.000.000; 16.900.000; 16.900.000 | 13.200.000 | 2.000.000 | 0,15 | 594,0 |

HH01 cộng hai kho: 15.428.571 + 6.171.429. NVL01 không tính 100.000 thiếu lúc kiểm kê vào giá trị xuất.

## 4. Sản xuất, dữ liệu GĐ 3

**Phế phẩm:**

| Nhóm | Khoảng | Đạt | Hỏng | Tỷ lệ |
|---|---|---|---|---|
| `G01`, công đoạn cắt | Tháng 1 | 550 | 50 | 8,33% |
| `PX1` | Tháng 1 | 1.050 | 50 | 4,55% |
| `PX1` | Tháng 1–2 | 1.100 | 50 | 4,35% |
| `PX2` | Tháng 1 | 340 | 0 | 0,00% |

**Chi phí nhân công trên một sản phẩm, tháng 1–2:**

| Mặt hàng | 622 | Số nhập | Mỗi sản phẩm |
|---|---|---|---|
| `G01` | 15.000.000 + 1.600.000 | 550 | 30.182 |
| `KG01` | 3.000.000 | 100 | 30.000 |
| `G02` | 4.000.000 + 1.000.000 | 80 | 62.500 |

Cộng 24.600.000, bằng nhân công ở phần kiểm tra chéo của GĐ 3.

**Hiệu suất thiết bị** (ví dụ riêng, vì GĐ 3 không ghi giờ máy): giờ máy chuẩn 0,1 mỗi sản phẩm, đạt 90, hỏng 10, đã báo 12,5 giờ. Hiệu suất = 0,1 × 100 / 12,5 = 80%; chất lượng = 90%.

## 5. Dòng tiền

**Dữ liệu GĐ 1:**

| Tháng | Đầu kỳ | Thu | Chi | Cuối kỳ | Chuyển nội bộ |
|---|---|---|---|---|---|
| 1 | 0 | 1.344.000.000 | 50.000.000 | 1.294.000.000 | 0 |
| 2 | 1.294.000.000 | 110.000.000 | 326.100.000 | 1.077.900.000 | 50.000.000 |
| 3 | 1.077.900.000 | 13.500.000 | 105.400.000 | 986.000.000 | 0 |

Cuối kỳ 111 là 37.600.000, 112 là 948.400.000; tổng bằng chỉ tiêu 110 của B01.

**Dữ liệu GĐ 2:** thu 540.000.000 (góp vốn 500.000.000, KH1 40.000.000), chi 133.100.000, cuối kỳ 406.900.000. Xem dự kiến ngày 31/03: phải thu quá hạn 90.350.000 (9.500.000 + 74.250.000 + 6.600.000), phải trả 0.

## 6. Sổ kế toán, dữ liệu GĐ 1, quý 1

**Bảng cân đối số phát sinh (S06-DN).** Dư đầu kỳ mọi tài khoản bằng 0.

| TK | Phát sinh Nợ | Phát sinh Có | Dư Nợ | Dư Có |
|---|---|---|---|---|
| 111 | 63.000.000 | 25.400.000 | 37.600.000 | |
| 112 | 1.454.500.000 | 506.100.000 | 948.400.000 | |
| 131 | 192.500.000 | 159.500.000 | 49.500.000 | 16.500.000 |
| 1331 | 19.000.000 | 18.000.000 | 1.000.000 | |
| 1332 | 24.000.000 | 0 | 24.000.000 | |
| 156 | 150.000.000 | 111.000.000 | 39.000.000 | |
| 211 | 240.000.000 | 0 | 240.000.000 | |
| 2141 | 0 | 4.000.000 | | 4.000.000 |
| 242 | 36.000.000 | 3.000.000 | 33.000.000 | |
| 331 | 150.000.000 | 165.000.000 | 50.000.000 | 65.000.000 |
| 33311 | 18.500.000 | 18.500.000 | | |
| 3334 | 0 | 3.100.000 | | 3.100.000 |
| 334 | 20.000.000 | 40.000.000 | | 20.000.000 |
| 335 | 0 | 2.500.000 | | 2.500.000 |
| 3411 | 0 | 300.000.000 | | 300.000.000 |
| 41111 | 0 | 1.000.000.000 | | 1.000.000.000 |
| 4212 | 28.600.000 | 40.000.000 | | 11.400.000 |
| 511 | 185.000.000 | 185.000.000 | | |
| 515 | 500.000 | 500.000 | | |
| 521 | 5.000.000 | 5.000.000 | | |
| 632 | 111.000.000 | 111.000.000 | | |
| 6351 | 5.000.000 | 5.000.000 | | |
| 6417 | 4.000.000 | 4.000.000 | | |
| 6421 | 40.000.000 | 40.000.000 | | |
| 6424 | 4.000.000 | 4.000.000 | | |
| 6427 | 3.000.000 | 3.000.000 | | |
| 711 | 2.000.000 | 2.000.000 | | |
| 811 | 1.000.000 | 1.000.000 | | |
| 82111 | 3.100.000 | 3.100.000 | | |
| 911 | 211.100.000 | 211.100.000 | | |
| **Cộng** | **2.970.800.000** | **2.970.800.000** | **1.422.500.000** | **1.422.500.000** |

- Phát sinh = ghi tay 2.543.600.000 + kết chuyển 427.200.000. Phát sinh của 4212, 511 và 911 giả định mỗi dòng kết chuyển ghi đúng một cặp tài khoản như ADR 0042.
- Dư 1.422.500.000 = tổng tài sản B01 1.418.500.000 + hao mòn 4.000.000.

**Sổ chi tiết thanh toán (S31-DN), TK 131:**

| Khách | Ngày | TK đối ứng | Nợ | Có | Dư Nợ | Dư Có |
|---|---|---|---|---|---|---|
| K1 | 20/01 | 511 | 150.000.000 | | 150.000.000 | |
| K1 | 20/01 | 33311 | 15.000.000 | | 165.000.000 | |
| K1 | 15/02 | 112 | | 110.000.000 | 55.000.000 | |
| K1 | 20/02 | 521 | | 5.000.000 | 50.000.000 | |
| K1 | 20/02 | 33311 | | 500.000 | 49.500.000 | |
| K2 | 25/01 | 112 | | 44.000.000 | | 44.000.000 |
| K2 | 15/02 | 511 | 25.000.000 | | | 19.000.000 |
| K2 | 15/02 | 33311 | 2.500.000 | | | 16.500.000 |

**Sổ kế toán chi tiết quỹ tiền mặt (S07a-DN), TK 111:** 05/02 thu 50.000.000 (112), chi 20.000.000 (334); 15/03 thu 10.000.000 (511) và 1.000.000 (33311); 20/03 thu 2.000.000 (711), chi 1.000.000 (811); 25/03 chi 4.000.000 (6417) và 400.000 (1331). Tồn cuối 37.600.000.

## 7. Sao kê và tự khớp (lát 2a, 2b)

Tệp [sao-ke-mau.csv](sao-ke-mau.csv), quỹ ngân hàng NH01. Cách tính ở [bản thiết kế lát 2](../thiet-ke-lat-2.md).

**Đọc tệp:** bỏ ba dòng đầu, đọc 8 giao dịch, dừng ở dòng cộng (1 dòng bị bỏ qua). Số dư đầu 500.000.000; vào 22.015.000; ra 156.211.000; số dư cuối 365.804.000.

**Phiếu có sẵn, đều đã duyệt ở quỹ NH01:**

| Phiếu | Số tiền | Ghi chú |
|---|---|---|
| PT-2027-000001 | 22.000.000 | Số tham chiếu ngân hàng FT001 |
| PC-2027-000001 | 55.000.000 | NCC1 |
| PC-2027-000002 | 30.000.000 | NCC2, trả ngoài lệnh |
| PC-2027-000003 | 18.000.000 | NCC3, lệnh LCT-2027-000001 |
| PC-2027-000004 | 30.000.000 | NCC4, lệnh LCT-2027-000001 |
| PC-2027-000005 | 23.200.000 | Lương hai người 12.500.000 và 10.700.000, lệnh LCT-2027-000002 |

**Kết quả tự khớp:**

| Dòng | Kết quả | Vì |
|---|---|---|
| FT001 | PT-2027-000001 | Trùng số tham chiếu |
| FT002 | PC-2027-000001 | Nội dung có số phiếu, mất dấu gạch |
| FT003 | Không khớp | Nội dung không có số phiếu. Gợi ý khớp tay: PC-2027-000002; **không** gợi ý PC-2027-000004 cùng số tiền, vì phiếu đó đã theo lệnh vừa khớp |
| FT004 | LCT-2027-000001 | 18.000.000 + 30.000.000 = 48.000.000 |
| FT005, FT006 | PC-2027-000005 | Hai dòng, cộng 23.200.000 bằng số tiền phiếu |
| FT007, FT008 | Không khớp | Phí và lãi, bỏ qua kèm lý do |

Khớp 5 dòng, còn 3. Nạp lại cùng tệp: từ chối. Nạp tệp khác có FT006 trở đi: từ chối vì trùng số tham chiếu.

Ở lát 2a chưa có lệnh chuyển tiền: FT004 chưa khớp, FT003 được gợi ý cả hai phiếu 30.000.000, tự khớp 4 dòng.

## 8. Tệp lệnh chuyển tiền (lát 2b)

Lệnh LCT-2027-000001, mẫu chung. Diễn giải của hai phiếu là "Trả tiền thép tấm đợt 1" và "Trả tiền sơn/dung môi":

| STT | Số tài khoản | Chủ tài khoản | Ngân hàng | Số tiền | Nội dung |
|---|---|---|---|---|---|
| 1 | 0071000123456 | CONG TY THEP DONG A | VIETCOMBANK | 18.000.000 | PC-2027-000003 LCT-2027-000001 Tra tien thep tam dot 1 |
| 2 | 19012345678901 | CONG TY SON BAC HA | TECHCOMBANK | 30.000.000 | PC-2027-000004 LCT-2027-000001 Tra tien son dung moi |

Tổng 48.000.000 bằng tổng hai phiếu chi. Số tài khoản dòng 1 còn số 0 đầu. Giới hạn nội dung đặt 20 ký tự thì còn `PC-2027-000003 LCT-2`.

## 9. Lượt quẹt và công (lát 3)

Tệp [luot-quet-mau.csv](luot-quet-mau.csv): 64 lượt của máy `MCC1`, từ thứ Hai 04/01/2027 đến sáng Chủ nhật 10/01/2027. Cách tính ở [bản thiết kế lát 3](../thiet-ke-lat-3.md) mục 4. Số được tính bằng một chương trình riêng đếm từng phút rồi cộng tay lại, không lấy từ MEP.

**Giả định:** nghỉ Chủ nhật, ngày 8 giờ, không có ngày lễ trong tuần. Bỏ qua 5 phút, bước làm tròn 15 phút, ở lại từ 30 phút mới nêu, quẹt lặp dưới 5 phút.

| Ca | Giờ | Nghỉ giữa ca | Giờ chuẩn | Giờ đêm |
|---|---|---|---|---|
| `HC` (mặc định) | 08:00–17:00 | 12:00, 60 phút | 8 | 0 |
| `C2` | 14:00–22:00 | Không trừ (ca liên tục) | 8 | 0 |
| `C3` | 22:00–06:00 | Không trừ (ca liên tục) | 8 | 8 |

| Thẻ | Phân ca | Việc riêng |
|---|---|---|
| `0001` | Mặc định | |
| `0002` | Mặc định | |
| `0003` | `C3` cả tuần | |
| `0004` | Mặc định | Đơn phép năm 0,5 ngày thứ Sáu 08/01 đã duyệt |
| `0005` | `C2` tới 06/01, `C3` từ 07/01 | |
| `0099` | Chưa gán cho ai | Một lượt, phải hiện ở danh sách thẻ chưa gán |

**Kết quả từng ngày** (giờ thường; ngày không nêu là đủ 8 giờ, không có gì cần xem):

| Thẻ | Ngày | Vào – ra | Giờ thường | Giờ đêm | Cần xem |
|---|---|---|---|---|---|
| `0001` | 05/01 | 08:04 – 17:01 | 8 | 0 | Muộn 4 phút, trong mức bỏ qua |
| `0002` | 05/01 | 08:20 – 17:00 | 7,5 | 0 | Muộn 20 phút, làm tròn thành 30 |
| `0002` | 06/01 | 07:56 – 12:00 | 4 | 0 | Về sớm 300 phút; giờ nghỉ trưa không bị trừ hai lần |
| `0002` | 07/01 | 07:58 – 19:40 | 8 | 0 | Ở lại 2,5 giờ ban ngày |
| `0002` | 08/01 | 07:59 – 17:20 | 8 | 0 | Ở lại 20 phút, không nêu |
| `0003` | 05/01 | 22:10 – 06:00 | 7,75 | 7,75 | Muộn 10 phút, làm tròn thành 15 |
| `0003` | 08/01 | 21:57 – 07:30 | 8 | 8 | Ở lại 1,5 giờ ban ngày |
| `0004` | 06/01 | 07:58, 08:00 | Để trống | | Thiếu lượt ra (lượt thứ hai là quẹt lặp) |
| `0004` | 07/01 | | Để trống | | Không có lượt |
| `0004` | 08/01 | 12:58 – 17:01 | 4 | 0 | Nghỉ phép nửa ngày, không báo đi muộn |
| `0004` | 10/01 | 08:00 – 12:00 | | | Chủ nhật, có mặt 4 giờ ban ngày |
| `0005` | 04/01 | 13:55 – 23:30 | 8 | 0 | Ở lại 1,5 giờ ban đêm |

**Tổng tuần:**

| Thẻ | Giờ thường | Giờ đêm | Giờ ngoài chuẩn ban ngày | Ban đêm |
|---|---|---|---|---|
| `0001` | 48 | 0 | 0 | 0 |
| `0002` | 43,5 | 0 | 2,5 | 0 |
| `0003` | 47,75 | 47,75 | 1,5 | 0 |
| `0004` | 28 | 0 | 4 | 0 |
| `0005` | 48 | 24 | 0 | 1,5 |

Hai cột cuối chỉ vào bảng công khi người lập xác nhận. Bổ sung cho thẻ `0004` lượt 17:00 ngày 06/01 và hai lượt 08:00, 17:00 ngày 07/01 rồi tính lại thì giờ thường thành 44.

## 10. Bảo trì thiết bị (lát 4)

Cách tính ở [bản thiết kế lát 4](../thiet-ke-lat-4.md) mục 4, 6 và 7.

**Thiết bị:** xưởng `PX1` có trung tâm `TT1` gồm hai máy `M1`, `M2`, và trung tâm `TT2` có một máy `M3`.

### 10.1 Phiếu tới hạn

| Kế hoạch | Máy | Chu kỳ | Báo trước | Lần làm gần nhất |
|---|---|---|---|---|
| `KH1` | `M1` | 30 ngày | 5 ngày | 15/12/2026 |
| `KH2` | `M3` | 100 giờ, theo phiếu báo của `TT2` | | 31/12/2026 |
| `KH3` | `M2` | 90 ngày hoặc 500 giờ, theo đồng hồ | 0 | 10/12/2026, chỉ số 12.000 |

- **`KH1`:** tới hạn 15/12 + 30 = 14/01/2027, phiếu lập đêm 09/01. Worker tắt đêm 09 và 10/01 thì phiếu lập đêm 11/01, vẫn một phiếu, vẫn hạn 14/01. Làm xong 12/01 thì hạn mới là 11/02, phiếu kế tiếp lập đêm 06/02.
- **`KH2`:** phiếu báo đã ghi sổ ngày 05/01 là 30 giờ, 08/01 là 35, 13/01 là 38. Cộng dồn 30, 65, 103. Phiếu lập đêm 14/01. Phiếu báo ngày 15/01 thêm 20 giờ trong lúc phiếu còn mở: không có phiếu thứ hai. Làm xong 18/01 thì giờ đếm lại từ 0 kể từ ngày 19/01; phiếu báo của ngày 18/01 nhập muộn không tính.
- **`KH3`:** 06/01 chỉ số 12.300. 10/01 thay đồng hồ, chỉ số cuối 12.410, đồng hồ mới bắt đầu từ 0. 25/01 chỉ số 95. Giờ cộng dồn = 410 + 95 = 505, quá 500 nên phiếu lập đêm 26/01, trước hạn theo ngày (10/03/2027).

### 10.2 Chi phí của `M1` trong tháng 1

Vòng bi (nguyên vật liệu): tồn 10 cái, 1.200.000 đồng, nên 120.000 mỗi cái. Dầu bôi trơn (nguyên vật liệu): tồn 20 lít, 1.000.000 đồng, nên 50.000 mỗi lít. Bộ cờ lê (công cụ): 350.000 đồng.

| Phiếu | Khoản | Số tiền | Tài khoản |
|---|---|---|---|
| Sửa chữa | Xuất 3 vòng bi | 360.000 | 6272 |
| | Đảo phiếu xuất trên | −360.000 | 6272 |
| | Xuất lại 2 vòng bi | 240.000 | 6272 |
| | Bộ cờ lê | 350.000 | 6273 |
| | Hóa đơn dịch vụ, trước thuế | 1.500.000 | 6277 |
| Định kỳ `KH1` | 4 lít dầu | 200.000 | 6272 |

Phụ tùng 240.000 + 350.000 + 200.000 = 790.000. Dịch vụ 1.500.000. Cộng **2.290.000**, bằng phát sinh Nợ thuần của 6272 (440.000), 6273 (350.000) và 6277 (1.500.000).

### 10.3 Giờ dừng máy và khả dụng

| Máy | Từ | Tới | Giờ đồng hồ | Giờ mất | Lý do |
|---|---|---|---|---|---|
| `M1` | 05/01 08:00 | 05/01 14:00 | 6 | 5 | `BREAKDOWN` |
| `M1` | 12/01 08:00 | 12/01 12:00 | 4 | 4 | `MAINTENANCE` |
| `M2` | 30/01 08:00 | 02/02 08:00 | 72 | 18 | `BREAKDOWN` |
| `M3` | 20/01 13:00 | 20/01 17:00 | 4 | 4 | `NO_MATERIAL` |
| `M3` | 21/01 08:00 | 21/01 10:00 | 2 | 2 | `SETUP` |

Lần dừng của `M2` có 40 trong 72 giờ thuộc tháng 1, nên 18 × 40 / 72 = 10 giờ mất vào tháng 1 và 8 giờ vào tháng 2.

| Trung tâm | Tháng | Giờ máy đã báo | Giờ mất tính vào khả dụng | Bảo trì | Khả dụng |
|---|---|---|---|---|---|
| `TT1` | 1 | 320 | 5 + 10 = 15 | 4 | 320 / 335 = 95,52% |
| `TT1` | 2 | 300 | 8 | 0 | 300 / 308 = 97,40% |
| `TT2` | 1 | 150 | 4 + 2 = 6 | 0 | 150 / 156 = 96,15% |

Số giờ đã báo ở bảng này đặt riêng để tính khả dụng, không nối với phiếu báo của mục 10.1.

## 11. Kho nâng cao (lát 5)

Cách tính ở [bản thiết kế lát 5](../thiet-ke-lat-5.md). Mọi số ở ngày 10/01/2027, kho `KHO1`.

### 11.1 Tồn ban đầu

Thứ tự đi lấy: `A-01` là 10, `A-02` 20, `A-03` 30, `A-04` 40, `A-05` 50, `A-06` 60. Các ô `B-01` tới `B-04` không khai.

| Mặt hàng | Lô | Hạn dùng | Nhập lần đầu | Ô | Tồn |
|---|---|---|---|---|---|
| `SUA` (hộp; thùng = 24 hộp) | `L1` | 31/12/2026 | 01/10/2026 | `A-03` | 10 |
| | `L2` | 20/01/2027 | 05/12/2026 | `A-02` | 30 |
| | `L3` | 15/03/2027 | 02/12/2026 | `A-01` | 50 |
| | `L3` | | | `A-04` | 20 |
| | `L4` | 15/03/2027 | 20/12/2026 | `B-01` | 100 |
| `VAI` (mét, theo lô, không hạn dùng) | `B1` | | 03/11/2026 | `B-03` | 40 |
| | `A9` | | 01/12/2026 | `B-04` | 60 |
| `OC` (cái, không theo lô) | | | | `A-04` | 500 |
| | | | | chưa xếp ô | 300 |

Tồn của kho: `SUA` 210, `VAI` 100, `OC` 800.

### 11.2 Gợi ý khi xuất

| Phiếu | Cần | Gợi ý theo thứ tự |
|---|---|---|
| `X1` (đơn bán 4 thùng `SUA`) | 96 hộp | `L2` ở `A-02` 30; `L3` ở `A-01` 50; `L3` ở `A-04` 16 |
| `X2`, lập sau khi `X1` đã trình | 40 hộp `SUA` | `L3` ở `A-04` 4; `L4` ở `B-01` 36 |
| `X3` | 600 `OC` | `A-04` 500; chưa xếp ô 100 |
| Hỏi thử khi chưa có phiếu nào | 50 mét `VAI` | `B1` 40; `A9` 10 (theo ngày nhập, không theo tên lô) |
| Hỏi thử khi chưa có phiếu nào | 300 hộp `SUA` | 200 hộp theo thứ tự trên, thiếu 100; 10 hộp nằm ở lô hết hạn |

### 11.3 Ghi nhận lô khác gợi ý

- `X1`, `X2` theo gợi ý: không dòng nào bị ghi nhận, dù duyệt `X2` trước `X1`.
- `X1` theo gợi ý và đã ghi sổ, `X2` lấy 40 hộp `L4`: kho còn 4 hộp `L3`, nên ghi nhận `SKIPPED_EARLIER`, lô bị bỏ qua là `L3`.
- Phiếu xuất hủy 10 hộp `L1`: ghi nhận `EXPIRED`.

### 11.4 Danh sách lấy hàng của `X1`, `X2`, `X3`

| Ô | Mặt hàng | Lô | Số lượng | Chia |
|---|---|---|---|---|
| `A-01` | `SUA` | `L3` | 50 | `X1` 50 |
| `A-02` | `SUA` | `L2` | 30 | `X1` 30 |
| `A-04` | `OC` | | 500 | `X3` 500 |
| `A-04` | `SUA` | `L3` | 20 | `X1` 16, `X2` 4 |
| `B-01` | `SUA` | `L4` | 36 | `X2` 36 |
| chưa xếp ô | `OC` | | 100 | `X3` 100 |

Tổng 736 = 96 + 40 + 600.

### 11.5 Gợi ý ô cất hàng

`A-01` là ô cố định của `SUA`, `A-05` là ô cố định của `VAI`. `A-05`, `A-06`, `B-02` đang trống; một phiếu nhập nháp nhắm tới `B-02`.

Cất `SUA` lô `L4`: `A-01` (`FIXED`), `B-01` (`SAME_LOT`), `A-02`, `A-03`, `A-04` (`SAME_ITEM`), `A-06` (`EMPTY`). Không có `A-05` và `B-02`.

### 11.6 Chuyển ô

`X3` đang chờ duyệt, đã chọn 100 `OC` chưa xếp ô.

- Chuyển 250 `OC` từ chưa xếp ô sang `A-06`: bị từ chối, chỉ còn chuyển được 200.
- Chuyển 200: chưa xếp ô còn 100, `A-06` có 200, `A-04` vẫn 500. Tổng vẫn 800, giá trị tồn không đổi.
- Sau đó duyệt `X3`: `A-04` và chưa xếp ô về 0, `A-06` còn 200, bằng tồn của kho 800 − 600.

### 11.7 Cảnh báo

Tính trên tồn ban đầu, với số đang giữ ở cột thứ ba.

| Mặt hàng | Tồn | Đang giữ | Khả dụng | Tồn tối thiểu | Kết quả |
|---|---|---|---|---|---|
| `SUA` | 210 | 60 | 150 | 250 | Thiếu 100; 10 hộp ở lô hết hạn |
| `OC` | 800 | 350 | 450 | 500 | Thiếu 50 |
| `VAI` | 100 | 0 | 100 | 100 | Không cảnh báo (bằng mức) |
| `KEO` (chưa từng nhập) | 0 | 0 | 0 | 20 | Thiếu 20 |

Hạn dùng: `L1` quá hạn 10 ngày; `L2` còn 10 ngày; `L3`, `L4` còn 64 ngày. Báo trước 60 ngày thì hiện `L1`, `L2`; báo trước 90 ngày thì hiện cả bốn.

## 12. Năng lực và lịch xưởng (lát 6)

Cách tính ở [bản thiết kế lát 6](../thiet-ke-lat-6.md). Giờ gốc là thứ Hai 11/01/2027, 08:00. Nghỉ Chủ nhật.

Các số ở 12.2 đến 12.4 đã đối chiếu với một chương trình riêng xếp theo lưới từng phút.

### 12.1 Dữ liệu

Ca `HC`: 08:00–17:00, nghỉ 12:00–13:00, tức 8 giờ.

| Trung tâm | Chỗ làm | Hiệu suất | Ca |
|---|---|---|---|
| `TT1` | 2 (`M1`, `M2`) | 80% | `HC` |
| `TT2` | 1 (`M3`) | 100% | `HC` |

`M2` có phiếu bảo trì đang mở, dự kiến 12/01, 4 giờ.

| Lệnh | Số lượng | Bắt đầu | Hạn | Công đoạn 1 | Công đoạn 2 |
|---|---|---|---|---|---|
| `L1` | 100 | 11/01 | 13/01 | `TT1`, 0,08 giờ/cái → 8 / 80% = 10 giờ | `TT2`, 0,06 → 6 giờ |
| `L2` | 200 | 11/01 | 14/01 | `TT1`, 0,04 → 8 / 80% = 10 giờ | `TT2`, 0,05 → 10 giờ |
| `L3` | 50 | 12/01 | 14/01 | `TT2`, 0,08 → 4 giờ | `TT1`, 0,064 → 3,2 / 80% = 4 giờ |

### 12.2 Lịch lần đầu

| Lệnh, công đoạn | Chỗ làm | Bắt đầu | Kết thúc | Giờ chờ |
|---|---|---|---|---|
| `L1`-1 | `M1` | T2 11/01 08:00 | T3 12/01 10:00 | 0 |
| `L1`-2 | `M3` | T3 12/01 10:00 | T3 12/01 17:00 | 0 |
| `L2`-1 | `M2` | T2 11/01 08:00 | T3 12/01 15:00 | 0 |
| `L2`-2 | `M3` | T4 13/01 08:00 | T5 14/01 10:00 | 2 |
| `L3`-1 | `M3` | T5 14/01 10:00 | T5 14/01 15:00 | 18 |
| `L3`-2 | `M1` | T5 14/01 15:00 | T6 15/01 10:00 | 0 |

- `L2`-1 vào `M2` dù sáng thứ Ba máy bảo trì: xong 15:00 thứ Ba. Chờ `M1` thì tới 12:00 thứ Tư mới xong.
- `L3`-1 làm được từ 08:00 thứ Ba. Chỗ trống 08:00–10:00 của `M3` chỉ có 2 giờ, không đủ 4 giờ. Giờ chờ: thứ Ba 8, thứ Tư 8, thứ Năm 2.
- `L1`, `L2` kịp hạn. `L3` xong 15/01, **trễ 1 ngày**, nơi chờ lâu nhất là `TT2`. Điểm nghẽn: `TT2`.

Tải (giờ đã xếp / giờ có):

| Trung tâm | 11/01 | 12/01 | 13/01 | 14/01 | 15/01 | Cộng |
|---|---|---|---|---|---|---|
| `TT1` | 16 / 16 | 4 / 12 | 0 / 16 | 2 / 16 | 2 / 16 | 24 |
| `TT2` | 0 / 8 | 6 / 8 | 8 / 8 | 6 / 8 | 0 / 8 | 20 |

### 12.3 Sau khi ghim `L3`-1 vào 08:00 ngày 12/01

| Lệnh, công đoạn | Chỗ làm | Bắt đầu | Kết thúc |
|---|---|---|---|
| `L3`-1 | `M3` | T3 12/01 08:00 | T3 12/01 12:00 |
| `L1`-1 | `M1` | T2 11/01 08:00 | T3 12/01 10:00 |
| `L1`-2 | `M3` | T3 12/01 13:00 | T4 13/01 10:00 |
| `L2`-1 | `M2` | T2 11/01 08:00 | T3 12/01 15:00 |
| `L2`-2 | `M3` | T4 13/01 10:00 | T5 14/01 12:00 |
| `L3`-2 | `M1` | T3 12/01 13:00 | T3 12/01 17:00 |

Cả ba lệnh kịp hạn. Bỏ ghim và đặt `L3` ưu tiên số 1 cũng ra đúng lịch này.

### 12.4 Ca qua đêm

`TT3` một chỗ, 100%, ca 22:00–06:00 nghỉ 02:00–02:30, tức 7,5 giờ. Việc 10 giờ làm được từ 20:00 thứ Bảy 16/01.

- Chủ nhật nghỉ: ca thứ Bảy làm 7,5 giờ tới 06:00 Chủ nhật; còn 2,5 giờ làm từ 22:00 thứ Hai, xong **00:30 thứ Ba 19/01**.
- Có ngày riêng mở Chủ nhật 17/01: còn 2,5 giờ làm từ 22:00 Chủ nhật, xong **00:30 thứ Hai 18/01**.
- Tải tính theo ngày bắt đầu ca: 16/01 là 7,5 giờ; phần còn lại là 2,5 giờ ở ngày 18/01, hoặc 17/01 khi có ngày riêng.

### 12.5 Số còn phải làm

Lệnh 100 cái. Công đoạn 1 đã đạt 60, hỏng 3. Công đoạn 2 đã đạt 50, hỏng 2.

- Công đoạn 1 còn 100 − 60 = 40, nên tổng cộng sẽ giao 100.
- Công đoạn 2 còn nhỏ hơn giữa 100 − 50 = 50 và 100 − 50 − 2 = 48, tức 48.
- Lệnh xong với 98 cái, thiếu 2.

### 12.6 OEE của `TT2` tháng 1/2027

Tháng có 31 ngày, 5 Chủ nhật, nghỉ lễ 01/01, nên 25 ngày làm việc × 8 giờ × 1 máy = **200 giờ kế hoạch**. Dữ liệu ở mục này đặt riêng, không nối với lịch ở trên.

| Khoản | Giờ |
|---|---|
| Bảo trì có kế hoạch | 4 |
| Không có việc | 16 |
| Giờ máy đã báo | 150 |
| Giờ mất đã ghi | 6 |
| Giờ chuẩn của số đã làm | 135 |

- Khả dụng = 150 / (200 − 4 − 16) = 150 / 180 = 83,33%.
- Hiệu suất = 135 / 150 = 90%. Chất lượng 950 đạt trên 1.000 = 95%.
- OEE = 150/180 × 135/150 × 95% = **71,25%**. Nhân ba số đã làm tròn sẽ ra 71,247%.
- Giờ chưa rõ lý do = 180 − 150 − 6 = 24.

## 13. Trạm xưởng (lát 7)

Kiểm bằng tay và bằng một chương trình tính riêng.

### 13.1 Ngày mẫu: thứ Ba 12/01/2027

Trung tâm `TT1`, máy `M1`. Ca `HC` 08:00–17:00 nghỉ 12:00–13:00; ca `DEM` 22:00–06:00 nghỉ 02:00–02:30. Công đoạn `L1`-1 đơn giá khoán 10.000 đồng. Máy `M1` dừng vì hỏng từ 10:00 tới 10:30.

| Dòng | Nhân viên | Bắt đầu | Kết thúc | Đạt | Hỏng |
|---|---|---|---|---|---|
| 1 | `NV05` | 08:00 | 11:30 | 40 | 2 |
| 2 | `NV06` | 09:00 | 12:00 | 10 | 0 |
| 3 | `NV05` | 11:30 | 15:00 | 30 | 0 |
| 4 | `NV06` | 14:00 | 17:30 | 15 | 1 |
| 5 | `NV07` | 21:45 | 06:10 hôm sau | 60 | 0 |

### 13.2 Giờ của từng dòng

| Dòng | Giờ công | Giờ máy |
|---|---|---|
| 1 | 3,5 | 3,5 − 0,5 lúc máy dừng = 3 |
| 2 | 3 | 09:00–11:30 đã tính cho dòng 1; còn 11:30–12:00 = 0,5 |
| 3 | 3,5 − 1 giờ nghỉ = 2,5 | 11:30–12:00 đã tính cho dòng 2; còn 13:00–15:00 = 2 |
| 4 | 3,5 | 14:00–15:00 đã tính cho dòng 3; còn 15:00–17:30 = 2,5 |
| 5 | 8 giờ 25 phút − 30 phút = 7 giờ 55 phút = 7,9167 | 7,9167 |

Kiểm: máy `M1` ban ngày chạy từ 08:00 tới 17:30 là 9,5 giờ, trừ nghỉ 1 giờ, trừ dừng 0,5 giờ = 8 giờ = 3 + 0,5 + 2 + 2,5.

### 13.3 Phiếu báo gom được

| Phiếu | Nhân viên | Giờ công | Giờ máy | Đạt | Hỏng | Tiền khoán |
|---|---|---|---|---|---|---|
| Ca `HC` 12/01 | `NV05` | 6 | 5 | 70 | 2 | 700.000 |
| | `NV06` | 6,5 | 3 | 25 | 1 | 250.000 |
| Ca `DEM` 12/01 | `NV07` | 7,9167 | 7,9167 | 60 | 0 | 600.000 |

### 13.4 Ngày và ca theo lúc bấm

| Lúc bấm | Cộng 60 phút | Ngày, ca |
|---|---|---|
| 12/01 07:10 | 08:10 | 12/01 `HC` |
| 12/01 17:30 | 18:30 | 12/01 `HC` (làm thêm) |
| 12/01 21:45 | 22:45 | 12/01 `DEM` |
| 13/01 01:00 | 02:00 | 12/01 `DEM` |
| 13/01 06:30 | 07:30 | 12/01 `DEM` (làm thêm) |
| 17/01 08:00, Chủ nhật | 09:00 | 17/01 `HC` |

### 13.5 Gom từ trạm so với phiếu gõ tay của GĐ 4

Bấm ở trạm đúng số đạt của bộ số liệu GĐ 4, chia thành nhiều dòng việc: `NV05` 500 cái `L1`, 100 cái `L3`, 300 cái `L2`; `NV06` 540 cái `L2`. Tiền khoán sau khi gom và duyệt phải là 5.000.000 + 1.000.000 + 3.000.000 + 5.400.000 = **14.400.000**, bằng phiếu gõ tay.
