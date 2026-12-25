# ADR 0065: Xếp lịch xưởng bằng quy tắc, lịch không đổi lệnh sản xuất

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-26
- **Liên quan:** [mục 4.3](../spec/04-quy-trinh.md), [5](../spec/05-phan-he.md), [13](../spec/13-lo-trinh.md); ADR 0047 (đảo phụ thuộc), 0053 (MRP theo yêu cầu), 0063 (bảo trì), 0064 (việc theo lịch); bản yêu cầu GĐ 5 Q-7, Q-21, Q-22, LX-1 đến LX-4

## Bối cảnh

MRP lùi ngày theo thời gian chờ và không biết xưởng có bao nhiêu máy (ADR 0053). Mười lệnh cùng cần một máy trong một tuần thì MRP vẫn cho là kịp.

Xếp lịch xưởng có hai trường phái: quy tắc đơn giản, hoặc thư viện tìm phương án tối ưu. Người dùng đã chốt dùng quy tắc (Q-21) và lịch không tự đổi lệnh (Q-22) ngày 2026-12-25. ADR này ghi cách làm.

Lịch cần ba thứ nằm ở ba module: ca và ngày lễ ở `hr`, lệnh và công đoạn ở `manufacturing`, máy và phiếu bảo trì ở `maintenance`.

## Quyết định

1. **Xếp lần lượt từng lệnh theo độ gấp.** Mỗi công đoạn vào chỗ làm nào xong sớm nhất. Không có bước thử lại hay hoán đổi để tìm phương án tốt hơn. Người lập lịch can thiệp bằng thứ tự ưu tiên và ghim giờ, rồi xếp lại.
2. **Chính xác tới phút, theo từng chỗ làm**, không chỉ cộng giờ theo ngày. Lịch trả lời được "sáng mai máy này làm gì".
3. **Lịch là kết quả tính, không phải chứng từ.** Mỗi lần chạy thay lịch cũ. Lịch không sửa lệnh, không giữ vật tư, không chặn ai báo công đoạn khác với lịch.
4. **Chạy theo yêu cầu ở core-worker qua outbox**, cùng khuôn với MRP. Mỗi doanh nghiệp một lần chạy đang mở.
5. **Năng lực thuộc `manufacturing`, ca và ngày lễ vẫn thuộc `hr`.** `HrApi` thêm hai hàm đọc; `hr` không biết trung tâm công việc nào dùng ca của mình.
6. **Thời gian máy không dùng được đi qua cổng do `manufacturing` khai và `maintenance` cài**, như ADR 0063 đã định. Không module nào phụ thuộc thêm vào `maintenance`.
7. **Giờ kế hoạch của ngày đã qua được chốt lại mỗi đêm.** OEE của tháng trước không đổi khi tháng này xưởng thêm máy hay đổi ca.

Phương án đã loại:

- **Thư viện tối ưu.** Kết quả khó giải thích cho quản đốc, đổi một lệnh có thể xáo cả lịch, và chưa có số liệu thật để biết có đáng không.
- **Chỉ so tổng giờ theo ngày.** Dễ hơn, nhưng không cho biết thứ tự việc, nên trạm xưởng ở lát 7 không dùng được.
- **Lịch tự dời ngày của lệnh.** Người lập mất quyền quyết, và MRP lần sau lại tính theo ngày đã bị dời.
- **Tính giờ kế hoạch của quá khứ từ cấu hình hiện tại.** Đơn giản hơn nhưng số OEE cũ đổi theo mỗi lần sửa cấu hình.

## Hệ quả

- Lịch hợp lệ nhưng không chắc là tốt nhất. Hai lệnh cùng hạn có thể xếp cách khác thì cả hai cùng kịp mà hệ thống không tự tìm ra.
- Chất lượng của lịch phụ thuộc giờ chuẩn trên quy trình. Giờ chuẩn sai thì lịch sai.
- Lịch cũ dần từ lúc tính. Màn hình luôn ghi giờ tính; ai cần số mới thì chạy lại.
- Worker xử lý sự kiện lần lượt nên lần xếp lịch dài làm chậm việc hạch toán, như MRP. Phải đo ở lát 6b.
- Có loại sự kiện mới: dừng core-worker cũ trước khi triển khai.
- Xem lại khi: số liệu thật cho thấy lịch theo quy tắc kém hẳn lịch người xếp, hoặc một lần chạy quá 30 giây.
