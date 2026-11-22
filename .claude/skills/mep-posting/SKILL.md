---
name: mep-posting
description: Thêm hoặc sửa luồng hạch toán tự động của MEP theo Thông tư 99 — sự kiện nghiệp vụ (SAL-DLV, SAL-INV, PUR-GR, MFG-ISS, HR-PAY, FIN-RCV…) ghi vào outbox, bộ hạch toán ở core-worker áp acc.posting_rule, kiểm tra Nợ = Có và kỳ còn mở, sự kiện lỗi, bút toán đảo, công nợ mở, bút toán cuối kỳ (ACC-DEP, ACC-VAT, ACC-CLOSE, MFG-CLOSE). Dùng khi làm bất kỳ việc gì sinh bút toán, khi người dùng nói "hạch toán", "bút toán", "posting rule", "ghi sổ", "sổ cái", "Nợ/Có", "tài khoản 131/331/632…", "khóa sổ", hoặc thêm mã sự kiện mới. Không dùng cho phiếu kế toán nhập tay thuần (đó là chứng từ — mep-document).
---

# Hạch toán qua sự kiện và posting rule

Nguồn: mục 6 (ma trận hạch toán + quy tắc mẫu), mục 7 (giá thành), ADR 0002 (outbox), ADR 0003 (posting rule), bảng mã sự kiện trong `docs/thuat-ngu.md`, `.claude/rules/accounting.md`. Câu hỏi chuyên môn hoặc cần bút toán mẫu tính tay → agent `mep-accounting-expert`.

## Luồng

1. Module nghiệp vụ duyệt chứng từ → ghi chứng từ + một dòng `plt.outbox_event` (mã sự kiện, payload) trong **cùng transaction**. Phiếu kho của SAL-DLV, PUR-GR, MFG-ISS, MFG-RCV vẫn do inventory ghi qua `InventoryApi`; module nghiệp vụ phát sự kiện của mình.
2. core-worker (`@Profile("worker")`) lấy sự kiện bằng `SELECT … FOR UPDATE SKIP LOCKED`, quét mỗi 2–5 giây.
3. Tìm `acc.posting_rule` của tenant cho mã sự kiện → dựng các dòng Nợ/Có từ biểu thức trỏ tới trường của payload (tài khoản của khách hàng, mặt hàng, mã thuế… tra qua `MasterDataApi`).
4. Kiểm tra tổng Nợ = tổng Có và kỳ của **ngày chứng từ** còn mở → ghi `acc.journal_entry/journal_line`, cập nhật `acc.open_item` nếu có, đánh dấu sự kiện đã xử lý — **cùng một transaction**.
5. Lỗi (thiếu quy tắc, kỳ đã khóa, lệch Nợ/Có) → sự kiện sang trạng thái lỗi cho kế toán xử lý; nghiệp vụ không bị chặn.

## Thêm một mã sự kiện — danh sách việc

- [ ] Mã và Nợ/Có có trong mục 6; nếu chưa có → hỏi người dùng/agent `mep-accounting-expert`, cập nhật đặc tả (skill `mep-spec-sync`).
- [ ] Record trong `vn.mep.<module>.events`, tên theo `docs/thuat-ngu.md`; Javadoc ghi mã + Nợ/Có.
- [ ] Payload đủ trường mà posting rule tham chiếu: `tenantId`, id + số chứng từ, ngày chứng từ, id đối tượng (khách hàng, nhà cung cấp, mặt hàng, trung tâm chi phí, lệnh sản xuất, bộ phận), số tiền.
- [ ] Số tiền trong payload JSON giữ chính xác: field `BigDecimal`, đọc lại bằng `BigDecimal` (hoặc ghi dạng chuỗi) — không qua `double`.
- [ ] Quy tắc mặc định TT99 nạp cho tenant mới (migration `acc` hoặc dữ liệu mẫu khi tạo tenant), tenant sửa được.
- [ ] Không dùng TK 611, 631.
- [ ] Cập nhật bảng mã sự kiện trong `docs/thuat-ngu.md` và Javadoc `package-info.java` của gói events.
- [ ] Test (bên dưới).

## Quy tắc mẫu (mục 6)

```yaml
event: SAL-INV
lines:
  - debit:  "${customer.receivableAccount}"   # mặc định 131
    amount: "${invoice.totalWithTax}"
    dims:   [customer, invoice]
  - credit: "${line.item.revenueAccount}"     # mặc định 511
    amount: "${line.amountBeforeTax}"
    dims:   [item, costCenter]
  - credit: "${line.taxCode.outputAccount}"   # mặc định 3331
    amount: "${line.taxAmount}"
```

Cú pháp biểu thức và cách lưu `acc.posting_rule` chốt khi làm bộ hạch toán ở GĐ 1; giữ ví dụ này làm hợp đồng tối thiểu.

## Ví dụ kiểm tra tính tay

Hóa đơn bán 10 ghế G01 × 1.000.000 đ, thuế GTGT 10% (thuế suất lấy theo mã thuế/tham số, không viết cứng):

| TK | Nợ | Có |
|---|---:|---:|
| 131 (khách hàng) | 11.000.000 | |
| 511 (G01) | | 10.000.000 |
| 3331 | | 1.000.000 |
| **Cộng** | **11.000.000** | **11.000.000** |

Đồng thời sinh một dòng `acc.open_item` 11.000.000 cho hóa đơn; FIN-RCV sau đó đóng dòng này.

## Test bắt buộc

- Từng mã sự kiện: bút toán đúng tài khoản + đối tượng theo mục 6, số khớp bảng tính tay, Nợ = Có (`isEqualByComparingTo`).
- Kỳ đã khóa → sự kiện lỗi, không có bút toán; thiếu quy tắc → sự kiện lỗi.
- Cùng sự kiện xử lý hai lần (worker chạy lại) → chỉ một bút toán.
- Hai worker chạy song song không lấy trùng sự kiện (`SKIP LOCKED`, Testcontainers).
- Khóa kỳ bị từ chối khi còn sự kiện chờ/lỗi của kỳ đó.
- Bút toán đảo: số đảo dấu/đổi bên, tham chiếu bút toán gốc; không có thao tác sửa/xóa bút toán.
