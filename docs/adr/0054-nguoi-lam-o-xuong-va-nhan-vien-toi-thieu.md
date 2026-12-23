# ADR 0054: Công nhân xưởng không đăng nhập; `hr.employee` tối thiểu làm từ GĐ 3

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-23
- **Liên quan:** mục 3, 4.3 bước 5, 4.4 bước 3, 8, 10.2; ADR 0024 (tài khoản người dùng), ADR 0047 (đảo phụ thuộc); bản yêu cầu GĐ 3 Q-1, Q-2, Q-17; điểm chưa chốt "Công nhân xưởng (MES)" của `.claude/CLAUDE.md`

## Bối cảnh

Phiếu báo công đoạn phải ghi đúng người làm, vì GĐ 4 tính lương khoán từ đó. Tạo tài khoản Keycloak cho từng công nhân thì hàng đợi yêu cầu của `mep-ops` không kham nổi (ADR 0024 giả định vài chục người dùng mỗi tenant). Danh sách nhân viên lại thuộc `hr`, tức GĐ 4.

Lương khoán cần `hr` đọc sản lượng của `manufacturing`; phiếu báo công đoạn cần `manufacturing` đọc nhân viên của `hr`. Làm thẳng cả hai chiều là vòng phụ thuộc.

Người dùng chốt theo đề xuất ngày 2026-12-23.

## Quyết định

1. **Công nhân không có tài khoản.** Quản đốc hoặc tổ trưởng lập phiếu báo công đoạn và chọn nhân viên cho từng dòng. Người chịu trách nhiệm về phiếu là người lập và người duyệt.
2. **`hr` làm sớm phần tối thiểu của `hr.employee`:** mã, tên, đơn vị, trạng thái. Không có lương, hợp đồng hay giấy tờ cá nhân. GĐ 4 thêm cột vào chính bảng này.
3. **`manufacturing` phụ thuộc gói gốc `hr`** (tra nhân viên). Ở GĐ 4, `hr` khai cổng lấy sản lượng khoán và `manufacturing` cài, theo mẫu ADR 0047. `hr` không bao giờ phụ thuộc `manufacturing`.
4. **Phiếu báo công đoạn** `mfg.operation_report` (`OPERATION_REPORT`, số `PBCD-…`, `FULL`, `R10`): mỗi phân xưởng, ngày, ca một phiếu, mỗi dòng một công đoạn của một lệnh và một người. Duyệt đủ cấp thì khóa (`POSTED`), sai thì lập phiếu đảo. Dòng chép đơn giá khoán của công đoạn lúc lập, nên đổi routing không đổi tiền khoán đã báo.

Phương án đã loại:

- **Tài khoản trạm máy kèm mã thẻ hoặc PIN.** Hợp với ứng dụng tại xưởng, làm ở GĐ 5. Bảng nhân viên và phiếu báo không phải đổi: chỉ đổi người bấm.
- **Bảng công nhân riêng ở `mfg`.** GĐ 4 phải gộp hai danh sách.
- **`R5` cho phiếu báo.** Mục 12 xếp "báo cáo tiến độ xưởng" vào `R5`, nhưng phiếu này là căn cứ tính lương và giá thành.

## Hệ quả

- Đóng điểm chưa chốt "Công nhân xưởng (MES): tài khoản riêng hay tài khoản trạm".
- Người lập phiếu có thể gán nhầm hoặc gán hộ sản lượng; kiểm soát bằng người duyệt và phiếu đảo, không bằng danh tính của công nhân.
- Tên nhân viên là dữ liệu cá nhân: quyền `hr.employee:read` riêng.
- **[CM]** Cần đối chiếu nhãn lưu trữ `R10` của phiếu báo công đoạn.
- Xem lại khi: làm ứng dụng xưởng ở GĐ 5.
