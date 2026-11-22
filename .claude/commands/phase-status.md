---
description: Tóm tắt tiến độ base và các giai đoạn GĐ 0–5 từ docs/phases — việc đã xong, việc kế tiếp, cổng kiểm tra
argument-hint: "[base|gdN]  (trống = mọi giai đoạn)"
allowed-tools: Read, Grep, Glob, Bash(git log*), Bash(git status*)
---

Đọc `docs/phases/base/README.md` và `docs/phases/gd*/README.md` (chỉ `$ARGUMENTS` nếu có) và báo cáo tiến độ, không sửa file nào.

1. Bảng tổng quan:

   | Giai đoạn (base, GĐ) | Tên | Trạng thái | Việc chính | Cổng kiểm tra | Nhật ký gần nhất |
   |---|---|---|---|---|---|

   Cột việc chính và cổng dạng `đã xong/tổng`.
2. Giai đoạn đang làm (giai đoạn đầu tiên còn việc hoặc cổng chưa xong):
   - các việc chưa xong, đánh dấu việc nào đã có dấu vết trong code/migration (Grep tên bảng theo `docs/thuat-ngu.md`) hoặc trong `git status`;
   - cổng kiểm tra còn thiếu gì, có bộ số liệu mẫu ở `docs/phases/<base|gdN>/data/` chưa;
   - "Quyết định cần chốt" ghi trong checklist (nếu có) và mục "Điểm chưa chốt" của `.claude/CLAUDE.md` liên quan.
3. Cảnh báo bất thường: việc của giai đoạn sau đã làm khi giai đoạn trước chưa qua cổng; mục đã đánh dấu xong nhưng không thấy code/test tương ứng; Nhật ký trống dù đã có code.
4. Đề xuất 1–3 việc nên làm tiếp (gợi ý dùng skill `mep-feature`).
