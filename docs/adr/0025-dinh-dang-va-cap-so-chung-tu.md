# ADR 0025: Định dạng và cách cấp số chứng từ (`plt.doc_sequence`)

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-09
- **Liên quan:** [mục 9.4](../spec/09-kien-truc.md), [mục 12.2](../spec/12-luu-tru.md), [ADR 0017](0017-co-che-nghiep-vu-dung-chung.md) (khung chứng từ, điểm mở rộng `DocumentNumberAllocator`), [ADR 0011](0011-rls-bien-phien-va-role-database.md)

## Bối cảnh

Đặc tả chỉ nói "số chứng từ cấp khi duyệt, theo tenant + loại + năm". Khung chứng từ của M5 gọi `DocumentNumberAllocator` lúc duyệt nhưng chưa có bản thật (bản mặc định từ chối duyệt), và định dạng số là điểm chưa chốt của GĐ 0. Cần chốt ba điều: số trông thế nào, có được hở không, và năm lấy theo ngày nào.

Ràng buộc: số chứng từ là dữ liệu kế toán (thanh tra hỏi từng số thiếu), cột `doc_no` là `varchar(30)`, và hai người duyệt đồng thời không được ra trùng số.

## Quyết định

**1. Định dạng `<mã loại>-<năm>-<6 chữ số>`**, ví dụ `PXK-2026-000123`. Mã loại ngắn do từng lớp chứng từ khai ở `DocumentEntity.numberPrefix()` (chữ hoa, số, gạch dưới, 1–14 ký tự, bắt đầu bằng chữ: `NUMBER_PREFIX_FORMAT`); đó là thuộc tính của loại chứng từ chứ không phải của từng bản ghi, nên là phương thức trừu tượng chứ không phải cột. Dãy số vẫn tách theo `documentType()` (khóa của bộ đếm), không theo mã loại, nên **mã phải khác nhau giữa các loại chứng từ**: hai loại dùng chung mã sẽ cấp hai số in ra giống hệt nhau trong một tenant. `DocumentNumberingIT` kiểm mã của mọi lớp chứng từ (khuôn dạng, không trùng). Quá 999999 số trong một năm thì số dài ra (`…-1000000`), không cắt, không quay vòng; số dài hơn 30 ký tự (cần 11 chữ số với mã dài nhất) bị từ chối `MEP-PLT-NUMBERING-UNAVAILABLE` và bộ đếm rollback.

**2. Liên tục, không hở.** Bộ đếm là bảng `plt.doc_sequence` (tenant, loại chứng từ, năm, `last_value`; RLS đủ bộ, `mep_app` không xóa hay `truncate` được). `DatabaseDocumentNumberAllocator` tăng nó bằng một câu `insert … on conflict (tenant_id, document_type, doc_year) do update set last_value = last_value + 1 … returning last_value` **trong chính transaction duyệt**: dòng bộ đếm bị khóa tới khi commit nên hai lần duyệt đồng thời cùng (tenant, loại, năm) xếp hàng và nhận hai số liên tiếp; duyệt lỗi và rollback thì bộ đếm lùi theo, không để lỗ hổng. Không dùng `sequence` của PostgreSQL vì nó không rollback (số bị đốt khi duyệt lỗi). Dòng bộ đếm tạo lúc cấp số đầu tiên của (tenant, loại, năm), không cần dữ liệu khởi tạo và không cần cấu hình riêng cho loại chứng từ mới.

**3. Năm là năm của ngày chứng từ** (`doc_date`), không phải ngày duyệt, cùng cách tính hạn lưu trữ và kỳ kế toán (ADR 0017). Chứng từ lập tháng 12 duyệt tháng 1 vẫn mang năm cũ và nối tiếp dãy năm cũ, nên dãy của năm cũ còn mở sau 31/12.

**4. Bộ cấp số thật là một bean duy nhất của `platform`** (`DatabaseDocumentNumberAllocator`, `internal.document`); bản mặc định `UnconfiguredDocumentNumberAllocator` chỉ còn là chỗ dự phòng khi context không có bean nào. Giao diện thêm tham số `numberPrefix`. Bộ cấp số mẫu của test (`SampleVoucherNumberAllocator`) và của ứng dụng đo tải (`PerfNumberAllocator`) bị gỡ: test và đo tải chạy trên bộ cấp số thật, chứng từ mẫu khai mã `SV`.

Phương án đã loại:

- **`sequence` của PostgreSQL:** không xếp hàng nên nhanh hơn, nhưng số bị đốt khi duyệt lỗi, để lại lỗ hổng phải giải trình.
- **Số có tháng (`MÃ-NĂMTHÁNG-5 chữ số`):** giúp đối chiếu theo kỳ nhưng thêm tháng vào khóa bộ đếm; chưa có yêu cầu nghiệp vụ.
- **Năm theo ngày duyệt:** đóng dãy năm cũ đúng 31/12 nhưng số không khớp năm của chứng từ và kỳ kế toán.
- **Bảng cấu hình mã loại (`plt.document_type`):** thêm một bảng và một bước cấu hình cho mỗi loại chứng từ mới trong khi mã loại là hằng của lớp chứng từ.

## Hệ quả

- Mọi lần duyệt cùng (tenant, loại, năm) nối đuôi nhau tại dòng bộ đếm: với quy mô mỗi doanh nghiệp vài trăm lần duyệt một ngày vẫn nhẹ; tenant khác và loại khác không chờ nhau. Việc duyệt hàng loạt cùng loại (nếu có) phải biết rằng chúng tuần tự. Transaction duyệt giữ khóa tới commit, nên đừng gọi ra ngoài trong transaction đó (đã là quy tắc chung).
- Số liên tục chỉ đúng khi chứng từ không bị xóa sau khi duyệt: chứng từ đã duyệt chỉ hủy bằng chứng từ đảo (mục 12.2), nên số không bao giờ trống vì xóa.
- Loại chứng từ mới phải khai `numberPrefix()`; quên thì không biên dịch được. Mã sai khuôn dạng ném `IllegalStateException` lúc duyệt (lỗi lập trình, rollback).
- Duyệt nhiều chứng từ khác loại trong **một** transaction theo thứ tự khác nhau giữa các transaction có thể deadlock ở dòng bộ đếm (`40P01`, ra 503 `MEP-API-BUSY`). Quy ước: mỗi chứng từ một transaction duyệt. Kết quả đo k6 của M6 là với bộ cấp số trong bộ nhớ (không khóa dòng); chưa đo lại `voucher-flow` với bộ cấp số thật.
- Đặc tả mục 9.4 và 12.2 chưa nêu định dạng; ADR này là nguồn của nó cho tới khi cần đưa vào đặc tả.
