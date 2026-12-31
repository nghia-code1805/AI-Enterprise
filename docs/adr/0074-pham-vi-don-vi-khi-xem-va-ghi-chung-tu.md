# ADR 0074: Phạm vi đơn vị khi xem và ghi chứng từ

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-28
- **Liên quan:** [mục 10.1](../spec/10-phan-quyen.md); ADR 0004 (RLS theo doanh nghiệp), 0020 (vai trò giao theo đơn vị), 0022 (luồng duyệt), 0028 (`OrgScope`), 0060 (báo cáo); [bản yêu cầu giao diện](../phases/giao-dien/yeu-cau.md) LO-6, Q-9

## Bối cảnh

Đặc tả nói vai trò được giao kèm đơn vị, và thủ kho A chỉ thấy, chỉ lập phiếu cho kho A. Hiện trạng ngày 2026-12-28:

| Việc | Đã kiểm đơn vị | Chưa kiểm |
|---|---|---|
| Ghi (lập, sửa, trình, duyệt) | Kho, sản xuất, nhân sự, bảo trì, vị trí kho | **Bán hàng, mua hàng, tài chính, kế toán, chất lượng** |
| Xem | Báo cáo quản trị | Các danh sách chứng từ |
| Vai trò của cấp duyệt | Chỉ nhận đúng đơn vị của chứng từ hoặc toàn doanh nghiệp | Không nhận người giữ vai trò ở **đơn vị cấp trên** |

Nhân viên bán hàng của chi nhánh A đang lập được đơn cho chi nhánh B. Các chỗ kiểm cũng không thống nhất: khi ghi thì quyền ở đơn vị cấp trên bao gồm cấp dưới, còn khi duyệt theo luồng thì không.

## Quyết định

1. **Một luật cho mọi nơi:** quyền giao ở một đơn vị có hiệu lực ở đơn vị đó và mọi cấp dưới; giao không kèm đơn vị thì có hiệu lực ở cả doanh nghiệp.
2. **`DataScopes` ở `platform.kernel`** trả tập đơn vị mà quyền đang xét có hiệu lực. `masterdata` cung cấp cây đơn vị qua `OrgUnitDirectory`. `OrgScope`, `ReportScopes` và luồng duyệt dùng lại nó.
3. **Danh sách lọc ngay trong truy vấn**, để số trang và tổng số dòng đúng.
4. **Mở thẳng một chứng từ ngoài phạm vi thì trả 404**, như chứng từ không tồn tại. Ghi ngoài phạm vi vẫn là 403 như hiện nay.
5. **Phiếu chuyển kho** xem được khi một trong hai kho nằm trong phạm vi.
6. **Vai trò của cấp duyệt** nhận cả người giữ vai trò ở đơn vị cấp trên.
7. **Làm theo đợt giao diện**, mỗi loại chứng từ làm cả xem lẫn ghi trong một lần. Một test liệt kê các loại **chưa** làm; danh sách này chỉ được ngắn đi, và rỗng khi xong đợt C5.
8. **Danh mục không lọc**, vẫn như ADR 0028.

Phương án đã loại:

- **RLS theo đơn vị ở database.** Một transaction dùng nhiều quyền khác nhau (lập đơn phải đọc tồn kho của kho khác), nên không có một tập đơn vị đúng cho cả transaction.
- **Bộ lọc Hibernate bật cho cả phiên.** Cũng lọc luôn các lần đọc nội bộ, làm phép kiểm số lượng thấy thiếu dòng mà không báo lỗi.
- **Trả 403 khi mở chứng từ ngoài phạm vi.** Cho biết chứng từ đó có tồn tại.

## Hệ quả

- Được: đúng đặc tả; người dùng chỉ thấy việc của mình nên màn hình cũng gọn hơn.
- Người đang được giao vai trò theo đơn vị sẽ thấy ít đi sau khi nâng cấp. Phải báo trước cho doanh nghiệp đã dùng.
- Quyết định 6 cho nhiều người duyệt được hơn hiện nay: trưởng phòng ở pháp nhân duyệt được đơn của chi nhánh.
- Các phép kiểm nội bộ (tồn, hạn mức công nợ, đối chiếu) vẫn tính trên toàn doanh nghiệp.

## Cập nhật 2026-12-30: mua hàng và kho (giao diện C2 phần 1a)

- Áp cho đề nghị mua, đơn mua, hóa đơn mua, chứng từ giảm công nợ, ba loại phiếu kho, kiểm kê; thêm yêu cầu báo giá và lịch sử chuyển ô, tuy không phải chứng từ.
- **Chứng từ có hai đơn vị** khai `DocumentEntity.relatedOrgUnitId()`: xem được từ cả hai, duyệt và trả về chỉ theo `orgUnitId`. Nay chỉ có phiếu kho ([ADR 0046](0046-phieu-kho-va-gia-xuat-kho.md), mục "Cập nhật 2026-12-30").
- **Lần nhận hàng** (`GET /api/receipt-lines`) hiện theo đơn vị của kho nhận; hỏi theo một đơn mua thì người xem được đơn mua đó cũng thấy.
- Tra số chứng từ ở `GET /api/labels/DOCUMENT` vẫn trả số cho mọi người. Diễn giải chỉ trả cho người xem được theo đơn vị của chứng từ, chưa xét đơn vị liên quan.

## Cập nhật 2026-12-30: hóa đơn bán và hàng trả lại (giao diện C2 phần 2a)

- Áp cho hóa đơn bán (kể cả thay thế, hủy, gửi lại, tệp XML) và hàng trả lại, giảm giá. Còn 24 loại chứng từ chưa áp.
- **Lần giao hàng** (`GET /api/delivery-lines`) hiện theo đơn vị của **đơn bán**, không theo đơn vị của kho, vì hóa đơn thuộc đơn vị của đơn bán.
- Hỏi phần còn trả lại được của một hóa đơn ngoài phạm vi thì trả lời như hóa đơn không tồn tại.

## Cập nhật 2026-12-31: phân hệ tiền (giao diện C3 phần 1a)

- Áp cho phiếu thu, phiếu chi, quỹ. Còn 22 loại chứng từ chưa áp.
- **Sao kê, yêu cầu lấy sao kê, lệnh chuyển tiền, mẫu tệp** không có đơn vị riêng: xét theo đơn vị giữ quỹ (`CashScopes`).
- Danh sách khoản còn nợ của một đối tác (`open-debts`) **không** lọc theo đơn vị: công nợ tính trên cả doanh nghiệp, lọc bớt thì hai chi nhánh cùng trả một hóa đơn.
- Số thuế còn phải nộp (`tax-dues`) đòi quyền ở toàn doanh nghiệp; số bảo hiểm còn phải nộp đòi quyền ở pháp nhân đó.

## Cập nhật 2026-12-31: kế toán (giao diện C3 phần 2a)

- **Theo đơn vị của chứng từ hoặc của thẻ:** phiếu kế toán, chứng từ bù trừ, ghi tăng tài sản, ghi nhận 242, ghi giảm, thẻ tài sản, thẻ 242. Ghi giảm chỉ chọn được thẻ thuộc đơn vị mình có quyền.
- **Chỉ có hiệu lực khi giao ở toàn doanh nghiệp:** tám chứng từ chạy tháng, số dư đầu kỳ, kỳ kế toán, công nợ, quy tắc hạch toán, hạch toán lỗi, sổ và báo cáo tài chính, hai bảng đối chiếu. Giao ở đơn vị cao nhất vẫn là giao ở một đơn vị. Danh mục quyền có cờ `plt.permission.whole_tenant`; lúc nạp quyền, lần giao kèm đơn vị của quyền có cờ bị bỏ qua. Chặn ở một chỗ nên API, menu và hàng chờ duyệt cùng theo một luật, và phương thức viết thêm sau này không quên được.
- **Sổ cái** (`/api/journal-entries`) dùng chung `accounting.journal:read` với phiếu kế toán nên không đặt cờ được: service gọi `DataScopes.requireWholeTenant`.
- Vai trò có cả hai nhóm quyền vẫn giao được ở chi nhánh; phần không có hiệu lực hiện số lượng ở lần giao (`ineffectivePermissions`) để người quản trị biết.
- Còn 8 loại chứng từ chưa áp, đều của sản xuất, chất lượng và nhân sự.

Đã loại: gọi hàm kiểm ở từng phương thức (khoảng một trăm chỗ, sót một chỗ là lộ số liệu cả doanh nghiệp mà không ai biết).
