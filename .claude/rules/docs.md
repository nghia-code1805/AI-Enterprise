---
paths:
  - "docs/**"
  - "README.md"
  - "CLAUDE.md"
---

# Tài liệu: đặc tả, ADR, giai đoạn, thuật ngữ

- **Đặc tả** (`docs/spec/NN-*.md`): file docx ở thư mục gốc là bản gốc. Sửa một mục thì sửa cả docx, giữ nguyên số mục và tên file — skill `mep-spec-sync`. Code và tài liệu dẫn "mục N" theo số file.
- **ADR** (`docs/adr/`): chép `0000-template.md`, đánh số tiếp, thêm dòng vào bảng ADR trong `docs/README.md` — skill `mep-adr`. ADR đã chấp nhận không viết lại; đổi quyết định bằng ADR mới và sửa trạng thái ADR cũ thành "Thay thế bởi ADR NNNN".
- **Giai đoạn** (`docs/phases/<base|gdN>/README.md`; `base` là nền tảng kỹ thuật làm trước GĐ 0): đánh dấu `- [x]` chỉ khi việc đã xong và đã kiểm chứng (test qua); việc làm dở ghi vào bảng Nhật ký, không đánh dấu — skill `mep-phase`. Ngày ghi dạng `YYYY-MM-DD`.
- **Thuật ngữ** (`docs/thuat-ngu.md`): nguồn của tên lớp, bảng, mã sự kiện. Đổi tên trong code thì sửa ở đây trước.
- **Quy tắc trong `CLAUDE.md`** đổi theo ADR; khi sửa, cập nhật luôn file liên quan trong `.claude/rules/` để hai nơi không mâu thuẫn.
- Văn phong: tiếng Việt, câu ngắn, dùng đúng thuật ngữ trong `docs/thuat-ngu.md`; liên kết tương đối giữa các file trong repo.
