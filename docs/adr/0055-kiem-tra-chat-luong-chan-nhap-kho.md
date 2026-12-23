# ADR 0055: Mặt hàng có tiêu chuẩn kiểm tra thì phải có kết luận mới nhập kho được

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-23
- **Liên quan:** mục 4.2 bước 4, 4.3 bước 6, 5, 10.2; ADR 0046 (phiếu kho), ADR 0048 (hàng không đạt không vào sổ); bản yêu cầu GĐ 3 Q-20, Q-23, CL-1 đến CL-6; thiết kế GĐ 2 D-8

## Bối cảnh

GĐ 2 ghi số không đạt ngay trên dòng phiếu nhập mua, do người lập phiếu tự điền. GĐ 3 có phân hệ chất lượng với tiêu chuẩn và phiếu kiểm tra. Đặc tả không nói kết quả kiểm tra có chặn được phiếu nhập hay không.

Người dùng chốt theo đề xuất ngày 2026-12-23.

## Quyết định

1. **Chặn theo mặt hàng.** Mặt hàng có tiêu chuẩn đang dùng cho khâu đầu vào (IQC) hay thành phẩm (FQC) thì dòng phiếu nhập phải có phiếu kiểm tra đã kết luận, với số đạt và số không đạt khớp dòng phiếu. Mặt hàng không có tiêu chuẩn thì như GĐ 2.
2. **Đảo phụ thuộc.** `inventory` khai cổng `ReceiptInspection` ở gói gốc, `quality` cài. Kho gọi lúc trình và mỗi lần duyệt phiếu nhập mua, nhập sản phẩm. Không có bean nào thì không kiểm.
3. **Phiếu nhập sản phẩm cũng mang số không đạt**, như phiếu nhập mua. Hàng không đạt không vào tồn, không vào sổ; với lệnh sản xuất nó tính là số hỏng.
4. **Phiếu kiểm tra** `qms.inspection` không theo khung chứng từ: nháp rồi kết luận, kết luận xong thì khóa. Người duyệt phiếu nhập là thủ kho nên việc nhập kho vẫn qua hai người.
5. **Kiểm tra trong quá trình (IPQC) chỉ ghi nhận**, không chặn phiếu báo công đoạn.
6. **NCR** `qms.ncr` là chứng từ (`NCR-…`, mức `CREATOR`): người lập đề xuất cách xử lý, duyệt là quyết định. NCR không tự sinh phiếu kho hay bút toán; người dùng làm việc đó bằng chứng từ tương ứng.
7. **Vai trò mẫu mới "Nhân viên chất lượng".** Sửa đặc tả mục 10.2.

Phương án đã loại:

- **Chỉ ghi nhận, không chặn.** Tiêu chuẩn có mà không ai buộc phải theo.
- **`inventory` gọi `QualityApi`.** `quality` cần đọc phiếu kho nên sẽ thành vòng.
- **Nhận hàng không đạt vào kho hàng lỗi.** Phải định giá hàng lỗi; đặc tả nói không vào sổ.

## Hệ quả

- `quality` phụ thuộc `platform`, `masterdata`, `inventory`, `manufacturing` (đọc công đoạn của lệnh cho IPQC). Không module nào phụ thuộc `quality`.
- Bật tiêu chuẩn cho một mặt hàng có hiệu lực ngay với phiếu nhập đang chờ duyệt: phiếu đó phải kiểm trước khi duyệt.
- Xem lại khi: cần giữ hàng chờ kiểm trong kho có vị trí riêng, hoặc cần kiểm hàng trả lại của khách.
