---
description: Tra cứu đặc tả MEP (docs/spec, ADR, thuật ngữ, giai đoạn) theo chủ đề và trả lời có dẫn mục
argument-hint: "<chủ đề hoặc câu hỏi, ví dụ: hạn mức công nợ>"
allowed-tools: Read, Grep, Glob
---

Trả lời câu hỏi về đặc tả MEP: `$ARGUMENTS`.

1. Tìm trong `docs/spec/*.md`, `docs/adr/*.md`, `docs/thuat-ngu.md`, `docs/phases/*/README.md` và `CLAUDE.md` (Grep theo từ khóa tiếng Việt có dấu và tên bảng/lớp tiếng Anh tương ứng trong `docs/thuat-ngu.md`).
2. Đọc các đoạn liên quan; ADR làm rõ hoặc thay đổi đặc tả thì theo ADR.
3. Trả lời ngắn gọn bằng tiếng Việt:
   - câu trả lời trực tiếp;
   - dẫn nguồn cho từng ý (`mục 10.4`, `ADR 0003`, `docs/thuat-ngu.md`) kèm liên kết tới file;
   - giai đoạn triển khai (mục 13 / `docs/phases`);
   - điểm đặc tả chưa nói rõ hoặc mâu thuẫn (nếu có) — nói thẳng là chưa có, không suy diễn thành quy định.
4. Không sửa file. Muốn sửa đặc tả → skill `mep-spec-sync`.
