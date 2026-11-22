# 12. Lưu trữ dữ liệu kế toán

Dữ liệu kế toán không bao giờ bị xóa cứng: mỗi loại tài liệu mang một hạn lưu trữ theo Nghị định 174/2016/NĐ-CP, hạn tính từ ngày kết thúc năm tài chính, và chỉ được tiêu hủy theo thủ tục do doanh nghiệp quyết định. Lưu điện tử được chấp nhận nếu an toàn, bảo mật, tra cứu được suốt thời hạn và in ra được khi cơ quan có thẩm quyền yêu cầu.

## 12.1 Thời hạn lưu trữ

| Nhóm (NĐ 174/2016) | Tối thiểu | Tài liệu trong MEP | Mã lưu trữ |
|---|---|---|---|
| Điều 12 | 5 năm | Chứng từ không dùng trực tiếp để ghi sổ (bản phiếu thu, chi, nhập, xuất kho lưu ở bộ phận ngoài kế toán); tài liệu phục vụ quản lý, điều hành như báo giá, đề nghị mua, báo cáo tiến độ xưởng | `R5` |
| Điều 13 | 10 năm | Chứng từ dùng để ghi sổ (hóa đơn, phiếu kế toán, phiếu kho và thu chi trong bộ chứng từ kế toán, bảng lương), sổ kế toán chi tiết và tổng hợp, báo cáo tài chính tháng, quý, năm; hồ sơ thanh lý TSCĐ, kiểm kê, đánh giá tài sản; hồ sơ kiểm toán, thanh tra | `R10` |
| Điều 14 | Vĩnh viễn | Tài liệu có giá trị sử liệu, ý nghĩa quan trọng, do người đại diện theo pháp luật quyết định | `PERM` |

Tài liệu chưa phân loại được thì mặc định `R10`, vì Điều 13 bao luôn các tài liệu không thuộc Điều 12 hay Điều 14.

## 12.2 Quy tắc của hệ thống

- **Không xóa cứng:** chỉ chứng từ nháp chưa duyệt mới xóa được; chứng từ đã duyệt hoặc đã ghi sổ chỉ hủy bằng chứng từ đảo. Trigger trong PostgreSQL chặn `DELETE` trên các bảng chứng từ đã ghi sổ.
- **Nhãn lưu trữ:** mỗi loại chứng từ có `retention_class`; mỗi bản ghi có `retention_until` = ngày cuối năm tài chính chứa nó + số năm.
- **File gốc:** XML hóa đơn điện tử có chữ ký số, PDF, ảnh chứng từ lưu trên object storage bật khóa chống ghi đè và xóa (Object Lock) đến `retention_until`.
- **Toàn vẹn:** mỗi chứng từ đã ghi sổ có mã băm SHA-256; job hằng tháng tính lại để phát hiện dữ liệu bị sửa ngầm.
- **Nóng và lạnh:** dữ liệu quá 2 năm chuyển sang partition lưu trữ trên ổ rẻ hơn, vẫn tra cứu và in được ngay trong ứng dụng.
- **In theo mẫu:** sổ kế toán và báo cáo tài chính của bất kỳ năm nào trong thời hạn đều xuất được PDF và Excel theo mẫu Thông tư 99.
- **Sao lưu:** khôi phục theo thời điểm (PITR) cộng bản sao lưu ở vùng khác; diễn tập khôi phục mỗi quý.

## 12.3 Tiêu hủy khi hết hạn

Hệ thống không tự xóa. Mỗi năm nó lập danh sách tài liệu đã qua `retention_until`, rồi đi theo thủ tục của NĐ 174/2016:

1. Người đại diện theo pháp luật quyết định thành lập hội đồng tiêu hủy (lãnh đạo, kế toán trưởng, đại diện bộ phận lưu trữ).
2. Hội đồng duyệt danh mục tài liệu tiêu hủy ngay trong hệ thống.
3. Hệ thống xóa dữ liệu và file trong danh mục, rồi sinh biên bản tiêu hủy ghi loại tài liệu, thời hạn lưu trữ, hình thức tiêu hủy, kết luận và chữ ký các thành viên. Biên bản này lưu vĩnh viễn.

## 12.4 Khi khách ngừng thuê

Doanh nghiệp vẫn phải giữ tài liệu đủ thời hạn dù không dùng MEP nữa, nên hệ thống phải:

- Xuất một gói lưu trữ đầy đủ: sổ sách và báo cáo tài chính các năm theo mẫu (PDF), dữ liệu gốc (CSV), XML hóa đơn, file đính kèm, kèm mục lục và mã băm từng file.
- Ghi rõ trong hợp đồng SaaS: giữ dữ liệu bao lâu sau khi ngừng thuê rồi mới xóa.
- Cân nhắc gói "chỉ đọc lưu trữ" giá thấp để khách cũ vẫn tra cứu đủ 10 năm mà không phải tự lưu.
