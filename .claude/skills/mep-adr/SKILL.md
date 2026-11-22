---
name: mep-adr
description: Viết Architecture Decision Record (ADR) cho MEP theo mẫu docs/adr/0000-template.md — đánh số tiếp, điền bối cảnh/quyết định/hệ quả bằng tiếng Việt, cập nhật bảng ADR trong docs/README.md, đồng bộ CLAUDE.md và .claude/rules nếu quy tắc đổi. Dùng khi chốt một quyết định kiến trúc hoặc kỹ thuật (đảo phụ thuộc với accounting, thêm module, kiểu khóa chính, biến phiên RLS, chế độ làm tròn, định dạng số chứng từ, lệch đặc tả, chọn thư viện/công nghệ), khi người dùng nói "viết ADR", "ghi quyết định", "chốt phương án", hoặc khi đổi/thay thế một ADR cũ. Không dùng cho ghi chú tiến độ (mep-phase).
argument-hint: "<tên quyết định>"
---

# Viết ADR

## Khi nào bắt buộc có ADR

- Đổi chiều phụ thuộc module, thêm module ngoài 11 module, đảo phụ thuộc với accounting (hệ quả ADR 0003).
- Chốt một mục trong "Điểm chưa chốt" của `.claude/CLAUDE.md`.
- Làm khác đặc tả hoặc khác một ADR đã chấp nhận.
- Đưa thêm hạ tầng/công nghệ (broker, cache, thư viện lớn), đổi nhánh Spring Boot.

## Các bước

1. Số tiếp theo: số lớn nhất trong `docs/adr/` + 1, 4 chữ số. Tên file `NNNN-<tom-tat-khong-dau>.md` (chữ thường, gạch nối, như các ADR có sẵn).
2. Chép cấu trúc `docs/adr/0000-template.md`:
   - **Trạng thái:** `Đề xuất` cho đến khi người dùng đồng ý; sau đó `Đã chấp nhận`.
   - **Ngày:** hôm nay, `YYYY-MM-DD`.
   - **Liên quan:** mục đặc tả (liên kết `../spec/NN-….md`), ADR khác.
   - **Bối cảnh:** vấn đề, ràng buộc (dẫn mục đặc tả/ADR), vì sao phải quyết bây giờ.
   - **Quyết định:** chọn gì, ngắn và cụ thể; tên bảng/lớp/cấu hình nếu có. Nêu ngắn các phương án đã loại và lý do.
   - **Hệ quả:** được gì, mất gì, phải làm thêm gì; điều kiện để xem lại.
3. Thêm một dòng vào bảng "Quyết định kiến trúc" trong `docs/README.md`.
4. Đồng bộ nơi khác nếu quyết định thay đổi quy tắc:
   - `CLAUDE.md` gốc (quy tắc, bẫy đã biết) và file tương ứng trong `.claude/rules/`;
   - `.claude/CLAUDE.md` — xóa mục khỏi "Điểm chưa chốt";
   - `docs/thuat-ngu.md` nếu có tên mới; skill/script liên quan (ví dụ khung trong `mep-migration/scripts/new-migration.mjs`).
5. Thay thế ADR cũ: không sửa nội dung ADR cũ, chỉ đổi trạng thái thành `Thay thế bởi ADR NNNN` và liên kết sang ADR mới.

## Văn phong

Tiếng Việt, câu ngắn, theo giọng các ADR 0001–0008. Một ADR một quyết định. Không chép lại đặc tả — dẫn mục.
