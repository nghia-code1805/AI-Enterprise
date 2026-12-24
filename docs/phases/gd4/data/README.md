# Bộ số liệu mẫu của GĐ 4: một tháng lương của tám người

Bộ này dùng cho cổng của GĐ 4 ([README](../README.md)): bảng lương mẫu khớp tính tay, lương khoán và giá thành dùng chung số liệu công đoạn, và số dư 334, 338, 3335 về 0 sau khi chi và nộp hết.

Test cổng `Gd4GateIT` (`mep-core`, lát 6 của [bản thiết kế](../thiet-ke.md)) sẽ làm đúng các nghiệp vụ dưới đây qua API, người lập và người duyệt khác nhau, sự kiện do worker xử lý. Phần 5 kiểm bằng unit test của `PayrollCalculator` ở lát 2.

Số mong đợi tính theo công thức của bản thiết kế và kiểm lại bằng phép tính `Decimal` độc lập (làm tròn `HALF_UP` về đồng), không lấy từ chương trình. Test đỏ thì đối chiếu lại, không sửa số cho khớp chương trình.

Đơn vị: đồng. "tr" là triệu đồng.

## 1. Giả định

- Tenant mới, năm tài chính 2027. Tháng lương 01/2027, ngày trả dự kiến 31/01/2027.
- Nghỉ hằng tuần Chủ nhật (3, 10, 17, 24, 31). Ngày lễ 01/01 (thứ Sáu). Ngày 8 giờ. Công chuẩn theo lịch: **26**, gồm cả ngày lễ.
- Mọi đơn vị ở vùng I. Tỷ lệ TNLĐ 0,5%.
- Tham số: mức tham chiếu 2.530.000 (trần 50.600.000); lương tối thiểu vùng I 5.700.000 (trần BHTN 114.000.000); giảm trừ 15,5tr và 6,2tr; tiền ăn miễn thuế 1.200.000; làm thêm tối đa 40 giờ mỗi tháng.

Các tham số này phải đối chiếu văn bản gốc (mục 12 của [bản yêu cầu](../yeu-cau.md)). Tham số thật khác thì phải tính lại bộ này.

| Đơn vị | Loại | Cấp trên |
|---|---|---|
| `DV1` | Pháp nhân | |
| `HC`, `KD` | Phòng | `DV1` |
| `NM` | Nhà máy | `DV1` |
| `PX1`, `PX2` | Phân xưởng | `NM` |

**Khoản lương tự khai:**

| Mã | Áp dụng | Công thức | Thuế | Đóng bảo hiểm | Tính vào đơn giá giờ |
|---|---|---|---|---|---|
| `MEAL` Tiền ăn | Hợp đồng | `AMOUNT` | Miễn tới mức `pit.exempt.meal` | Không | Không |
| `DUTY` Trách nhiệm | Hợp đồng | `AMOUNT * PAID_DAYS / STANDARD_DAYS` | Chịu | Có | Có |
| `DILIGENCE` Chuyên cần | Hợp đồng | `IF(UNPAID_DAYS = 0, AMOUNT, 0)` | Chịu | Không | Không |
| `SALES_BONUS` Thưởng doanh số | Nhập tay | `AMOUNT` | Chịu | Không | Không |

**Nhân viên và hợp đồng:**

| Mã | Đơn vị | Nhóm chi phí | Cách trả | Lương hợp đồng | Khoản kèm theo | Người phụ thuộc | Thuế |
|---|---|---|---|---|---|---|---|
| `NV01` | `HC` | Quản lý (6421) | Thời gian | 20.000.000 | | 0 | Lũy tiến |
| `NV02` | `KD` | Bán hàng (6411) | Thời gian | 30.000.000 | `MEAL` 1.500.000 | 1 | Lũy tiến |
| `NV03` | `PX1` | Quản lý xưởng (6271) | Thời gian | 60.000.000 | | 2 | Lũy tiến |
| `NV04` | `PX1` | Trực tiếp (622) | Thời gian | 10.400.000 | `DUTY` 1.040.000; `DILIGENCE` 500.000 | 0 | Lũy tiến |
| `NV05` | `PX1` | Trực tiếp (622) | Khoán | 7.800.000 | `DILIGENCE` 500.000 | 0 | Lũy tiến |
| `NV06` | `PX2` | Trực tiếp (622) | Khoán | 7.800.000, vào làm 18/01 | | 0 | Lũy tiến |
| `NV07` | `HC` | Quản lý (6421) | Thời gian | 6.000.000, hợp đồng 2 tháng, không đóng bảo hiểm **[CM]** | | 0 | 10% |
| `NV08` | `PX2` | Trực tiếp (622) | Thời gian | 20.800.000 | | 0 | Lũy tiến |

`NV06` nhận lương tiền mặt, những người khác chuyển khoản.

## 2. Nghiệp vụ

| # | Ngày | Chứng từ | Nội dung | Kiểm thêm |
|---|---|---|---|---|
| 1 | 02/01 | Phiếu kế toán | Nợ 112 / Có 41111 500tr; rút 10tr về quỹ tiền mặt (Nợ 111 / Có 112) | |
| 2 | 02/01 | Hợp đồng | Nhập tám hợp đồng bằng mẫu, duyệt một lần | Người nhập tự duyệt bị chặn |
| 3 | 04/01 | Lệnh | `L1`, `L3` ở `PX1`; `L2` ở `PX2` | |
| 4 | 15/01 | Tạm ứng | `NV08` 2.000.000, chi từ ngân hàng | FIN-SAL: Nợ 334 / Có 112 |
| 5 | 30/01 | Phiếu báo công đoạn | Bảng dưới | |
| 6 | 30/01 | Đơn nghỉ | `NV04`: 1 ngày phép năm, 1 ngày không lương | Bảng công có ngày nghỉ mà thiếu đơn bị chặn |
| 7 | 31/01 | Bảng công | Bốn đơn vị, bảng dưới | |
| 8 | 31/01 | Bảng lương | Nhập `SALES_BONUS` 5tr cho `NV02`, tính, trình | Sửa người phụ thuộc rồi trình: `409 MEP-HR-PAYROLL-STALE`; trả lại như cũ, tính lại |
| 9 | 31/01 | Duyệt | Trưởng phòng nhân sự, rồi Giám đốc | Trước khi HR-INS ghi sổ, bảng lương vẫn `APPROVED` |
| 10 | 31/01 | Phiếu báo công đoạn | Thêm cho `NV05` ngày 30/01 | `409 MEP-HR-PAYROLL-CLOSED` |
| 11 | 31/01 | Phiếu đảo bảng lương | Đảo, ghi sổ, rồi lập, tính và duyệt lại bảng mới | Sau khi đảo, 622, 6271, 6411, 6421, 3335, 338 bằng 0, 334 dư Nợ 2.000.000 |
| 12 | 31/01 | Đợt chi và phiếu chi | Chuyển khoản bảy người; tiền mặt `NV06` | Lập phiếu thứ hai cho cùng đợt bị chặn; ngày chi 02/02 cho lần chi đầu bị chặn |
| 13 | 31/01 | Phiếu chi | Nộp bảo hiểm và KPCĐ; nộp thuế | Nộp vượt 1 đồng bị chặn |
| 14 | 31/01 | Đối chiếu | `GET /api/payroll-reconciliation` | Khớp, mọi số dư bằng 0 |

**Tiền khoán** (đã làm tròn theo dòng phiếu báo):

| Nhân viên | Phân xưởng | Lệnh | Tiền khoán |
|---|---|---|---|
| `NV05` | `PX1` | `L1` | 5.000.000 |
| `NV05` | `PX1` | `L3` | 1.000.000 |
| `NV05` | `PX2` | `L2` | 3.000.000 |
| `NV06` | `PX2` | `L2` | 5.400.000 |

Giờ công báo ở xưởng của `PX1`: `L1` 150, `L3` 50.

**Bảng công:**

| Nhân viên | Ngày làm | Lễ | Phép | Không lương | Làm thêm và làm đêm |
|---|---|---|---|---|---|
| `NV01`, `NV02`, `NV03`, `NV07` | 25 | 1 | | | |
| `NV04` | 23 | 1 | 1 | 1 | Ngày thường: 10 giờ ban ngày; 4 giờ đêm ở ngày không làm thêm ban ngày; 2 giờ đêm ở ngày đã làm thêm ban ngày. Chủ nhật 8 giờ. Ngày lễ 8 giờ. Giờ thường làm ban đêm 16 giờ |
| `NV05` | 25 | 1 | | | Ngày thường 10 giờ ban ngày |
| `NV06` | 12 (từ 18/01) | | | | |
| `NV08` | 25 | 1 | | | Ngày thường 50 giờ ban ngày (vượt giới hạn 10 giờ) |

## 3. Kết quả từng người

| | `NV01` | `NV02` | `NV03` | `NV04` |
|---|---|---|---|---|
| Lương thời gian | 20.000.000 | 30.000.000 | 60.000.000 | 10.000.000 |
| Khoản khác | | `MEAL` 1.500.000; `SALES_BONUS` 5.000.000 | | `DUTY` 1.000.000; `DILIGENCE` 0 |
| Làm thêm, làm đêm | | | | 3.960.000 |
| **Thu nhập** | 20.000.000 | 36.500.000 | 60.000.000 | 14.960.000 |
| Lương đóng BHXH / BHTN | 20.000.000 | 30.000.000 | 50.600.000 / 60.000.000 | 11.440.000 |
| BHXH 8% | 1.600.000 | 2.400.000 | 4.048.000 | 915.200 |
| BHYT 1,5% | 300.000 | 450.000 | 759.000 | 171.600 |
| BHTN 1% | 200.000 | 300.000 | 600.000 | 114.400 |
| **Bảo hiểm người lao động** | 2.100.000 | 3.150.000 | 5.407.000 | 1.201.200 |
| Phần miễn thuế | 0 | 1.200.000 | 0 | 3.960.000 |
| Thu nhập tính thuế | 2.400.000 | 10.450.000 | 26.693.000 | 0 |
| **Thuế** | 120.000 | 545.000 | 2.169.300 | 0 |
| **Thực nhận** | 17.780.000 | 32.805.000 | 52.423.700 | 13.758.800 |
| Doanh nghiệp đóng (cả KPCĐ) | 4.700.000 | 7.050.000 | 11.985.000 | 2.688.400 |

| | `NV05` | `NV06` | `NV07` | `NV08` |
|---|---|---|---|---|
| Lương thời gian | 300.000 (ngày lễ) | 0 | 6.000.000 | 20.800.000 |
| Tiền khoán | 9.000.000 | 5.400.000 | | |
| Khoản khác | `DILIGENCE` 500.000 | | | |
| Làm thêm, làm đêm | 214.286 | | | 7.500.000 |
| **Thu nhập** | 10.014.286 | 5.400.000 | 6.000.000 | 28.300.000 |
| Lương đóng BHXH / BHTN | 7.800.000 | không đóng | không đóng | 20.800.000 |
| BHXH 8% | 624.000 | 0 | 0 | 1.664.000 |
| BHYT 1,5% | 117.000 | 0 | 0 | 312.000 |
| BHTN 1% | 78.000 | 0 | 0 | 208.000 |
| **Bảo hiểm người lao động** | 819.000 | 0 | 0 | 2.184.000 |
| Phần miễn thuế | 214.286 | 0 | 0 | 6.000.000 |
| Thu nhập tính thuế | 0 | 0 | 6.000.000 | 4.616.000 |
| **Thuế** | 0 | 0 | 600.000 | 230.800 |
| Tạm ứng | | | | 2.000.000 |
| **Thực nhận** | 9.195.286 | 5.400.000 | 5.400.000 | 23.885.200 |
| Doanh nghiệp đóng (cả KPCĐ) | 1.833.000 | 0 | 0 | 4.888.000 |

Cách ra các số khó:

- `NV01` là ví dụ của mục 8: 4.700.000 gồm 4.300.000 bảo hiểm và 400.000 KPCĐ.
- `NV02`: 10.450.000 = 36.500.000 − 1.200.000 − 3.150.000 − 15.500.000 − 6.200.000. Thuế 10tr × 5% + 0,45tr × 10%.
- `NV03`: BHXH, BHYT chạm trần 50.600.000; BHTN thì chưa chạm trần riêng. Thuế 500.000 + 16.693.000 × 10%.
- `NV04`: ngày được trả 23 + 1 + 1 = 25. Đơn giá giờ (10.400.000 + 1.040.000) / 208 = 55.000.

  | Loại giờ | Tính | Tiền |
  |---|---|---|
  | Ngày thường, ban ngày | 10 × 55.000 × 150% | 825.000 |
  | Đêm, chưa làm thêm ban ngày | 4 × 55.000 × 200% | 440.000 |
  | Đêm, đã làm thêm ban ngày | 2 × 55.000 × 210% | 231.000 |
  | Chủ nhật | 8 × 55.000 × 200% | 880.000 |
  | Ngày lễ | 8 × 55.000 × 300% | 1.320.000 |
  | Giờ thường ban đêm | 16 × 55.000 × 30% | 264.000 |

- `NV05`: đơn giá khoán giờ 9.000.000 / (200 + 10); trả thêm 10 giờ × 50% = 214.286.
- `NV06`: 14 ngày làm việc trước ngày vào làm (26 − 12) nên không đóng bảo hiểm.
- `NV08`: làm thêm 50 × 100.000 × 150% = 7.500.000; vượt 10 trên 50 giờ nên 1.500.000 chịu thuế.

**Tổng:** thu nhập 181.174.286; bảo hiểm người lao động 14.861.200; thuế 3.665.100; tạm ứng 2.000.000; thực nhận 160.647.986; doanh nghiệp đóng 33.144.400.

## 4. Bút toán và số dư

**HR-PAY** (31/01), Có 334: 181.174.286

| Nợ | Đơn vị | Lệnh | Số tiền |
|---|---|---|---|
| 622 | `PX1` | `L1` | 5.000.000 |
| 622 | `PX1` | `L3` | 1.000.000 |
| 622 | `PX2` | `L2` | 8.400.000 |
| 622 | `PX1` | | 15.974.286 |
| 622 | `PX2` | | 28.300.000 |
| 6271 | `PX1` | | 60.000.000 |
| 6411 | `KD` | | 36.500.000 |
| 6421 | `HC` | | 26.000.000 |

Tổng ba dòng có lệnh 14.400.000 bằng tổng tiền khoán của phiếu báo công đoạn (cổng 2).

**HR-INS** (31/01)

| Nợ | Đơn vị | Số tiền | | Có | Doanh nghiệp | Người lao động | Cộng |
|---|---|---|---|---|---|---|---|
| 622 | `PX1` | 4.521.400 | | 3383 | 24.612.000 | 11.251.200 | 35.863.200 |
| 622 | `PX2` | 4.888.000 | | 3384 | 4.219.200 | 2.109.600 | 6.328.800 |
| 6271 | `PX1` | 11.985.000 | | 3386 | 1.500.400 | 1.500.400 | 3.000.800 |
| 6411 | `KD` | 7.050.000 | | 3382 | 2.812.800 | | 2.812.800 |
| 6421 | `HC` | 4.700.000 | | 3335 | | 3.665.100 | 3.665.100 |
| 334 | | 18.526.300 | | | | | |
| **Cộng** | | **51.670.700** | | | | | **51.670.700** |

**FIN-SAL**

| Phiếu chi | Nợ | Có | Số tiền |
|---|---|---|---|
| Tạm ứng `NV08` | 334 | 112 | 2.000.000 |
| Đợt chuyển khoản, 7 người | 334 | 112 | 155.247.986 |
| Đợt tiền mặt, 1 người | 334 | 111 | 5.400.000 |
| Bảo hiểm và KPCĐ | 3383, 3384, 3386, 3382 | 112 | 48.005.600 |
| Thuế TNCN | 3335 | 112 | 3.665.100 |

**Số dư cuối tháng, trước khi chạy giá thành:**

| Tài khoản | Số dư |
|---|---|
| 111 | 4.600.000 |
| 112 | 281.081.314 |
| 334, 3335, 3382, 3383, 3384, 3386 | 0 |
| 622 | 68.083.686 |
| 6271 | 71.985.000 |
| 6411 | 43.550.000 |
| 6421 | 30.700.000 |
| 41111 | −500.000.000 |

**Nhân công trên bảng giá thành** (tiêu thức giờ công):

| Lệnh | Đích danh | Phần chia của phân xưởng | 622 của lệnh |
|---|---|---|---|
| `L1` | 5.000.000 | 20.495.686 × 150/200 = 15.371.765 | 20.371.765 |
| `L3` | 1.000.000 | phần còn lại 5.123.921 | 6.123.921 |
| `L2` | 8.400.000 | 33.188.000 | 41.588.000 |
| **Cộng** | 14.400.000 | 53.683.686 | 68.083.686 |

## 5. Ca chuyển mức và ca riêng

Kiểm bằng unit test của `PayrollCalculator`.

**Tham số đổi mức:**

| Ca | Lương đóng BHXH / BHTN | Bảo hiểm người lao động | Thuế | Thực nhận |
|---|---|---|---|---|
| Lương 120tr, tháng 12/2026, trả 05/01/2027 | 50.600.000 / 106.200.000 | 5.869.000 | 20.089.300 | 94.041.700 |
| Lương 120tr, tháng 01/2027 | 50.600.000 / 114.000.000 | 5.947.000 | 20.065.900 | 93.987.100 |
| Lương 60tr, tháng 06/2026 (chỉ kiểm bảo hiểm) | 46.800.000 / 60.000.000 | 3.744.000 + 702.000 + 600.000 = 5.046.000 | | |

Ca đầu: bảo hiểm theo tháng 12/2026, thuế thuộc năm 2027.

**Tổng hợp thuế năm** (không người phụ thuộc, đóng bảo hiểm trên 20tr, đủ 12 tháng): 11 tháng lương 20tr, tháng cuối thêm thưởng 50tr.

- Đã khấu trừ: 11 × 120.000 + 6.980.000 = 8.300.000.
- Cả năm: thu nhập tính thuế 78.800.000, biểu thuế nhân 12 nên nằm trọn ở bậc 5%: 3.940.000.
- Nộp thừa 4.360.000.

**Khấu trừ khác lũy tiến,** không đóng bảo hiểm:

| Ca | Thu nhập | Thuế |
|---|---|---|
| `FLAT`, đúng ngưỡng | 5.000.000 | 500.000 |
| `FLAT`, dưới ngưỡng | 4.999.999 | 0 |
| `FLAT_COMMITTED` | 6.000.000 | 0 |
| `NON_RESIDENT` | 30.000.000 | 6.000.000 |

**Công thức hỏng:** `AMOUNT / 0`, `A` gọi `B` gọi `A`, tên không có, 501 ký tự, `IF` thiếu đối số. Bốn ca sau bị từ chối lúc lưu; ca đầu là lỗi của từng người lúc tính.
