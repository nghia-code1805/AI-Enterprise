---
paths:
  - "mep-core/src/main/java/vn/mep/accounting/**"
  - "mep-core/src/main/java/vn/mep/*/events/**"
  - "mep-core/src/main/resources/db/migration/acc/**"
  - "mep-core/src/test/java/vn/mep/accounting/**"
---

# Kế toán và sự kiện hạch toán (TT99)

Nguồn: mục 6 (ma trận hạch toán), mục 7 (giá thành), mục 12 (lưu trữ), ADR 0002, ADR 0003, bảng mã sự kiện trong `docs/thuat-ngu.md`. Quy trình thêm một sự kiện: skill `mep-posting`. Cần ý kiến chuyên môn kế toán: agent `mep-accounting-expert`.

## Bộ hạch toán

- Chỉ `accounting` ghi `acc.journal_entry/journal_line`. Đầu vào là sự kiện trong `plt.outbox_event`; ánh xạ sự kiện → bút toán lấy từ `acc.posting_rule` của tenant, không viết cứng số tài khoản trong code.
- Trước khi ghi: tổng Nợ = tổng Có (so sánh `compareTo`, scale 0 với VND) và kỳ của **ngày chứng từ** còn mở.
- Ghi bút toán và đánh dấu sự kiện đã xử lý trong cùng transaction. Nên có ràng buộc duy nhất theo sự kiện nguồn để một sự kiện không thể sinh hai bút toán kể cả khi worker chạy lại.
- Thiếu quy tắc, kỳ đã khóa, Nợ ≠ Có → sự kiện chuyển trạng thái lỗi cho kế toán xử lý; không ném lỗi ngược về module nghiệp vụ, không chặn kho hay bán hàng.
- Chỉ khóa kỳ khi outbox không còn sự kiện chờ hoặc lỗi thuộc kỳ đó.

## Sổ sách

- Bút toán đã ghi không sửa, không xóa — chỉ bút toán đảo có tham chiếu bút toán gốc (`reversal_of_id`, duy nhất). Mọi nguồn (phiếu kế toán, bộ hạch toán, số dư đầu kỳ, kết chuyển) ghi qua `GeneralLedger.post` trong transaction của người gọi; không `insert` thẳng vào `acc.journal_entry` ở chỗ khác (ADR 0032). Bộ hạch toán ghi `source_type = EVENT` kèm `source_event_id` (chỉ mục duy nhất chặn ghi trùng) và cài thêm một bean `PeriodCloseCheck` để khóa kỳ chờ sự kiện chờ/lỗi của kỳ.
- Công nợ theo từng hóa đơn (`acc.open_item`); thu/trả tiền đóng dòng công nợ mở; bù trừ ACC-NET chỉ cho cặp đã liên kết trong `md.customer_supplier_link` (ADR 0008).
- Không dùng TK 611, 631 (TT99 đã bỏ); chỉ kê khai thường xuyên. TK 242 theo TT99 là "Chi phí chờ phân bổ".
- Hệ thống tài khoản: danh mục TT99 (`acc.system_account`, Phụ lục II: 71 tài khoản cấp 1 và các cấp con) + tài khoản chi tiết của tenant mở dưới tài khoản **lá** của danh mục (ADR 0029). Posting rule và bút toán trỏ số hiệu ở cấp 2–4 của danh mục hoặc tài khoản chi tiết; công nợ theo khách hàng, nhà cung cấp, lệnh sản xuất, thẻ TSCĐ, mặt hàng theo dõi theo đối tượng, không mở tài khoản.
- Thứ tự chạy cuối kỳ và công thức giá thành theo mục 7; MFG-CLOSE, ACC-DEP, ACC-ALLOC, ACC-VAT, ACC-FX, ACC-CLOSE do chính accounting sinh.
- Sổ, chứng từ ghi sổ, báo cáo tài chính: nhãn lưu trữ `R10` (mục 12.1).

## Record sự kiện (`vn.mep.<module>.events`)

- Record bất biến, tên theo cột "Record (dự kiến)" của `docs/thuat-ngu.md`; Javadoc ghi mã sự kiện (ví dụ `SAL-INV`) và dẫn mục 6.
- Mang đủ dữ liệu để posting rule tham chiếu: `tenantId`, id và số chứng từ, ngày chứng từ, id đối tượng (khách hàng, mặt hàng, trung tâm chi phí, lệnh sản xuất…), số tiền `BigDecimal`. Chỉ id, không mang entity.
- Thêm/đổi mã sự kiện: cập nhật bảng trong `docs/thuat-ngu.md` và Javadoc `package-info.java` của gói events.
