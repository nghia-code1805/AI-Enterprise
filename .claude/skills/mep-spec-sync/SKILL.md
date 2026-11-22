---
name: mep-spec-sync
description: Sửa đặc tả MEP sao cho bản Markdown docs/spec/NN-*.md và file gốc "Mô hình hệ thống doanh nghiệp sản xuất (MEP).docx" luôn khớp nhau — giữ số mục, bảng, hình; cập nhật mục lục docs/README.md và các nơi dẫn chiếu. Dùng khi người dùng muốn sửa, bổ sung, cập nhật đặc tả, ma trận hạch toán, tham số pháp lý, lộ trình, vai trò mẫu…, hoặc khi hook nhắc vừa sửa docs/spec. Không dùng cho ADR (mep-adr) hay nhật ký giai đoạn (mep-phase).
---

# Đồng bộ đặc tả Markdown ↔ docx

File docx ở thư mục gốc là **bản gốc**; `docs/spec/` là bản Markdown, mỗi file một mục, giữ nguyên số mục (mục N ↔ `NN-*.md`).

## Các bước

1. **Xác định phạm vi:** mục nào, đoạn/bảng nào. Thay đổi đặc tả có làm lệch code, ADR, `CLAUDE.md` hay `.claude/rules/` không? Nếu là thay đổi quyết định kiến trúc → cần thêm ADR (skill `mep-adr`).
2. **Sửa Markdown** trong `docs/spec/NN-*.md`. Giữ cấu trúc tiêu đề, bảng, công thức `math`; giữ phần "Nội dung hình" nếu sửa mục có hình.
3. **Sửa docx:**
   - Kiểm tra file không đang mở trong Word (có file khóa `~$…docx` ở thư mục gốc thì dừng, nhờ người dùng đóng Word).
   - Sao lưu docx vào thư mục scratchpad của phiên trước khi sửa.
   - Dùng skill `anthropic-skills:docx` để sửa đúng đoạn/bảng tương ứng, giữ định dạng (kiểu tiêu đề, bảng, đánh số). Máy dev chưa có `python-docx`; nếu cần cài thì hỏi người dùng trước.
   - Đọc lại docx sau khi sửa (trích văn bản đoạn đã sửa) để xác nhận khớp với Markdown.
4. **Cập nhật dẫn chiếu:** `docs/README.md` (mục lục, ngày đặc tả gốc nếu đổi), `docs/thuat-ngu.md`, Javadoc `package-info.java` nếu bảng/chức năng của module đổi, checklist `docs/phases` nếu phạm vi giai đoạn đổi.
5. **Báo lại** cho người dùng: đã sửa gì ở Markdown, ở docx, nơi nào khác bị ảnh hưởng, và việc còn phải làm (ví dụ code chưa theo kịp).

## Không làm

- Không đổi số mục hay tên file `docs/spec/` (code và tài liệu đang dẫn "mục N").
- Không sửa docx mà không sửa Markdown, hoặc ngược lại.
- Số liệu pháp lý (mục 8, 14): ghi nguồn văn bản; đánh dấu cần đối chiếu văn bản gốc nếu chưa kiểm chứng.
