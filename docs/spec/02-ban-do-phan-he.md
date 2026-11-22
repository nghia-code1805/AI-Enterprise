# 2. Bản đồ phân hệ

![Bản đồ phân hệ · 6 phân hệ nghiệp vụ, lõi tài chính, 2 tầng nền](images/module-map.png)

Mũi tên đi vào Kế toán chỉ mang sự kiện: không phân hệ nào tự ghi sổ cái, nên khi chế độ kế toán đổi chỉ cần sửa quy tắc hạch toán, không sửa Bán hàng, Kho hay Sản xuất.

## Nội dung hình (bản chữ)

**Mọi phân hệ nghiệp vụ đổ sự kiện về Kế toán, trên cùng một nền dữ liệu chủ.** Mũi tên là luồng dữ liệu; mỗi phân hệ chỉ ghi vào dữ liệu của chính nó.

| Tầng | Phân hệ | Nội dung |
|---|---|---|
| Báo cáo | Báo cáo và phân tích | Chỉ đọc: doanh thu, biên lợi nhuận theo sản phẩm, vòng quay tồn kho, tỷ lệ phế phẩm, dòng tiền. Nhận *dữ liệu báo cáo* từ các phân hệ nghiệp vụ |
| Nghiệp vụ (phát sự kiện khi chứng từ được duyệt) | Bán hàng | Báo giá, đơn bán, giao hàng; hóa đơn điện tử, hàng trả lại |
| | Mua hàng | Đề nghị mua, đơn mua (PO); nhận hàng, đối chiếu 3 chiều |
| | Kho | Nhập, xuất, chuyển, kiểm kê; tồn theo lô, vị trí; giá xuất |
| | Kế hoạch và sản xuất | BOM, routing, MPS, MRP; lệnh sản xuất, báo công đoạn |
| | Chất lượng | Kiểm tra đầu vào, thành phẩm; xử lý hàng lỗi (NCR) |
| | Nhân sự – tiền lương | Hợp đồng, ca, chấm công; lương, bảo hiểm, thuế TNCN |
| Lõi tài chính | **Kế toán** | Bộ hạch toán: sự kiện → bút toán theo Thông tư 99; sổ cái, công nợ, TSCĐ, giá thành, thuế, BCTC, khóa sổ |
| | Tài chính | Thu chi, ngân hàng, sao kê; dòng tiền, ngân sách, khoản vay (đổ sự kiện vào Kế toán) |
| Nền | Dữ liệu chủ dùng chung | Tổ chức · khách hàng · nhà cung cấp (liên kết bù trừ) · mặt hàng · BOM · routing · kho · tài khoản · nhân viên · tham số |
| Nền | Nền tảng | Tenant · phân quyền · phê duyệt · đánh số chứng từ · nhật ký · tích hợp hóa đơn điện tử, ngân hàng |

Luồng vào Kế toán: các phân hệ nghiệp vụ gửi sự kiện (SAL-INV, PUR-GR, MFG-ISS, HR-PAY…); Tài chính gửi sự kiện thu chi.
