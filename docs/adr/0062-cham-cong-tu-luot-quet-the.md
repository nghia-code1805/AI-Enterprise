# ADR 0062: Chấm công từ lượt quẹt thẻ chỉ điền bảng công nháp

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-25
- **Liên quan:** [mục 4.4](../spec/04-quy-trinh.md), [8](../spec/08-nhan-su-luong.md), [10.3](../spec/10-phan-quyen.md); ADR 0016 (hàm đa tenant), 0030 (nhập danh mục), 0049 (cổng tích hợp), 0056 (dữ liệu cá nhân); bản yêu cầu GĐ 5 Q-12, Q-13, Q-14, CG-1 đến CG-5

## Bối cảnh

Bảng công của GĐ 4 ghi mỗi người mỗi ngày một dòng, do người lập gõ hoặc nạp Excel. Xưởng có máy chấm công thì số giờ đã nằm ở máy, gõ lại vừa lâu vừa dễ sửa.

Lượt quẹt không phải là công. Người ta quên quẹt, quẹt hai lần, về muộn mà không làm thêm. Lấy thẳng lượt quẹt ra tiền thì sai cho cả hai phía.

Đa số máy nhận vân tay hoặc khuôn mặt. Luật Bảo vệ dữ liệu cá nhân (91/2025/QH15, hiệu lực 01/01/2026) buộc bên thu thập dữ liệu sinh trắc phải bảo vệ thiết bị lưu, hạn chế truy cập và theo dõi xâm phạm (Điều 31). Luật cũng buộc người lao động phải biết rõ biện pháp kỹ thuật dùng để quản lý họ, và dữ liệu phải xóa khi chấm dứt hợp đồng, trừ khi có thỏa thuận hoặc luật khác (Điều 25). Nội dung hai điều đọc từ [đề cương giới thiệu luật của Sở Tư pháp Tuyên Quang](https://khodulieu.sohoa.tuyenquang.gov.vn/congthongtin/media/a3a0a543e41f76745db2acd0fd744175.pdf), chưa đọc văn bản gốc và Nghị định 356/2025/NĐ-CP. **[CM]**

Người dùng đã chốt Q-12, Q-13, Q-14 ngày 2026-12-25.

## Quyết định

1. **Lượt quẹt là dữ liệu gốc, chỉ thêm**: máy, mã thẻ, giờ. Nạp lại không sinh dòng trùng. Lượt sai thì đánh dấu loại kèm lý do, không xóa.
2. **Hệ thống chỉ điền bảng công nháp.** Bảng công vẫn là chứng từ do người trình, người khác duyệt như GĐ 4. Lương chỉ đọc bảng công đã duyệt.
3. **Sửa ở lượt quẹt, không sửa ở kết quả.** Quên quẹt thì bổ sung một lượt có lý do rồi tính lại. Nhờ vậy tính lại bao nhiêu lần cũng ra cùng số, và người duyệt thấy lượt nào do người nhập tay.
4. **Không chắc thì để trống.** Thiếu lượt vào hoặc ra thì không điền dòng của ngày đó, và báo cho người lập.
5. **Ở lại quá ca không tự thành giờ làm thêm.** Hệ thống nêu số giờ; người lập xác nhận từng ngày. Đi làm ngày nghỉ, ngày lễ cũng vậy.
6. **Ca của một ngày lấy từ phân ca, không có thì ca mặc định.** Không đoán ca theo giờ quẹt.
7. **Chỉ nhận mã thẻ và giờ.** Trường lạ làm cả yêu cầu bị từ chối. Không có cột nào chứa được mẫu vân tay hay ảnh.
8. **Máy đẩy qua gateway bằng khóa riêng của từng máy.** Khóa do lõi sinh, chỉ hiện một lần, lưu dạng mã băm. Gateway chuyển tiếp ngay và không lưu lượt quẹt; lõi chưa ghi xong thì máy nhận lỗi và gửi lại. Hàm `SECURITY DEFINER` tra doanh nghiệp theo mã băm của khóa.
9. **Người cấp khóa máy khác người lập bảng công.** Ai cầm khóa thì gửi được lượt quẹt mang tên máy.
10. **Lượt quẹt xóa sau 24 tháng.** Bảng công đã duyệt giữ đủ số giờ để tính lương và lưu theo hạn riêng của nó.

Phương án đã loại:

- **Tính thẳng ra bảng công đã duyệt.** Mất bước người kiểm; lỗi của máy thành tiền lương.
- **Đoán ca theo lượt quẹt gần nhất.** Người đi muộn một ca sẽ bị hiểu là đến sớm ca sau, và sai mà không ai biết.
- **Gateway giữ hàng đợi lượt quẹt.** Thêm một kho dữ liệu cá nhân. Máy chấm công đã tự lưu và gửi lại.
- **Dùng chiều vào hoặc ra do máy gửi.** Nhiều máy bắt người dùng bấm phím chọn chiều nên hay sai. Lượt đầu và lượt cuối của ngày đáng tin hơn.

## Hệ quả

- Ra ngoài giữa ca rồi quay lại không bị trừ giờ: hệ thống chỉ xét lượt đầu và lượt cuối.
- Doanh nghiệp làm ca xoay phải nhập phân ca. Không nhập thì mọi người bị tính theo ca mặc định và báo sai ca.
- Máy của hãng thường không gửi được khóa riêng: cần một bộ chuyển tại xưởng hoặc bộ đọc riêng của hãng. Làm khi có máy thật.
- Xóa sau 24 tháng cần một việc chạy theo lịch của `hr`, đợi cổng việc theo lịch (ADR 0064, lát 4).
- Doanh nghiệp vẫn phải tự thông báo cho người lao động về việc chấm công bằng máy, và tự lo phần sinh trắc nằm trong máy.
- Xem lại khi: nối máy của một hãng cụ thể, hoặc cần trừ giờ ra ngoài giữa ca.
