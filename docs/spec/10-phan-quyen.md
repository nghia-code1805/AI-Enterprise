# 10. Phân quyền và kiểm soát nội bộ

Quyền được cấp theo vai trò cộng phạm vi dữ liệu; mọi chứng từ ảnh hưởng tiền, hàng, sổ sách phải do người khác người lập duyệt, theo hạn mức mỗi doanh nghiệp tự cấu hình. Phần này là công cụ để khách hàng thực hiện quy chế quản trị nội bộ mà Thông tư 99 yêu cầu doanh nghiệp tự xây dựng: phân định rõ quyền, nghĩa vụ, trách nhiệm của từng bộ phận, cá nhân trong việc tạo lập, thực hiện, quản lý và kiểm soát giao dịch.

## 10.1 Mô hình phân quyền

- Quyền = chức năng × hành động (xem, tạo, sửa, duyệt, hủy, xuất file), ví dụ `sales.order:approve`.
- Vai trò = tập quyền; một người có thể có nhiều vai trò.
- Phạm vi dữ liệu gắn với từng lần giao vai trò: pháp nhân, chi nhánh, kho, phân xưởng. Thủ kho A chỉ thấy và lập phiếu cho kho A. Riêng quyền quản trị (người dùng, vai trò, luồng duyệt, cài đặt chung) chỉ có tác dụng khi giao ở toàn doanh nghiệp.
- Quyền nhạy cảm tách riêng: xem lương, xem giá vốn và giá mua, sửa tài khoản ngân hàng của nhà cung cấp, mở lại kỳ đã khóa. Tham số pháp lý dùng chung mọi doanh nghiệp nên doanh nghiệp chỉ được xem; bên vận hành là bên duy nhất thêm dòng mới.
- Bảng dữ liệu: `plt.permission, plt.role, plt.role_permission, plt.user_role(user_id, role_id, org_unit_id)`; kiểm tra quyền ở tầng service bằng `@PreAuthorize`, phạm vi dữ liệu lọc trong truy vấn cùng lúc với `tenant_id`.

## 10.2 Vai trò mẫu

| Vai trò | Được làm | Không được làm |
|---|---|---|
| Quản trị doanh nghiệp | Tạo người dùng, giao vai trò, cấu hình luồng duyệt | Duyệt chứng từ nghiệp vụ |
| Nhân viên bán hàng | Báo giá, đơn bán | Xem giá vốn; duyệt đơn vượt hạn mức |
| Trưởng phòng kinh doanh | Duyệt đơn bán, chiết khấu trong hạn mức | Sửa hóa đơn đã phát hành |
| Nhân viên mua hàng | Đề nghị mua, đơn mua | Xác nhận nhập kho; duyệt thanh toán |
| Thủ kho | Phiếu nhập, xuất, chuyển, kiểm kê ở kho được giao | Sửa đơn giá; sửa tồn không qua phiếu |
| Quản đốc, kế hoạch | Lệnh sản xuất, báo công đoạn, yêu cầu cấp NVL | Xuất kho trực tiếp |
| Nhân viên chất lượng | Tiêu chuẩn kiểm tra, phiếu kiểm tra, lập phiếu xử lý lỗi (NCR) | Xác nhận nhập kho; duyệt cách xử lý hàng lỗi |
| Nhân viên bảo trì | Thiết bị, chỉ số giờ máy, kế hoạch và phiếu bảo trì | Xuất kho phụ tùng |
| Trạm máy | Nhận diện công nhân bằng thẻ và PIN, ghi việc ở trạm xưởng | Lập hoặc duyệt phiếu báo công đoạn |
| Nhân sự | Hồ sơ, chấm công, tính lương | Duyệt chi lương |
| Trưởng phòng nhân sự | Duyệt hợp đồng, bảng công, nghỉ phép, tạm ứng, bảng lương (cấp một) | Lập bảng lương; duyệt chi lương |
| Kế toán viên | Phiếu kế toán, đối chiếu, xử lý sự kiện hạch toán lỗi | Khóa hoặc mở kỳ |
| Kế toán trưởng | Duyệt bút toán thủ công, khóa và mở kỳ, ký báo cáo tài chính | Tự lập rồi tự duyệt cùng một chứng từ |
| Thủ quỹ | Phiếu thu, phiếu chi tiền mặt đã duyệt | Lập đề nghị thanh toán |
| Giám đốc | Duyệt ở hạn mức cao nhất, xem toàn bộ báo cáo | — |

## 10.3 Tách nhiệm: các cặp việc một người không được làm cả hai

- Lập chứng từ và duyệt chính chứng từ đó (hệ thống chặn cứng).
- Sửa tài khoản ngân hàng của nhà cung cấp và duyệt thanh toán cho nhà cung cấp đó; thanh toán trong 7 ngày sau khi đổi tài khoản phải duyệt thêm một cấp.
- Sửa tài khoản ngân hàng của khách hàng và duyệt chi; trả lại tiền trong 7 ngày sau khi đổi tài khoản phải duyệt thêm một cấp.
- Lập đơn mua và xác nhận nhập kho của chính đơn đó.
- Duyệt phiếu kho và lập chứng từ giảm công nợ nhà cung cấp.
- Giữ kho (số lượng) và ghi sổ kế toán (giá trị).
- Tính lương và duyệt chi lương.
- Giữ quỹ tiền mặt và lập đề nghị chi.
- Sửa tài khoản nhận lương của nhân viên và duyệt chi.
- Quản lý máy chấm công và lập hoặc duyệt bảng công.
- Dùng tài khoản trạm xưởng và lập hoặc duyệt phiếu báo công đoạn.
- Cấp PIN của công nhân và lập hoặc duyệt phiếu báo công đoạn.

Khi giao vai trò tạo ra một cặp xung đột, hệ thống cảnh báo và yêu cầu Giám đốc xác nhận; doanh nghiệp nhỏ ít người có thể chấp nhận ngoại lệ nhưng ngoại lệ được ghi lại để kiểm toán.

## 10.4 Phê duyệt theo hạn mức (cấu hình mặc định, mỗi doanh nghiệp tự sửa)

| Chứng từ | Điều kiện | Người duyệt |
|---|---|---|
| Đơn bán | Vượt hạn mức công nợ, hoặc chiết khấu vượt mức cho phép | Trưởng phòng kinh doanh, rồi Giám đốc |
| Đơn mua | Theo giá trị: dưới ngưỡng 1 / từ ngưỡng 1 trở lên | Trưởng phòng mua / Giám đốc |
| Đề nghị thanh toán | Mọi trường hợp | Kế toán trưởng, rồi Giám đốc nếu vượt ngưỡng |
| Bút toán thủ công | Mọi trường hợp | Kế toán trưởng |
| Điều chỉnh tồn sau kiểm kê (INV-ADJ) | Mọi trường hợp | Kế toán trưởng và Giám đốc |
| Bảng lương | Mỗi kỳ lương | Trưởng phòng nhân sự, rồi Giám đốc |
| Mở lại kỳ đã khóa | Bắt buộc ghi lý do | Kế toán trưởng |

Luồng duyệt lưu ở `plt.approval_flow` (loại chứng từ, khoảng giá trị `[từ, đến)`, độ ưu tiên) và `plt.approval_flow_level` (cấp duyệt và vai trò của từng cấp). Mỗi lần trình, trả về, duyệt và sửa chứng từ ghi một dòng chỉ thêm vào `plt.document_event` (người, thời điểm, hành động, cấp duyệt và ý kiến). Từ chối là trả chứng từ về nháp. Ngưỡng tiền là tham số của từng doanh nghiệp, không viết cứng.

## 10.5 Kiểm soát kỹ thuật đi kèm

- Nhật ký thay đổi cho dữ liệu chủ, chứng từ và quyền: ai, lúc nào, từ đâu, giá trị cũ và mới; không ai, kể cả quản trị, xóa được nhật ký.
- Đăng nhập hai lớp bắt buộc cho vai trò duyệt tiền, khóa kỳ và quản trị; thực hiện bằng MFA của Keycloak.
- Xác thực và phân quyền tách nhau: Keycloak xác nhận người dùng là ai, thuộc tenant nào (claim `tenant_id`) và khóa tài khoản khi đoán sai mật khẩu nhiều lần; vai trò, quyền và phạm vi dữ liệu (10.1) nằm ở lõi, không khai trong Keycloak.
- Hiệu lực khi khóa tài khoản hay đổi quyền: lõi tin access token tới khi hết hạn (sống 300 giây, cộng 30 giây lệch đồng hồ cho phép), nên vô hiệu hóa người dùng hoặc đổi tenant của họ ở Keycloak có hiệu lực chậm nhất sau 330 giây; đổi quyền ở lõi có hiệu lực trong 60 giây (thời gian giữ quyền đã nạp). Thu hồi tức thì (lộ token) cần cơ chế riêng, chưa có.
- Báo cáo rà soát quyền hằng quý: ai đang có quyền gì, quyền nào không dùng 90 ngày, người đã nghỉ việc còn tài khoản không.
- Cảnh báo bất thường: đổi tài khoản ngân hàng nhà cung cấp ngay trước kỳ thanh toán, chứng từ ghi lùi ngày vào kỳ sắp khóa.
