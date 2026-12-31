# ADR 0061: Lệnh chuyển tiền là danh sách gom phiếu chi đã duyệt, không phải chứng từ

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-25
- **Liên quan:** [mục 4.2, 4.4](../spec/04-quy-trinh.md), [10.3](../spec/10-phan-quyen.md); ADR 0023 (đăng nhập hai lớp), 0036 (phiếu chi), 0037 (sao kê), 0056 và 0059 (dữ liệu lương không ra ngoài `hr`); bản yêu cầu GĐ 5 Q-3, Q-11, NH-3, NH-4

## Bối cảnh

Phiếu chi đã duyệt mới là quyết định trả tiền. Muốn tiền đi, kế toán phải gõ lại từng phiếu trên trang của ngân hàng, dễ sai số tài khoản và dễ trả hai lần. Các ngân hàng nhận tệp Excel chuyển theo lô, mỗi ngân hàng một mẫu.

Tệp chứa đủ số tài khoản và số tiền, với lương là của từng người. Nó cũng là chỗ dễ sửa nhất sau khi phiếu đã duyệt.

Người dùng đã chốt Q-11 ngày 2026-12-25: gom phiếu đã duyệt, không duyệt lại, người xuất khác người duyệt.

## Quyết định

1. **Lệnh chuyển tiền `fin.transfer_order` không phải chứng từ.** Không vòng đời duyệt, không bút toán, không sự kiện. Bút toán vẫn ghi lúc duyệt phiếu chi. Lệnh có mã `LCT-<năm>-<6 chữ số>` để đưa vào nội dung chuyển khoản và để đối chiếu.
2. **Mỗi lệnh cho một quỹ ngân hàng**, gồm nhiều phiếu chi nhà cung cấp, hoặc đúng một phiếu chi lương hay tạm ứng. Phiếu nộp bảo hiểm, thuế không vào lệnh, vì nộp theo kênh riêng.
3. **Một phiếu chi nằm trong tối đa một lệnh còn hiệu lực**, chặn bằng chỉ mục duy nhất. Phiếu đã khớp sao kê không vào lệnh được nữa.
4. **Số tài khoản trong tệp luôn là bản chụp trên phiếu chi đã duyệt**, không bao giờ đọc lại từ danh mục. Danh mục đổi sau khi duyệt thì chỉ cảnh báo.
5. **Người xuất tệp không được là người đã duyệt bất kỳ phiếu nào trong lệnh.** Xét theo lịch sử duyệt của từng phiếu, không có ngoại lệ.
6. **Mỗi lần xuất ghi một dòng chỉ thêm:** ai, lúc nào, mã băm nội dung. Xuất cần quyền `finance.transfer-order:export` (nhạy cảm, đăng nhập hai lớp).
7. **Mở đường cho việc trả lần hai là việc riêng.** Hủy lệnh đã xuất, hoặc đánh dấu một phiếu "ngân hàng chưa trả", cần quyền `finance.transfer-order:cancel` (đăng nhập hai lớp), lý do, và người làm khác người đã xuất.
8. **Danh sách lương không lưu ở `finance`.** Lúc xuất, `finance` hỏi `hr` qua `HrApi`; `hr` tự kiểm quyền xem lương của người gọi. `finance` chỉ giữ tổng tiền và mã băm, không ghi log danh sách.

Phương án đã loại:

- **Lệnh là chứng từ có duyệt.** Duyệt hai lần cùng một khoản tiền; người duyệt lần hai không biết gì hơn.
- **Lưu nguyên tệp đã xuất.** Thêm một kho số tài khoản và lương phải bảo vệ. Mã băm đủ để biết một tệp có đúng là tệp hệ thống xuất ra không.
- **Gửi lệnh thẳng sang ngân hàng.** Cần hợp đồng và tài khoản thử (Q-3). Sai ở đây là mất tiền thật, nên làm cùng ngân hàng cụ thể.

## Hệ quả

- `HrApi` có thêm hàm trả danh sách người nhận. Đây là nơi duy nhất dữ liệu từng người đi qua `finance`, chỉ trong bộ nhớ của lượt xuất.
- Hệ thống không biết tệp có được nạp lên ngân hàng hay chưa, và không chặn được người nạp cùng một tệp hai lần. Sao kê mới cho biết; mã lệnh và số phiếu trong nội dung giúp ngân hàng và kế toán nhận ra.
- Tệp có thể bị sửa sau khi tải về. Người duyệt lệnh trên trang ngân hàng phải so tổng tiền và số dòng với màn hình của MEP.
- Tiền bị trả lại sau khi ngân hàng đã ghi nợ thì không dùng lại phiếu chi cũ: kế toán ghi phiếu kế toán hoàn tiền rồi lập phiếu chi mới.
- Xem lại khi: nối thẳng một ngân hàng, hoặc cần chuyển khoản giữa hai quỹ.

## Cập nhật 2026-12-31 (giao diện C3, phần 1c)

`GET /api/transfer-orders/{id}` trả thêm lý do người đang xem chưa xuất, chưa hủy hoặc chưa ghi "ngân hàng chưa trả" được. Lý do lấy từ đúng các luật ở điểm 5 và 7, nên màn hình và lúc bấm không thể nói khác nhau. Luật không đổi.
