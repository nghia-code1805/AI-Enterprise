# ADR 0052: Giá thành theo lệnh là chứng từ chạy tháng, chi phí theo lệnh nằm trên sổ cái

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-23
- **Liên quan:** mục 6 (MFG-CLOSE), mục 7, mục 4.5; ADR 0032 (sổ cái), ADR 0038, 0040, 0042 (chứng từ chạy tháng), ADR 0046 (giá xuất kho), ADR 0048 (điều chỉnh giá trị tồn); bản yêu cầu GĐ 3 Q-9 đến Q-15, Q-18

## Bối cảnh

Mục 7 mô tả bảy bước, "mỗi bước là một job chạy lại được", chỉ sinh bút toán ở lần chốt. Từ khi viết đoạn đó, GĐ 1 đã làm khấu hao, phân bổ, thuế, ngoại tệ, kết chuyển theo một khuôn khác: chứng từ chạy tháng do hệ thống tính, người khác duyệt, duyệt đủ cấp thì ghi sổ. Bước 1 (giá xuất NVL) cũng đã xong ngay khi phiếu ghi sổ (ADR 0046).

Sổ cái chưa có chiều "lệnh sản xuất". Bước 5 buộc giá thành sửa giá trị tồn, trong khi quy tắc module 3 cấm `accounting` gọi ngược để sửa dữ liệu nghiệp vụ.

Người dùng chốt theo đề xuất ngày 2026-12-23.

## Quyết định

1. **Sổ cái có thêm chiều `production_order_id`** trên `acc.journal_line`, trên dòng phiếu kế toán và trên dòng quy tắc hạch toán (đường dẫn trường của sự kiện). Chỉ dùng cho 154, 621, 622, 627. Dòng 621 bắt buộc có lệnh. Dở dang của một lệnh chính là số dư 154 của lệnh đó; dòng 154 không có lệnh là bán thành phẩm trong kho.
2. **Một chứng từ giá thành mỗi tháng** `acc.costing_run` (`COSTING_RUN`, số `GT-…`), thay cho bảy job. Hệ thống tính lần lượt các bước trong một lần; bản nháp tính lại bao nhiêu lần cũng được; duyệt đủ cấp thì ghi sổ. Kết quả từng lệnh ở `acc.cost_sheet`. **Lệch cách làm của mục 7, giữ nguyên thứ tự và kết quả.**
3. **622 và 627** lấy tổng từ sổ cái theo đơn vị rồi chia cho các lệnh theo tiêu thức chọn cho từng đơn vị. Dòng ghi đích danh lệnh thì vào thẳng lệnh đó. Tới GĐ 4, bảng lương thay phiếu kế toán làm nguồn của 622, cách chia không đổi.
4. **Dở dang cuối kỳ** mặc định theo NVL trực tiếp (tỷ lệ số sản phẩm dở dang), chọn được sản lượng tương đương. Kế toán sửa được theo kiểm kê, kèm lý do. Lệnh đã đóng thì bằng 0.
5. **Chi phí vượt mức bình thường** do kế toán nhập, kèm lý do, đi thẳng vào 632. Hệ thống không tự suy đoán.
6. **Chênh lệch giá thực tế so với giá tạm** chia theo tồn **cuối tháng tính giá** của mặt hàng trên mọi kho: phần còn tồn vào giá trị tồn, phần đã bán vào 632, phần bán thành phẩm đã dùng vào lệnh cấp trên. Tính từ cấp BOM thấp lên cao. Phần của hàng rời kho sau cuối tháng ghi bằng bút toán thứ hai ở tháng sau.
7. **`accounting` được gọi đúng một nhóm hàm ghi của `inventory`:** điều chỉnh giá trị tồn theo giá thành, trong transaction duyệt chứng từ giá thành. Đây là ngoại lệ duy nhất của quy tắc module 3. `accounting` cũng phụ thuộc gói gốc `manufacturing`, chỉ để đọc.
8. **Chốt giá thành là khóa ngày đối với kho và xưởng.** Tháng đã có chứng từ giá thành ghi sổ thì không ghi sổ thêm phiếu kho hay phiếu báo công đoạn có ngày trong tháng đó hoặc trước đó. `platform.kernel` khai cổng, `accounting` cài; hai bên xếp hàng bằng một khóa advisory.
9. **Khóa kỳ** đòi 621, 622, 627 hết số dư và không còn chứng từ giá thành chưa ghi sổ.

Phương án đã loại:

- **Sổ chi phí riêng của giá thành.** Hai con số cho cùng một khoản dở dang, phải đối chiếu mãi.
- **Phát sự kiện để kho tự sửa giá trị.** Sổ kho và sổ cái lệch nhau trong lúc chờ, và lỗi ở kho không hủy được bút toán đã ghi.
- **Chia chênh lệch theo tồn lúc duyệt** như điều chỉnh giá hóa đơn mua. Giá vốn tháng này lẫn hàng bán tháng sau.
- **Tự loại chi phí vượt mức theo định mức hoặc công suất.** Cần số liệu công suất mà đặc tả không có.

## Hệ quả

- Giá thành dùng lại toàn bộ khuôn chứng từ: duyệt, tách nhiệm, lịch sử, phiếu đảo cần đăng nhập hai lớp, kiểm khóa kỳ.
- Tính trong request của core-api. Quy mô mục 1 là vài trăm lệnh mỗi tháng; nếu lớn hơn nhiều thì chuyển bước tính sang worker, chứng từ không đổi.
- Phải chốt giá thành theo đúng thứ tự tháng, và nhập đủ phiếu của tháng trước khi chốt.
- Doanh nghiệp không sản xuất nhưng có 627 cũng phải lập chứng từ giá thành, đưa số đó vào 632.
- Chênh lệch giá hóa đơn mua của NVL đã xuất cho lệnh vẫn vào 632 như ADR 0048 (Q-14).
- **[CM]** Cần đối chiếu: chi phí vượt mức vào 632 (VAS 02), đánh giá dở dang, bán thành phẩm trên 154, chênh lệch NVL về muộn.
- Xem lại khi: số lệnh mỗi tháng lên hàng nghìn, hoặc cần giá thành theo công đoạn hay theo đơn hàng.
