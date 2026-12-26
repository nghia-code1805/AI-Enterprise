# ADR 0067: Đảo chứng từ đã hạch toán theo sự kiện

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-26
- **Liên quan:** [mục 4](../spec/04-quy-trinh.md), [6](../spec/06-hach-toan.md); ADR 0032 (sổ cái, phiếu đảo), 0033 (bộ hạch toán), 0034 (công nợ mở), 0035 và 0036 (phiếu thu, phiếu chi), 0047 (đảo phụ thuộc), 0059 (chi lương), 0061 (lệnh chuyển tiền); [bản yêu cầu bổ sung](../phases/bo-sung/yeu-cau.md) Q-4 đến Q-7

## Bối cảnh

Phiếu thu, phiếu chi không tự ghi sổ cái: chúng phát sự kiện, bộ hạch toán ghi theo quy tắc. Vì vậy chúng chưa có phiếu đảo, và thu chi sai phải sửa bằng phiếu kế toán. ADR 0035 đã hẹn làm khi có yêu cầu thật.

Các phiếu đảo đã có (kho, bảng lương) dùng cách "mỗi mã sự kiện một mã đảo, mỗi mã đảo một quy tắc". Cách đó có hai điểm yếu với phiếu thu, chi:

- Quy tắc có thể đổi giữa lúc ghi phiếu gốc và lúc đảo. Khi đó bút toán đảo không còn khớp bút toán gốc.
- Bút toán có dòng công nợ 131, 331. Đảo mà không gỡ lần khớp cũ thì hóa đơn vẫn hiện là đã trả.

Một lần khớp có thể chứa nhiều phiếu: hóa đơn vào sổ sau hai phiếu thu trước đó thì cả ba nằm trong cùng một lần khớp. Gỡ cả lần khớp sẽ làm mất phần của phiếu thu không bị đảo.

## Quyết định

1. **Bút toán đảo lấy từ bút toán gốc rồi đổi bên**, không qua quy tắc hạch toán. Sự kiện đảo chỉ mang id của chứng từ gốc. Doanh nghiệp đang dùng không phải thêm quy tắc nào cho việc đảo.
2. **Bộ hạch toán vẫn là nơi ghi.** Sự kiện đảo đi qua cùng hàng đợi lỗi, cùng kiểm kỳ kế toán, cùng cổng đặt "đã ghi sổ". Bút toán đảo trỏ về bút toán gốc, nên `GeneralLedger` tự kiểm hai bên đúng là ảnh của nhau và mỗi bút toán chỉ đảo một lần.
3. **Gỡ khớp theo vai trò của dòng.** Chỉ gỡ khi dòng gốc là bên **đi đóng** chứng từ khác (phiếu thu đóng hóa đơn). Dòng gốc là bên **được đóng** (hóa đơn đã thu tiền) thì giữ nguyên như ADR 0034. Vì vậy phiếu kế toán đảo vẫn chạy như trước.
4. **Phiếu khác trong cùng lần khớp được khớp lại ngay**, trong cùng transaction.
5. **Không tự gỡ lần khớp do người làm.** Kế toán đã khớp tay phần tiền của phiếu đó thì phải hủy lần khớp ấy trước. `finance` biết điều này qua một cổng do `finance` khai và `accounting` cài, như ADR 0047; bộ hạch toán kiểm lại lần nữa lúc ghi.
6. **Phiếu đảo nằm cùng bảng, cùng dãy số** với phiếu gốc, mang đúng số tiền và các dòng của nó, không sửa được. Người lập chỉ chọn ngày và ghi lý do. Ngày không trước phiếu gốc.
7. **Duyệt phiếu đảo cần đăng nhập hai lớp**, không thêm quyền mới.
8. **Module giữ số phải trả tự ghi việc đảo theo ngày**, không xóa dấu lần chi cũ. Báo cáo và đối chiếu ở một ngày đã qua vì vậy không đổi khi đảo ở ngày sau.
9. **Ngoại lệ: hóa đơn mua hàng hóa** (lát 2) vẫn dùng quy tắc riêng, vì phần lệch giá phải chia lại theo số còn tồn lúc đảo nên không phải ảnh của bút toán gốc.

Phương án đã loại:

- **Mỗi loại một quy tắc đảo.** Lệch khi quy tắc đổi, và mọi doanh nghiệp đang dùng phải thêm tay.
- **`finance` gọi thẳng `accounting` để đảo.** Thành vòng phụ thuộc.
- **Buộc phiếu đảo cùng ngày phiếu gốc.** Tháng đã khóa thì không đảo được, và ngân hàng trả tiền lại vốn là ngày khác.
- **Cho sửa phiếu đã ghi sổ.** Trái quy tắc "đã ghi sổ thì chỉ lập chứng từ đảo".

## Hệ quả

- Được: thu chi sai sửa được bằng một nút; công nợ từng hóa đơn tự mở lại đúng số.
- Được: cơ chế dùng lại cho hóa đơn mua dịch vụ, hóa đơn mua tài sản (lát 2) và hóa đơn thay thế (lát 3).
- Mất: thêm một phụ thuộc, `accounting` khai gói gốc `finance` để cài cổng. `finance` không khai `accounting`.
- Dòng của hàng đợi hạch toán có thể "đã ghi sổ" mà không có quy tắc: màn hình hiện "đảo bút toán gốc".
- Sự kiện đảo lỗi vì kỳ đã khóa thì nằm ở hàng đợi như mọi sự kiện khác.
- Báo cáo lưu chuyển tiền tệ: tiền thuế, bảo hiểm bị đảo vào dòng "thu khác", không trừ vào dòng "chi khác". Tổng dòng tiền vẫn đúng. **[CM]**
