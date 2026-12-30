# Việc tồn sau GĐ 5

Lập 2026-12-26, khi phần code của GĐ 5 xong. Gom từ checklist các giai đoạn, mục "Chưa làm" của `CLAUDE.md`, mục "Điểm chưa chốt" của `.claude/CLAUDE.md`, ADR và các bản thiết kế. Làm xong việc nào thì đánh dấu ở đây và ghi nhật ký ở giai đoạn tương ứng.

**Hiện trạng:** lõi có 617 đường API cho đủ 12 phân hệ. `mep-web` có khung, đăng nhập và bộ thành phần dùng chung, nhưng cả 12 phân hệ mới có trang chủ trống. Chưa có kết nối ngoài nào thật.

## Thứ tự

Người dùng chọn theo thứ tự này ngày 2026-12-26: nghiệp vụ còn thiếu (B1) trước, rồi giao diện.

| Thứ tự | Nhóm | Vì sao ở vị trí này | Cần từ bên ngoài |
|---|---|---|---|
| 1 | [A. Đối chiếu với người trong nghề](#a-đối-chiếu-với-người-trong-nghề) | Câu trả lời có thể đổi cách tính; biết trước khi làm màn hình thì đỡ sửa hai lần | Kế toán, nhân sự, xưởng, kho |
| 2 | [B. Nghiệp vụ còn thiếu](#b-nghiệp-vụ-còn-thiếu), phần B1 | Ít việc, nhưng thiếu thì người dùng thật phải lách bằng phiếu kế toán | Không |
| 3 | [C. Giao diện nghiệp vụ](#c-giao-diện-nghiệp-vụ) | Khối việc lớn nhất; chưa có thì chưa ai dùng được hệ thống | Không |
| 4 | [D. Kết nối thật](#d-kết-nối-thật) | Phải có hợp đồng; nên bắt đầu hỏi nhà cung cấp từ bây giờ | Nhà cung cấp, ngân hàng |
| 5 | [E. Chuẩn bị chạy thật](#e-chuẩn-bị-chạy-thật) | Làm ngay trước khách đầu tiên | Máy chủ, giấy phép |
| 6 | [F. Lưu trữ và kiểm soát](#f-lưu-trữ-và-kiểm-soát) | Luật đòi, nhưng chỉ cần khi đã có dữ liệu thật | Kế toán |
| 7 | [B2](#b2-làm-khi-khách-cần), [G](#g-nợ-kỹ-thuật), [H](#h-chờ-tín-hiệu) | Làm xen kẽ hoặc khi có nhu cầu | Không |

A và D chạy song song được với B và C, vì phần lớn là chờ người khác trả lời.

## A. Đối chiếu với người trong nghề

Các chỗ đánh dấu **[CM]** trong tài liệu (khoảng 150 chỗ, nhiều chỗ nhắc lại cùng một điểm).

- [ ] **Kế toán:** ngoại tệ, tỷ giá và 413 ([ADR 0041](../adr/0041-ngoai-te-ty-gia-va-danh-gia-lai-acc-fx.md)); kết chuyển ([0042](../adr/0042-ket-chuyen-xac-dinh-ket-qua-acc-close.md)); báo cáo tài chính ([0043](../adr/0043-bao-cao-tai-chinh-tt99.md)); hạch toán mua hàng qua 3388 ([0048](../adr/0048-hach-toan-mua-ban-hang.md)); giá thành ([0052](../adr/0052-gia-thanh-theo-lenh.md)); mẫu sổ và Điều 12, 13 TT99 ([thiết kế GĐ 5](gd5/thiet-ke.md) mục 10)
- [ ] **Nhân sự, tiền lương:** hợp đồng ([0056](../adr/0056-hop-dong-lao-dong-va-du-lieu-ca-nhan.md)), khoản lương ([0057](../adr/0057-khoan-luong-co-cong-thuc.md)), bảng lương ([0058](../adr/0058-bang-luong-theo-thang.md)), công từ lượt quẹt ([0062](../adr/0062-cham-cong-tu-luot-quet-the.md))
- [ ] **Người phụ trách xưởng:** TK-86, 87, 90, 94, 95 ([lát 6](gd5/thiet-ke-lat-6.md)); TK-101, 105, 106, 107 ([lát 7](gd5/thiet-ke-lat-7.md))
- [ ] **Thủ kho:** TK-67, TK-77 ([lát 5](gd5/thiet-ke-lat-5.md))

## B. Nghiệp vụ còn thiếu

### B1. Nên có trước khi dùng thật

Bản yêu cầu và các điểm cần chốt: [bo-sung/yeu-cau.md](bo-sung/yeu-cau.md).

- [x] Đảo phiếu thu, phiếu chi, phiếu chi lương (bổ sung lát 1)
- [x] Đảo hóa đơn mua (bổ sung lát 2)
- [x] Hàng trả lại nhà cung cấp (bổ sung lát 2)
- [x] Trả lại tiền cho khách bằng phiếu chi (bổ sung lát 3)
- [x] Hủy hóa đơn bán bị từ chối phát hành; hóa đơn thay thế (NĐ 254/2026, TT 91/2026) (bổ sung lát 3)
- [x] Thanh lý, nhượng bán tài sản cố định; đảo chứng từ ghi tăng tài sản và ghi nhận chi phí 242 (bổ sung lát 4)
- [x] Nộp thuế GTGT bằng phiếu chi; tính thuế TNDN (bổ sung lát 5)
- [x] Chuyển 4212 sang 4211 đầu năm (bổ sung lát 5)
- [x] Chi phí mua hàng (vận chuyển, bốc dỡ) cộng vào giá trị tồn (bổ sung lát 2)
- [x] Hủy tạm ứng lương đã duyệt

### B2. Làm khi khách cần

- [ ] **Kế toán:** quỹ, công nợ, hóa đơn bằng ngoại tệ; số dư đầu kỳ ngoại tệ; thuyết minh B09; lưu chuyển tiền tệ gián tiếp; báo cáo và kê khai theo đơn vị phụ thuộc; tờ khai và hoàn thuế; GTGT hàng nhập khẩu (33312); sổ kho, sổ tài sản, sổ ngoại tệ; thẻ tài sản 212, 217
- [ ] **Mua bán:** bán dịch vụ; nhóm khách hàng; giữ bù khi hàng về; hóa đơn mua lẫn hàng hóa với dịch vụ; sửa đơn đã duyệt; gửi yêu cầu báo giá qua email; CRM; đánh giá nhà cung cấp
- [ ] **Sản xuất, chất lượng:** thuê gia công ngoài; giờ chuẩn bị máy, gối đầu, nhiều máy một công đoạn; tự xếp lại lịch; MRP xét năng lực; kiểm tra theo số lô; chi phí chất lượng; duyệt thay đổi BOM
- [ ] **Nhân sự:** tổng hợp thuế theo pháp nhân; nối số hoàn hoặc thu thêm thuế với số phải nộp; nhân viên tự xem phiếu lương trên mạng
- [ ] **Báo cáo:** tối ưu hai báo cáo đang sát hạn 2 giây với 100.000 dòng

## C. Giao diện nghiệp vụ

Bản yêu cầu và các điểm cần chốt: [giao-dien/yeu-cau.md](giao-dien/yeu-cau.md).

Mỗi đợt là một luồng dùng được từ đầu tới cuối. Đợt sau dùng lại màn hình danh sách, phiếu, duyệt của đợt trước.

- [x] **C1. Nền và quản trị:** mẫu danh sách, phiếu, hàng chờ duyệt, đăng nhập hai lớp; người dùng, vai trò, luồng duyệt; dữ liệu chủ; nhập tệp Excel
- [ ] **C2. Mua, bán, kho:** từ đề nghị mua tới nhập kho và hóa đơn mua; từ báo giá tới giao hàng và hóa đơn bán; kiểm kê
- [ ] **C3. Kế toán và tiền:** thu chi, công nợ, sao kê, chuyển tiền, các chứng từ cuối tháng, khóa kỳ, sổ và báo cáo tài chính
- [ ] **C4. Sản xuất và chất lượng:** định mức, lệnh, MRP, lịch xưởng, phiếu báo, kiểm tra, giá thành; **màn hình trạm xưởng** trên máy tính bảng; bảo trì
- [ ] **C5. Nhân sự và lương:** hồ sơ, hợp đồng, chấm công, bảng lương, chi lương
- [ ] **C6. Báo cáo quản trị** và trang tổng quan

## D. Kết nối thật

- [ ] **Hóa đơn điện tử:** chọn nhà cung cấp, loại hóa đơn có mã hay không mã, nơi lưu XML chống ghi đè ([ADR 0049](../adr/0049-hoa-don-dien-tu-va-cong-tich-hop.md)). **Chưa có thì gateway không khởi động được ở môi trường thật**
- [ ] **Ngân hàng:** tệp mẫu thật của từng ngân hàng cho chuyển lô và chi lương; lấy sao kê, gửi lệnh qua API khi có hợp đồng
- [ ] **Máy chấm công:** nối máy của một hãng cụ thể
- [ ] **Cổng BHXH:** chưa làm phần nào

## E. Chuẩn bị chạy thật

- [ ] Đẩy mã lên GitHub, chạy CI và gộp `gd5-lat-0` vào `main`; tìm nguyên nhân `OutboxStoreIT` từng đỏ chập chờn
- [ ] Realm Keycloak cho môi trường thật: HTTPS, không người dùng mẫu, không `mep-dev-cli`; bí mật lấy từ kho bí mật
- [ ] Kênh nhận cảnh báo (Alertmanager), người trực
- [ ] Giấy phép PrimeUI cho production
- [ ] Sao lưu và diễn tập khôi phục PostgreSQL; bản sao đọc ở máy khác (mới thử trên một máy)
- [ ] Đo tải nặng hơn với dữ liệu lớn, trên máy giống thật
- [ ] Quét bảo mật HawkScan: tài khoản đang trả lỗi 402, chưa quét được lần nào từ GĐ 5
- [ ] Danh sách việc làm tay cho tenant tạo từ trước ([trien-khai.md](../ops/trien-khai.md)); không cần nếu khách đầu tiên tạo mới

## F. Lưu trữ và kiểm soát

- [ ] Gói lưu trữ khi khách ngừng thuê; thủ tục tiêu hủy khi hết hạn lưu ([mục 12](../spec/12-luu-tru.md))
- [ ] Ký và lưu bản báo cáo tài chính, sổ kế toán điện tử
- [ ] Báo cáo rà soát quyền hằng quý; cảnh báo chứng từ lùi ngày ([mục 10.5](../spec/10-phan-quyen.md))
- [ ] Màn hình xem nhật ký thay đổi (người dùng, vai trò, danh mục): cần chốt ai xem được dữ liệu cá nhân nằm trong nhật ký (TK-257)

## G. Nợ kỹ thuật

- [ ] Các việc review hoãn từ base: [GĐ 0, "Việc chuyển từ M8"](gd0/README.md#việc-chuyển-từ-m8-tài-liệu)
- [ ] Vẽ lại hai hình của đặc tả cho có Keycloak (`deployment.png`, `roadmap.png`, cả trong docx)
- [ ] Rút gọn `CLAUDE.md`: đã rất dài, và vài mục "Chưa làm" đã cũ (ví dụ nạp thẻ tài sản đầu kỳ, công cụ dụng cụ từ kho, đóng hóa đơn tài sản bằng phiếu chi, 621/622/627 trong điều kiện khóa kỳ đều đã làm)

## H. Chờ tín hiệu

- [ ] Tách module thành dịch vụ riêng: chỉ khi đo được ([mục 9.6](../spec/09-kien-truc.md))
- [ ] shopfloor-edge khi mất mạng, thu dữ liệu máy: khi có xưởng cần
- [ ] Bật luồng ảo: khi tải cao hơn hoặc nâng JDK 24
