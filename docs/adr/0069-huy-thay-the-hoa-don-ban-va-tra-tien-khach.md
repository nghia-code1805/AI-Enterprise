# ADR 0069: Hủy, thay thế hóa đơn bán và trả tiền cho khách

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-26
- **Liên quan:** [mục 4](../spec/04-quy-trinh.md), [6](../spec/06-hach-toan.md); ADR 0034 (công nợ mở), 0036 (phiếu chi), 0047 (đảo phụ thuộc), 0049 (hóa đơn điện tử), 0050 (đề nghị tăng hạn mức), 0067 (đảo chứng từ); [bản yêu cầu bổ sung](../phases/bo-sung/yeu-cau.md) Q-14 đến Q-18

## Bối cảnh

Hóa đơn bán hiện chỉ có một đường đi: duyệt, phát hành, ghi sổ. Bốn việc chưa có đường:

- Nhà cung cấp hóa đơn từ chối. Hóa đơn nằm mãi ở "đã duyệt", giữ số lượng đã lập và hạn mức công nợ.
- Hóa đơn đã phát hành mà sai mã số thuế, đơn giá, thuế suất. Theo Điều 10 Thông tư 91/2026/TT-BTC, người bán chọn điều chỉnh hoặc thay thế. Hệ thống mới điều chỉnh giảm được.
- Khách trả thừa hoặc trả hàng sau khi đã trả tiền. Phiếu chi chưa trả được cho khách.
- Tên và mã số thuế của đối tác đã duyệt bị khóa cứng.

Ba ràng buộc của hệ thống quyết định cách làm:

- Hóa đơn đã ghi sổ thì database không cho sửa cột nào.
- Hai sự kiện của cùng một lần phát hành có thể vào sổ theo thứ tự bất kỳ.
- `sales` và `finance` không được gọi `accounting`.

## Quyết định

1. **Hủy chỉ khi bị từ chối dứt khoát.** Căn cứ là kết quả "từ chối" nằm ở việc tích hợp, không phải trạng thái "phát hành lỗi" của hóa đơn. Chưa rõ kết quả thì không hủy, vì hóa đơn có thể đã phát hành. Hóa đơn hủy giữ số `HDB-…`, trạng thái vẫn là "đã duyệt" kèm dấu hủy, không có bút toán.
2. **Hóa đơn thay thế là một hóa đơn bán mới** trỏ về hóa đơn cũ. Hóa đơn cũ không bị ghi gì thêm; "đã bị thay thế" suy ra từ hóa đơn mới. Hóa đơn cũ còn hiệu lực cho tới khi hóa đơn mới phát hành xong.
3. **Hai bút toán cùng ngày hóa đơn mới:** ảnh đổi bên của bút toán cũ (cơ chế ADR 0067) và bút toán của hóa đơn mới theo quy tắc SAL-INV sẵn có.
4. **Tiền đã thu đi theo hóa đơn mới.** Sổ công nợ nhớ "chứng từ X đã được thay bằng Y". Khi ghi bút toán đảo, nó gỡ các phiếu đang đóng hóa đơn cũ rồi khớp chúng với hóa đơn mới. Mọi phiếu nêu hóa đơn cũ, kể cả phiếu vào sổ sau, đều được hiểu là nêu hóa đơn mới nhất. Phần thừa ở lại phiếu thu, thành tiền trả trước.
5. **Không tự gỡ lần khớp do người làm**, như ADR 0067. `sales` hỏi trước qua cổng `SalesInvoiceReplacementCheck` do `sales` khai, `accounting` cài. Bộ hạch toán kiểm lại lúc ghi.
6. **Số doanh nghiệp đang nợ khách** đọc qua cổng `CustomerCredits` do `finance` khai, `accounting` cài. Phiếu chi trả khách phải chỉ rõ từng khoản, tổng bằng đúng số chi. `finance` tự trừ phần mà phiếu chi khác đang giữ.
7. **Hóa đơn giữ bản chụp người mua** lúc gửi phát hành. Hóa đơn điều chỉnh dùng bản chụp của hóa đơn gốc.
8. **Đổi tên, mã số thuế đối tác là một đề nghị có người khác duyệt**, cùng khuôn với ADR 0050.

Phương án đã loại:

- **Coi "phát hành lỗi" là đủ để hủy.** Trạng thái đó gồm cả trường hợp không gửi được, khi đó có thể thành hai hóa đơn.
- **Chỉ ghi phần chênh lệch.** Sổ không cho thấy hóa đơn nào còn hiệu lực, và sai mã số thuế thì chênh lệch bằng 0.
- **Để tiền đã thu nằm ở hóa đơn cũ, chuyển phần dư sang hóa đơn mới.** Đảo phiếu thu về sau sẽ mở lại một hóa đơn đã chết.
- **Đánh dấu "đã bị thay thế" lên hóa đơn cũ.** Phải nới trigger bảo vệ chứng từ đã ghi sổ.
- **Tự lập phiếu chi trả khách khi có số dư.** Khách có thể muốn trừ vào lần mua sau.

## Hệ quả

- Được: sai sót hóa đơn sửa được mà không cần phiếu kế toán; phiếu thu không phải đảo và thu lại.
- Được: không thêm phụ thuộc module nào. `accounting` đã khai gói gốc `sales` và `finance`.
- Mất: giữa hai bút toán có thể có lúc doanh thu tính cả hai hóa đơn, nếu một sự kiện vào hàng đợi lỗi. Sự kiện lỗi chặn khóa kỳ nên không lọt vào báo cáo đã khóa.
- Phải làm: `GeneralLedger.entryOf` bỏ qua bút toán đảo, vì hóa đơn mới là nguồn của cả hai bút toán.
- Phải làm: gateway thêm việc `EINVOICE_REPLACE`, nâng cấp gateway trước lõi.
- **[CM]** Thuế GTGT của kỳ cũ: Điều 10 không nêu kỳ kê khai cho hóa đơn thay thế. Hệ thống ghi vào ngày hóa đơn mới; kế toán tự khai bổ sung nếu cần.
- Xem lại khi: nối nhà cung cấp hóa đơn thật (mỗi nơi có thể đòi dữ liệu khác cho hóa đơn thay thế), hoặc cần một hóa đơn thay cho nhiều hóa đơn.

## Cập nhật 2026-12-31: chọn từng khoản của số dư đầu kỳ

Trả tiền khách hàng từ số dư đầu kỳ nay nêu đúng một khoản mở (`OPEN_ITEM`) thay cho cả chứng từ `OPENING_BALANCE` ([ADR 0034](0034-cong-no-mo-va-bu-tru.md), mục "Cập nhật 2026-12-31"). Sự kiện mang chúng ở `openItemLines`; `openingLines` luôn trống. Cổng `CustomerCredits` đổi thành `PartnerBalances`.
