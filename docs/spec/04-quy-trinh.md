# 4. Quy trình xuyên suốt

Năm quy trình dưới đây chạy ngang qua nhiều phân hệ; cột cuối là mã sự kiện mà phân hệ Kế toán bắt để sinh bút toán (chi tiết Nợ/Có ở [mục 6](06-hach-toan.md)).

## 4.1 Bán hàng → Thu tiền (Order-to-Cash)

| # | Bước | Chứng từ | Phân hệ | Sự kiện hạch toán |
|---|---|---|---|---|
| 1 | Báo giá theo bảng giá, chiết khấu | Báo giá | Bán hàng | — |
| 2 | Nhận đơn: kiểm tra hạn mức công nợ và tồn kho có thể hứa (ATP); hàng MTO sinh yêu cầu sản xuất | Đơn bán hàng | Bán hàng | — (giữ hàng) |
| 3 | Soạn và xuất hàng | Phiếu xuất kho bán hàng | Kho | SAL-DLV |
| 4 | Lập hóa đơn điện tử gửi khách | Hóa đơn GTGT | Bán hàng | SAL-INV |
| 5 | Thu tiền, đối trừ vào từng hóa đơn | Phiếu thu / báo có | Tài chính | FIN-RCV |
| 6 | Hàng bán bị trả lại, giảm giá | Phiếu nhập hàng trả lại, hóa đơn điều chỉnh | Bán hàng, Kho | SAL-RET |

## 4.2 Mua hàng → Thanh toán (Procure-to-Pay)

| # | Bước | Chứng từ | Phân hệ | Sự kiện hạch toán |
|---|---|---|---|---|
| 1 | Đề nghị mua từ MRP hoặc phòng ban | Đề nghị mua hàng | Mua hàng | — |
| 2 | Lấy báo giá, chọn nhà cung cấp | Yêu cầu báo giá | Mua hàng | — |
| 3 | Duyệt đơn mua theo hạn mức tiền | Đơn mua hàng (PO) | Mua hàng | — |
| 4 | Nhận hàng, kiểm tra chất lượng đầu vào (IQC) | Phiếu nhập kho, biên bản kiểm tra | Kho, Chất lượng | PUR-GR |
| 5 | Nhận hóa đơn, đối chiếu 3 chiều PO – phiếu nhập – hóa đơn | Hóa đơn mua vào | Mua hàng, Kế toán | PUR-INV |
| 6 | Đề nghị thanh toán đến hạn, chi tiền | Đề nghị thanh toán, ủy nhiệm chi | Tài chính | FIN-PAY |

## 4.3 Kế hoạch → Sản xuất (Plan-to-Produce)

| # | Bước | Chứng từ | Phân hệ | Sự kiện hạch toán |
|---|---|---|---|---|
| 1 | Gộp dự báo và đơn hàng thành kế hoạch sản xuất tổng (MPS) | Kế hoạch sản xuất | Kế hoạch | — |
| 2 | Chạy MRP: nổ BOM, trừ tồn và hàng đang về → đề nghị mua NVL + lệnh sản xuất dự kiến | Kết quả MRP | Kế hoạch | — |
| 3 | Phát hành lệnh: sản phẩm, số lượng, phiên bản BOM, routing, ngày | Lệnh sản xuất | Sản xuất | — |
| 4 | Xuất NVL theo định mức; xuất vượt phải duyệt | Phiếu xuất NVL cho lệnh | Kho | MFG-ISS |
| 5 | Báo cáo công đoạn: giờ máy, giờ công, số đạt, số hỏng, người làm | Phiếu báo cáo công đoạn | Sản xuất | — (dữ liệu cho lương khoán, giá thành) |
| 6 | Kiểm tra thành phẩm (QC), xử lý hàng lỗi | Phiếu kiểm tra | Chất lượng | — |
| 7 | Nhập kho sản phẩm theo giá tạm tính | Phiếu nhập kho sản phẩm | Kho | MFG-RCV |
| 8 | Đóng lệnh, kết chuyển chi phí, tính giá thành thực tế | Bảng tính giá thành | Kế toán | MFG-CLOSE |

## 4.4 Tuyển dụng → Trả lương (Hire-to-Pay)

| # | Bước | Chứng từ | Phân hệ | Sự kiện hạch toán |
|---|---|---|---|---|
| 1 | Tiếp nhận, ký hợp đồng, khai người phụ thuộc | Hồ sơ, hợp đồng lao động | Nhân sự | — |
| 2 | Xếp ca, chấm công, nghỉ phép, tăng ca | Bảng chấm công, đơn nghỉ, đơn tăng ca | Nhân sự | — |
| 3 | Lấy sản lượng khoán từ báo cáo công đoạn | Bảng sản lượng | Sản xuất → Nhân sự | — |
| 4 | Tính và duyệt bảng lương | Bảng lương, phiếu lương | Nhân sự | HR-PAY, HR-INS |
| 5 | Chi lương qua ngân hàng; nộp bảo hiểm, thuế TNCN | Ủy nhiệm chi | Tài chính | FIN-SAL |

## 4.5 Ghi sổ → Báo cáo (Record-to-Report), chạy cuối kỳ

1. Kiểm tra mọi chứng từ trong kỳ đã ghi sổ, không còn sự kiện lỗi trong hàng đợi hạch toán.
2. Khấu hao tài sản cố định, phân bổ chi phí chờ phân bổ (ACC-DEP, ACC-ALLOC).
3. Tính giá xuất kho NVL → phân bổ chi phí sản xuất chung → tính giá thành → tính giá vốn hàng bán (thứ tự bắt buộc, xem [mục 7](07-gia-thanh.md)).
4. Đánh giá lại số dư ngoại tệ (ACC-FX).
5. Bù trừ công nợ cho các cặp khách hàng – nhà cung cấp đã liên kết, kèm biên bản đối chiếu hai bên ký (ACC-NET).
6. Kết chuyển doanh thu, chi phí vào TK 911, lãi lỗ vào TK 421 (ACC-CLOSE).
7. Khóa kỳ; lập Báo cáo tình hình tài chính (tên mới của Bảng cân đối kế toán theo TT99), Báo cáo kết quả kinh doanh, Lưu chuyển tiền tệ, tờ khai thuế GTGT, TNCN.
