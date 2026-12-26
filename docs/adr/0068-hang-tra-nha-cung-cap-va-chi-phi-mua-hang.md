# ADR 0068: Hàng trả nhà cung cấp, đảo hóa đơn mua và chi phí mua hàng

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-26
- **Liên quan:** [mục 4](../spec/04-quy-trinh.md), [6](../spec/06-hach-toan.md); ADR 0034 (công nợ mở), 0038 (tài sản cố định), 0046 (phiếu kho, giá xuất kho), 0047 (đảo phụ thuộc), 0048 (hạch toán mua hàng qua 3388), 0063 (bảo trì), 0067 (đảo chứng từ); [bản yêu cầu bổ sung](../phases/bo-sung/yeu-cau.md) MH-1 đến MH-7, Q-8 đến Q-13

## Bối cảnh

Hóa đơn mua ghi nhầm chưa đảo được. Hàng trả nhà cung cấp, giảm giá sau mua và chi phí vận chuyển đang phải ghi bằng phiếu kế toán, nên giá trị tồn trong kho không đổi theo và đối chiếu tồn với sổ cái bị lệch.

Ba điều làm việc này khó hơn đảo phiếu thu, chi:

- **Giá trị tồn đã trộn.** Lúc ghi hóa đơn, phần lệch giá chia cho hàng còn tồn và hàng đã xuất. Lúc đảo, số còn tồn đã khác, nên phần chia cũng khác. Bút toán đảo không còn là ảnh của bút toán gốc.
- **Hàng và giấy tờ không đi cùng nhau.** Trả hàng có thể trước khi hóa đơn về; nhà cung cấp có thể xuất hóa đơn đủ rồi điều chỉnh, hoặc chỉ xuất cho phần giữ lại.
- **Mua hàng không biết** hóa đơn đã trả tiền chưa, tài sản đã khấu hao chưa, dịch vụ đã gắn phiếu bảo trì chưa.

ADR 0067 điểm 9 dự kiến dùng quy tắc hạch toán riêng khi đảo hóa đơn hàng hóa. Khi thiết kế kỹ thì cách đó làm mất việc tự gỡ khớp công nợ, vốn chỉ chạy khi bút toán đảo trỏ về bút toán gốc.

## Quyết định

1. **Mọi việc đảo ở mua hàng đều dùng ảnh của bút toán gốc**, kể cả hóa đơn hàng hóa. Phần chia lại giá trị tồn là **bút toán thứ hai** (PUR-REVAL) giữa tài khoản hàng tồn và 632, chỉ có khi số chia khác lúc đầu. Điểm này thay điểm 9 của ADR 0067.
2. **Trả hàng gồm hai chứng từ độc lập:** phiếu xuất trả hàng ở kho và chứng từ giảm công nợ ở mua hàng. Không chứng từ nào chờ chứng từ nào.
3. **Cả hai gặp nhau ở 3388 theo giá tạm của lần nhận hàng.** Phiếu xuất ghi Nợ 3388 theo giá tạm, chênh so với giá xuất kho vào 632. Chứng từ giảm công nợ ghi Có 3388 theo giá tạm, chênh so với giá hóa đơn vào 632. Cộng hai phần chênh lại đúng bằng "giá xuất kho trừ giá hóa đơn" của Q-8, và 3388 về 0 dù làm bước nào trước.
4. **Mỗi dòng nhận hàng giữ bốn số lượng:** đã nhận, đã trả, đã lên hóa đơn, đã giảm theo hóa đơn điều chỉnh. Dòng khép lại khi `đã nhận − đã trả = đã lên hóa đơn − đã giảm`. Bước làm dòng khép lại nhận phần tiền còn sót của 3388, nên không bao giờ dư vài đồng.
5. **Phần lệch giá chia theo số hàng thực còn liên quan:** mẫu số là số lớn hơn giữa "đã nhận trừ đã trả" và "đã lên hóa đơn trừ đã giảm", thay cho số đã nhận.
6. **Hỏi "đảo được không" qua một cổng nhiều bên trả lời.** `purchasing` khai cổng; `accounting` trả lời về thanh toán và khấu hao, `maintenance` trả lời về phiếu bảo trì. `purchasing` không khai thêm module nào.
7. **Chi phí mua hàng nằm ngay trên hóa đơn dịch vụ:** một dòng hoặc là chi phí, hoặc là chi phí mua hàng chia cho các lần nhận. Không thêm loại chứng từ.
8. **Số hóa đơn dùng lại được sau khi đảo.** Kiểm trùng làm trong chương trình dưới khóa theo nhà cung cấp, vì chứng từ đã ghi sổ không sửa được để nhả số.

Phương án đã loại:

- **Quy tắc đảo riêng cho hóa đơn hàng hóa** (điểm 9 cũ). Công nợ không tự mở lại, và mọi doanh nghiệp phải thêm nhiều quy tắc.
- **Ghi 3388 theo giá hóa đơn khi đã có hóa đơn.** Số tiền phụ thuộc bước nào làm trước, 3388 dễ kẹt số dư.
- **Phiếu xuất trả hàng lập từ chứng từ giảm công nợ**, như hàng bán bị trả lại. Hàng chưa có hóa đơn thì không trả được.
- **Tính lại giá vốn của các lần xuất đã qua.** Phải mở lại mọi báo cáo; ADR 0046 đã loại.
- **Chứng từ phân bổ chi phí mua hàng riêng.** Phải có tài khoản treo giữa hóa đơn và chứng từ phân bổ, quên một bước là treo mãi.

## Hệ quả

- Được: tồn kho khớp sổ cái khi trả hàng, giảm giá, chia chi phí. Hóa đơn mua sai thì đảo rồi nhập lại đúng số cũ.
- Được: mọi việc đảo đi chung một cơ chế, công nợ tự mở lại.
- Mất: đảo hóa đơn hàng hóa có thể ra hai bút toán. Bút toán thứ hai lỗi thì nằm riêng ở hàng đợi, sửa xong hạch toán lại.
- Mất: ở giữa hai bước trả hàng, 3388 có số dư. Phải có danh sách "còn chờ" để không quên.
- Hàng đã xuất cho sản xuất hoặc dùng chung thì phần giảm giá và chi phí mua hàng của nó vẫn vào 632, như cách hóa đơn mua xử lý lệch giá từ GĐ 2. **[CM]**
- `accounting` khai thêm gói gốc `purchasing` để cài cổng; `maintenance` đã khai sẵn.
- Thẻ tài sản có trạng thái "đã hủy". Lát 4 thêm "đã thanh lý" vào cùng cột.
- Xem lại khi có khách nhập khẩu: thuế nhập khẩu và nhiều lần chi phí về sau cần cách chia khác.

## Cập nhật 2026-12-26 (phần 2b)

- **Đối tác đã ngừng dùng.** Bút toán sinh từ sự kiện chỉ cần khách hàng, nhà cung cấp **có** trong doanh nghiệp, như bút toán đảo. Chứng từ nguồn đã được duyệt; nếu đòi "đang dùng" thì hàng trả hay tiền hoàn của một nhà cung cấp vừa ngừng sẽ kẹt ở hàng đợi lỗi. Phiếu kế toán ghi tay vẫn đòi đối tác đang dùng.
- **Phiếu nhập có hàng đã trả** thì không đảo được tới khi đảo phiếu xuất trả (`MEP-PUR-RECEIPT-IN-USE`).
- **Đảo hóa đơn mua** còn bị chặn bởi chứng từ giảm công nợ chưa bị đảo, kể cả đang chờ duyệt.

## Cập nhật 2026-12-26 (phần 2c)

- **Chi phí mua hàng chia theo phần hàng còn giữ** (đã nhận trừ đã trả), cả khi tính trọng số lẫn khi chia vào tồn và 632. Hàng đã trả nhà cung cấp không gánh chi phí; lần nhận đã trả hết thì không chọn được.
- **Số tiền từng phần chốt lúc lập**, hiện ngay trên bản nháp. Lúc trình và mỗi lần duyệt chỉ kiểm lần nhận còn dùng được, không chia lại.
- **Phiếu nhập đã gánh chi phí** thì không đảo được tới khi đảo hóa đơn chi phí (`MEP-PUR-RECEIPT-IN-USE`).
