# ADR 0066: Công nhân nhận diện ở trạm bằng thẻ và PIN, trạm chỉ sinh phiếu báo nháp

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-26
- **Liên quan:** [mục 4.3](../spec/04-quy-trinh.md), [8](../spec/08-nhan-su-luong.md), [10.3](../spec/10-phan-quyen.md); ADR 0014 (`Idempotency-Key`), 0023 (đăng nhập hai lớp), 0047 (đảo phụ thuộc), 0054 (công nhân không đăng nhập), 0062 (thẻ chấm công), 0063 (bảo trì), 0065 (lịch xưởng); bản yêu cầu GĐ 5 Q-2, Q-23, XU-1 đến XU-4

## Bối cảnh

Phiếu báo công đoạn do quản đốc gõ lại từ giấy ghi ở xưởng (ADR 0054). Gõ lại vừa chậm vừa sai, và công nhân không có gì chứng minh mình đã làm bao nhiêu.

Người dùng đã chốt ngày 2026-12-25: trạm dùng một tài khoản, công nhân nhận diện bằng mã thẻ và PIN, PIN lưu dạng băm, sai năm lần thì khóa, và PIN chỉ dùng để ghi việc của mình (Q-23). GĐ 5 chỉ làm API, màn hình làm sau (Q-2).

Hai điểm kỹ thuật chi phối cách làm:

- Mọi `POST` của người dùng lưu mã băm SHA-256 của thân yêu cầu trong 24 giờ để chống gửi trùng. PIN sáu số chỉ có một triệu khả năng: ai đọc được bảng đó sẽ dò ra PIN trong chốc lát.
- Cũng `POST` đó chạy trong một transaction bao cả request. Trả lỗi "sai PIN" thì mọi thứ bị hoàn lại, kể cả số lần sai vừa đếm, nên năm lần sai không bao giờ khóa được.

## Quyết định

1. **Trạm là một tài khoản thường, gắn với đúng một trung tâm công việc.** Tài khoản chỉ có quyền của trạm. Lộ mật khẩu trạm thì người lạ chỉ xem được việc của trung tâm đó; muốn ghi vẫn cần thẻ và PIN.
2. **PIN thuộc `hr`, cạnh thẻ và hồ sơ nhân viên.** `manufacturing` hỏi `HrApi` "thẻ và PIN này là ai"; không bao giờ thấy mã băm. PIN băm bằng thuật toán chậm có muối riêng từng người.
3. **PIN do hệ thống sinh, hiện một lần; công nhân phải đổi ở trạm trước khi ghi việc đầu tiên.** Người cấp vì vậy không giữ PIN đang dùng.
4. **Nhận diện bằng `PUT` với id phiên do trạm sinh**, không dùng `POST`. Số lần sai ghi trong transaction riêng nên còn lại dù yêu cầu bị từ chối.
5. **Sai năm lần liên tiếp thì khóa 15 phút rồi tự mở.** Sai thẻ, sai PIN hay đang khóa đều trả cùng một câu.
6. **Mỗi trạm một phiên công nhân.** Người sau nhận diện thì phiên trước đóng; ba phút không bấm thì hết. Id phiên không phải bí mật: chỉ dùng được cùng token của chính trạm đó.
7. **Giờ lấy theo đồng hồ máy chủ.** Trạm không gửi giờ.
8. **Trạm không ghi thẳng vào sổ sách.** Dòng việc ở trạm là dữ liệu gốc. Quản đốc bấm gom thành phiếu báo công đoạn nháp, trình; người khác duyệt như cũ. Tiền khoán và giá thành chỉ đọc phiếu đã duyệt.
9. **Người gom là người lập phiếu.** Hệ thống không tự lập phiếu ban đêm: phiếu không có người lập thì không ai chịu trách nhiệm.
10. **Sửa ở dòng việc, có lý do, giữ số công nhân đã bấm.** Người duyệt xem được phiếu lệch gì so với số ở trạm.
11. **Dừng máy đi qua cổng do `manufacturing` khai và `maintenance` cài**, như cổng máy của ADR 0065.
12. **Tách nhiệm:** tài khoản trạm không lập, không duyệt phiếu báo; người cấp PIN cũng vậy.

Phương án đã loại:

- **Mỗi công nhân một tài khoản.** Đã loại ở ADR 0054.
- **Chỉ quẹt thẻ, không PIN.** Mượn thẻ là ghi được sản lượng của người khác, tức là đổi tiền lương.
- **Trả mã phiên bí mật cho trạm.** Phản hồi của `POST` nằm lại 24 giờ trong bảng chống gửi trùng.
- **Khóa hẳn sau năm lần sai.** Ca đêm không có người cấp lại, và ai cũng khóa được đồng nghiệp. Khóa 15 phút vẫn cần hơn năm năm để thử hết một triệu PIN.
- **Dùng dấu vân tay ở trạm.** Dữ liệu sinh trắc, đã loại ở ADR 0062.
- **Trạm ghi khi mất mạng.** Cần phần mềm cài tại xưởng; đợi có xưởng thật.

## Hệ quả

- Hai người biết PIN của nhau vẫn ghi hộ nhau được. PIN chặn việc mượn thẻ, không chặn thông đồng.
- Trạm mất mạng thì không ghi được; quản đốc bổ sung sau, có lý do.
- Ai đọc được cả database vẫn dò được PIN ngắn dù băm chậm. Vì vậy `mep_readonly` không đọc bảng này, và PIN không mở được quyền nào khác.
- Mỗi lần nhận diện tốn khoảng một phần mười giây tính toán của máy chủ.
- Phiên đăng nhập của Keycloak hết sau vài giờ nên trạm phải đăng nhập lại mỗi ca. "Đăng nhập một lần" (XU-1) cần client riêng có phiên dài; chốt khi làm màn hình.
- Xem lại khi: làm màn hình trạm, có xưởng mạng chập chờn, hoặc cần thu số đếm từ máy.
