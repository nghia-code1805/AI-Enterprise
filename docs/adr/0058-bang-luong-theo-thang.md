# ADR 0058: Bảng lương là một chứng từ mỗi pháp nhân mỗi tháng, tính ở worker, chốt tháng đối với phiếu báo công đoạn

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-24
- **Liên quan:** [mục 4.4](../spec/04-quy-trinh.md), [6](../spec/06-hach-toan.md) (HR-PAY, HR-INS), [7](../spec/07-gia-thanh.md), [8](../spec/08-nhan-su-luong.md), [9.1](../spec/09-kien-truc.md); ADR 0033 (bộ hạch toán), ADR 0047 (đảo phụ thuộc), ADR 0052 (giá thành), ADR 0053 (chạy theo yêu cầu), ADR 0054; bản yêu cầu GĐ 4 Q-11, Q-12, Q-14, Q-16 đến Q-19

## Bối cảnh

Đặc tả có bảng `pay_period`, `payslip`, `payslip_line` và nói tính lương chạy ở core-worker theo lô, nhưng không nói một bảng lương gồm những ai, sửa thế nào khi đã ghi sổ, hay phối hợp ra sao với giá thành.

Hai ràng buộc từ các giai đoạn trước:

- Giá thành lấy 622 từ sổ cái và chốt ngày của kho, xưởng (ADR 0052). Lương vào sổ sau khi chốt thì 622 còn số dư và không khóa kỳ được.
- `hr` không được phụ thuộc `manufacturing` (ADR 0054), nhưng lương sản phẩm nằm ở phiếu báo công đoạn.

Người dùng chốt theo đề xuất ngày 2026-12-24.

## Quyết định

1. **Một bảng lương `hr.payroll` mỗi pháp nhân mỗi tháng** (`PAYROLL`, số `BL-…`, `R10`, `FULL`), thay bảng `pay_period` của đặc tả. Mỗi tháng một bảng còn hiệu lực. Bắt buộc có luồng duyệt đã cấu hình; luồng mẫu: Trưởng phòng nhân sự rồi Giám đốc.
2. **Tính theo yêu cầu, ở worker,** qua một sự kiện outbox như MRP. Bản nháp tính lại bao nhiêu lần cũng được. Vấn đề của từng người (thiếu bảng công, thực nhận âm…) ghi vào kết quả; còn lỗi thì không trình được.
3. **Dấu vết số liệu nguồn.** Mỗi lần tính lưu một mã băm của mọi đầu vào. Lúc trình và mỗi lần duyệt, hệ thống đọc lại đầu vào và so mã băm; khác thì `409`, phải tính lại.
4. **Phiếu lương giữ bản chụp** tham số, công thức, hợp đồng, công và tiền khoán đã dùng.
5. **Bảo hiểm theo tháng lương, thuế theo tháng của ngày trả dự kiến** ghi trên bảng lương.
6. **Duyệt đủ cấp thì phát hai sự kiện:** HR-PAY (thu nhập) và HR-INS (bảo hiểm phần doanh nghiệp và mọi khoản khấu trừ). Bảng lương chỉ sang `POSTED` khi cả hai đã ghi sổ. Bút toán ghi ngày cuối tháng lương.
7. **622 theo lệnh chỉ với lương sản phẩm,** theo đúng lệnh và phân xưởng của phiếu báo. Mọi khoản khác của công nhân trực tiếp ghi 622 theo đơn vị, giá thành chia theo tiêu thức như ADR 0052. Bảng lương không tự chia chi phí.
8. **`hr` khai cổng `PieceworkSource`, `manufacturing` cài:** trả tiền khoán theo nhân viên, lệnh, phân xưởng trong một tháng.
9. **Bảng lương đã duyệt chốt tháng đối với phiếu báo công đoạn:** không ghi thêm hay đảo phiếu của tháng đó cho người thuộc bảng lương. `manufacturing` hỏi thẳng `HrApi`, vì đã phụ thuộc `hr`. Hai bên xếp hàng bằng một khóa advisory theo tháng.
10. **`accounting` phụ thuộc gói gốc `hr`, chỉ để đọc số tổng:** tháng còn bảng lương chưa ghi sổ thì không chạy giá thành và không khóa kỳ; tháng chưa có bảng lương nào thì chỉ cảnh báo.
11. **Sửa bảng lương đã ghi sổ:** chưa chi đồng nào và tháng chưa chốt giá thành thì đảo cả bảng rồi lập lại (HR-PAY-REV, HR-INS-REV); đã chi thì đưa phần lệch vào tháng sau thành khoản truy lĩnh hoặc truy thu.

Phương án đã loại:

- **Mỗi đơn vị một bảng lương.** Một người chuyển bộ phận giữa tháng bị tính thuế và trần bảo hiểm hai lần.
- **Bảng lương tự chia hết 622 cho các lệnh.** Hai nơi cùng biết chia chi phí thì sẽ lệch.
- **Đẩy phiếu báo về muộn sang bảng lương tháng sau.** Tiền khoán của lương và của giá thành thành hai con số khác nhau, trái cổng của GĐ 4.
- **Tính lương trong request** như giá thành. Trái mục 9.1, và số người lớn hơn số lệnh.

## Hệ quả

- Thứ tự cuối tháng: phiếu báo công đoạn và bảng công → bảng lương → giá thành → kết chuyển → khóa kỳ. Bảng lương về muộn thì cả chuỗi chờ.
- Cổng `DocumentPostingTarget` được gọi hai lần cho một bảng lương; bean của `hr` đếm đủ rồi mới chuyển trạng thái.
- Doanh nghiệp không dùng phân hệ lương vẫn ghi 622 bằng phiếu kế toán như GĐ 3.
- Người dùng muốn sửa phiếu báo sau khi duyệt lương phải đảo bảng lương trước.
- Tính lương dài làm chậm việc hạch toán của mọi tenant trên cùng worker, như MRP; phải đo khi làm.
- **[CM]** Cần đối chiếu: tháng tính thuế theo ngày trả; bảo hiểm phần doanh nghiệp của công nhân trực tiếp chia theo tiêu thức nhân công.
- Xem lại khi: doanh nghiệp trả lương nhiều kỳ trong một tháng, hoặc bảng lương quá vài nghìn người.
