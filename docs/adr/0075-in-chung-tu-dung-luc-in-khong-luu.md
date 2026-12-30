# ADR 0075: In chứng từ, dựng lúc in và không lưu bản in

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-30
- **Liên quan:** [mục 5](../spec/05-phan-he.md), [10.1](../spec/10-phan-quyen.md), [12](../spec/12-luu-tru.md); ADR 0014 (quy ước REST), 0043 (PDF của báo cáo tài chính), 0074 (phạm vi đơn vị); [thiết kế C2](../phases/giao-dien/thiet-ke-c2.md) TK-275, TK-276

## Bối cảnh

- Người bán gửi báo giá, người mua gửi đơn mua, kho ký phiếu nhập, phiếu xuất và biên bản giao hàng. Cả bốn cần bản in.
- Bản in mang tên, địa chỉ của doanh nghiệp và đối tác. Các API khác chỉ trả id (ADR 0072).
- Giá mua và giá vốn là dữ liệu có quyền riêng. Bản in không được là đường vòng để xem chúng.
- Thủ kho cần in phiếu **trước** khi duyệt để cầm đi đếm hàng.

## Quyết định

1. **Dựng PDF lúc in, không lưu.** Bản có giá trị là chứng từ trong hệ thống, có mã băm. In lại sau khi đối tác đổi tên thì bản in mang tên mới.
2. **Mỗi loại một đường `GET /api/<loại>/{id}/pdf`**, dùng đúng quyền đọc và phạm vi đơn vị của trang chứng từ. Không có quyền in riêng.
3. **Chưa duyệt đủ cấp thì vẫn in được**, nhưng mỗi trang có dòng "BẢN NHÁP, CHƯA CÓ HIỆU LỰC" và ô số ghi "(cấp khi duyệt)".
4. **Không có quyền xem giá thì không có cột giá**, không có dòng tổng và số tiền bằng chữ. Không in ô trống hay dấu sao. Biên bản giao hàng không bao giờ có giá.
5. **Dấu vết duyệt:** cuối bản đã duyệt có tên, giờ của người lập và những người duyệt trong lượt trình cuối. Dòng này để tra cứu, không thay chữ ký.
6. **Một nơi vẽ:** module mô tả nội dung bằng `PrintedDocument` rồi gọi `DocumentPrinter` của `platform`. `platform` lo bố cục, dòng báo nháp, dấu vết duyệt và tên tệp.
7. **Phiếu nhập, phiếu xuất theo bố cục 01-VT, 02-VT.** Tài khoản Nợ, Có để dòng chấm cho kế toán ghi, vì kho không biết bút toán.

Phương án đã loại:

- **Lưu bản in đã ký.** Cần kho tệp chống ghi đè (mục 12.2) và quy trình nộp lại bản quét. Để đợt lưu trữ.
- **In từ trình duyệt** (`window.print`). Mỗi máy ra một kiểu, và khó giữ phần đầu bảng, ô ký khi sang trang.
- **Mẫu in do doanh nghiệp tự sửa.** Chưa ai yêu cầu; bố cục mới nên làm khi có người dùng thật.
- **Không cho in bản nháp.** Kho sẽ chép tay ra giấy.

## Hệ quả

- Được: thêm một loại bản in là thêm một lớp mô tả nội dung, không đụng tới việc vẽ.
- Mất: không biết ai đã in, in mấy lần. Bản in cũ và bản in lại có thể khác tên đối tác.
- Kế toán phải đối chiếu bố cục 01-VT, 02-VT với bản gốc Thông tư 99 trước khi dùng thật; bố cục hiện dựng theo nguồn thứ cấp.
- Xem lại khi cần chữ ký số trên bản in, hoặc khi doanh nghiệp muốn thêm biểu trưng và điều khoản riêng.

## Cập nhật 2026-12-31: phiếu thu, phiếu chi

- `GET /api/receipts|payments/{id}/pdf` in theo bố cục 01-TT, 02-TT, **chỉ cho quỹ tiền mặt**; tiền qua ngân hàng đã có chứng từ của ngân hàng. Phiếu chi lương chỉ in số tổng của đợt.
- Bản in không bắt buộc có bảng (`PrintedDocument.table` để trống được).
- **[CM]** Bố cục dựng theo nguồn thứ cấp; kế toán đối chiếu với bản gốc Thông tư 99 trước khi dùng thật.
