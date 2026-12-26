# ADR 0059: Chi lương, nộp bảo hiểm và thuế dùng phiếu chi có thêm loại; `hr` giữ số phải trả

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-24
- **Liên quan:** [mục 4.4 bước 5](../spec/04-quy-trinh.md), [6](../spec/06-hach-toan.md) (FIN-SAL), [10.3](../spec/10-phan-quyen.md); ADR 0035, 0036 (quỹ, phiếu chi), ADR 0037 (sao kê), ADR 0056 (lương không ra ngoài `hr`); bản yêu cầu GĐ 4 Q-21, Q-22

## Bối cảnh

Phiếu chi `fin.payment` bắt buộc có nhà cung cấp và phát FIN-PAY (Nợ 331). FIN-SAL cần Nợ 334, 338, 3335 và một lần chi cho nhiều người. Danh sách người và số tiền là dữ liệu lương, người lập phiếu chi ở phòng kế toán không nhất thiết được xem.

Người dùng chốt theo đề xuất ngày 2026-12-24.

## Quyết định

1. **Phiếu chi có thêm loại (`kind`), không đổi sau khi lập:** `SUPPLIER` (như cũ), `SALARY`, `SALARY_ADVANCE`, `INSURANCE`, `INCOME_TAX`. Dùng lại quỹ, luồng duyệt, đăng nhập hai lớp, số `PC-…`, đối chiếu sao kê. Bốn loại mới không có nhà cung cấp và phát `fin.SalaryPaid` (FIN-SAL).
2. **`hr` giữ số phải trả, `finance` chỉ chi.** `finance` phụ thuộc gói gốc `hr`. Mọi kiểm tra "không chi quá, không chi hai lần" nằm ở `hr`, dưới khóa, trong transaction duyệt phiếu chi.
3. **Chi lương theo đợt `hr.salary_payout`:** nhân sự lập từ bảng lương đã ghi sổ, chọn chuyển khoản hoặc tiền mặt; mỗi dòng một người, số thực nhận, bản chụp tài khoản nhận. Mỗi người trên một bảng lương chỉ nằm trong một đợt còn hiệu lực. Phiếu chi trỏ tới một đợt; `finance` chỉ thấy tổng tiền và số người. Danh sách chi tiết xuất Excel từ `hr`, cần quyền xem lương.
4. **Tài khoản nhận kiểm lại** lúc trình và mỗi lần duyệt phiếu chi: khác bản chụp thì bị từ chối. Không thêm cấp duyệt khi tài khoản mới đổi; phiếu chi hiện số tài khoản đổi trong 7 ngày cho người duyệt.
5. **Tạm ứng lương `hr.salary_advance`** là chứng từ có duyệt (`TUL-…`), chi bằng phiếu chi loại `SALARY_ADVANCE` (Nợ 334). Bảng lương tự trừ các khoản đã chi.
6. **Nộp bảo hiểm và thuế** theo pháp nhân và tháng lương: phiếu chi nêu số nộp từng loại, không vượt số còn phải nộp của các bảng lương đã ghi sổ.
7. **Ngày chi phải nằm trong tháng trả dự kiến của bảng lương** (ADR 0058, quyết định 5). Chỉ lần chi đầu tiên bị chặn: khi đã chi một phần thì thuế đã tính theo tháng đó, các đợt sau được chi muộn kèm lý do. Phần nới này khác điểm Q-14, người dùng duyệt ngày 2026-12-24 ở `TK-19` của [bản thiết kế](../phases/gd4/thiet-ke.md).
8. **Cặp tách nhiệm mới:** sửa tài khoản nhận lương đối với duyệt phiếu chi.

Phương án đã loại:

- **Chứng từ chi lương riêng.** Chép lại quỹ, duyệt, sao kê và mọi luật an toàn của phiếu chi.
- **`finance` giữ danh sách từng người.** Lương ra khỏi `hr`.
- **Thêm một cấp duyệt khi có tài khoản mới đổi** như nhà cung cấp. Tháng nào cũng có người mới nên cấp thêm thành thường lệ và mất tác dụng.

## Hệ quả

- `finance` phụ thuộc `hr`; `hr` không biết `finance`. Không có vòng.
- Các chỗ đang giả định phiếu chi luôn có nhà cung cấp phải sửa: ràng buộc bảng, API, sao kê, kiểm nhà cung cấp đang dùng.
- Ngân hàng trả lại tiền của một người (sai tài khoản): nhân sự đánh dấu dòng "bị trả lại" kèm lý do để lập đợt mới; kế toán ghi Nợ 112 / Có 334 bằng phiếu kế toán. Hệ thống chưa tự làm bút toán này.
- Lương, bảo hiểm, thuế còn nợ từ trước ngày chuyển đổi trả bằng phiếu kế toán, vì không có bảng lương nào ở MEP để đối chiếu.
- FIN-SAL là loại sự kiện mới nên bản phát hành dừng core-worker cũ trước.
- Xem lại khi: kết nối ngân hàng ở GĐ 5.

## Cập nhật 2026-12-26

[ADR 0067](0067-dao-chung-tu-hach-toan-theo-su-kien.md) thay cách làm ở mục "Hệ quả": tiền ngân hàng trả lại nay có phiếu thu hoàn lương (FIN-SAL-RET), không cần phiếu kế toán ghi tay. Phiếu chi lương, tạm ứng, bảo hiểm, thuế đảo được; tạm ứng đã duyệt mà chưa chi thì hủy được.
