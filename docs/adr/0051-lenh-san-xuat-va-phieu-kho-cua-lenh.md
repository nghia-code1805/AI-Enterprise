# ADR 0051: Lệnh sản xuất là nguồn của bốn loại phiếu kho; xuất vượt định mức đi luồng duyệt riêng

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-23
- **Liên quan:** mục 4.3, 6, 10.2; ADR 0017 (khung chứng từ), ADR 0022 (luồng duyệt), ADR 0033 (bộ hạch toán), ADR 0046 (phiếu kho); bản yêu cầu GĐ 3 Q-5, Q-8, Q-16, L-1 đến L-8

## Bối cảnh

Lệnh sản xuất lấy NVL ra, trả NVL thừa về, nhập sản phẩm và nhập phế liệu. Tồn chỉ đổi qua phiếu kho (nguyên tắc 3), và phiếu kho hỏi chứng từ nguồn qua cổng `StockMoveSource`. Hiện mỗi loại chứng từ nguồn chỉ được **một** bean, ứng với một loại phiếu.

Đặc tả đòi "xuất vượt phải duyệt" nhưng không nói ai duyệt và bằng chứng từ nào. Mục 7 trừ phế liệu thu hồi khỏi giá thành, nhưng ma trận hạch toán ở mục 6 không có sự kiện nào cho phế liệu hay NVL trả kho.

Người dùng chốt theo đề xuất ngày 2026-12-23.

## Quyết định

1. **Lệnh sản xuất** `mfg.production_order` là chứng từ (`PRODUCTION_ORDER`, số `LSX-…`, `R10`, `FULL`), dừng ở `APPROVED` như đơn mua, đơn bán. Duyệt là phát hành. Lúc lập, lệnh chép định mức và công đoạn từ phiên bản BOM, routing hiệu lực; BOM đổi sau đó không đổi lệnh. Đóng lệnh bằng `close`.
2. **Bốn loại phiếu kho lập từ lệnh.** `MoveType` thêm `MATERIAL_RETURN` và `PRODUCTION_SCRAP` (đều là phiếu nhập) cạnh `PRODUCTION_ISSUE`, `PRODUCTION_RECEIPT` đã có. Khóa của cổng `StockMoveSource` đổi từ loại nguồn sang **cặp (loại nguồn, loại phiếu)**; hai bean cùng cặp thì lõi không khởi động.
3. **Xuất vượt định mức đi luồng riêng trên chính phiếu xuất.**
   - Cổng thêm hàm hỏi nguồn "phiếu này có vượt định mức không". Kho hỏi lúc trình và lưu câu trả lời trên phiếu.
   - Phiếu vượt dùng loại luồng `STOCK_ISSUE_OVER_NORM` và bắt buộc có luồng cấu hình, như đơn bán ngoại lệ. Luồng mẫu: Giám đốc rồi Thủ kho.
   - Phiếu đi luồng thường mà tới lúc duyệt mới thành vượt (phiếu khác vừa xuất trước) thì bị từ chối, phải trình lại.
4. **Duyệt lệnh thì giữ NVL** qua `InventoryApi.reserve`, có bao nhiêu giữ bấy nhiêu. Xuất NVL nhả phần giữ tương ứng, đóng lệnh nhả hết.
5. **Sự kiện hạch toán.** `manufacturing` phát, quy tắc mặc định theo nhóm hạch toán của mặt hàng:

   | Mã | Khi nào | Nợ | Có |
   |---|---|---|---|
   | MFG-ISS | Xuất NVL; đảo phiếu trả NVL | 621 | tài khoản nhóm hàng |
   | MFG-RET | Trả NVL thừa; đảo phiếu xuất NVL | tài khoản nhóm hàng | 621 |
   | MFG-RCV | Nhập sản phẩm theo giá tạm tính | 155 hoặc 154 | 154 (theo lệnh) |
   | MFG-RCV-REV | Đảo phiếu nhập sản phẩm | 154 (theo lệnh) | 155 hoặc 154 |
   | MFG-SCR | Nhập phế liệu thu hồi | tài khoản nhóm hàng | 154 (theo lệnh) |
   | MFG-SCR-REV | Đảo phiếu nhập phế liệu | 154 (theo lệnh) | tài khoản nhóm hàng |

6. **Giá của phiếu nhập từ lệnh.** NVL trả kho theo giá xuất bình quân của chính dòng định mức đó. Phế liệu theo giá ước tính, lấy sẵn từ BOM, người lập sửa được.

Phương án đã loại:

- **Chứng từ xin vượt định mức riêng.** Thêm một chứng từ cho cùng một việc, và vẫn phải nối nó với phiếu xuất.
- **Xuất NVL vào kho dở dang tại xưởng rồi mới tính vào lệnh.** Đúng hơn về hiện vật nhưng tăng gấp đôi số phiếu. Doanh nghiệp vẫn chuyển kho sang kho xưởng được nếu muốn; 621 chỉ ghi khi xuất cho lệnh.

## Hệ quả

- `inventory` vẫn không biết `manufacturing`. `purchasing`, `sales` chỉ đổi cách đăng ký cổng.
- `manufacturing` phụ thuộc `platform`, `masterdata`, `inventory` (và `sales`, `purchasing`, `hr`: ADR 0053, 0054).
- Đặc tả mục 6 sửa theo bảng trên (md và docx).
- Sáu loại sự kiện mới: bản phát hành phải dừng core-worker cũ trước (`STOP_WORKERS_FIRST=1`). Tenant đã có thêm tay quyền, luồng và quy tắc.
- Giám đốc cần quyền duyệt phiếu kho để đứng trong luồng mẫu.
- **[CM]** Cần đối chiếu: giá trị phế liệu ghi giảm 154; giá NVL trả kho.
- Xem lại khi: cần cụm trung gian không nhập kho, hoặc thuê gia công ngoài.
