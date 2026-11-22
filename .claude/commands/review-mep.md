---
description: Review thay đổi hiện tại theo quy tắc MEP bằng agent mep-rule-reviewer (thêm mep-accounting-expert nếu chạm hạch toán)
argument-hint: "[phạm vi: trống = thay đổi chưa commit | tên nhánh | commit | thư mục]"
allowed-tools: Bash(git status*), Bash(git diff*), Bash(git log*), Read, Grep, Glob, Agent
---

Review thay đổi trong repo MEP. Phạm vi: `$ARGUMENTS` (trống = mọi thay đổi chưa commit, kể cả file mới).

1. Xác định phạm vi: `git status --short` và `git diff --stat` (hoặc diff theo nhánh/commit được chỉ định). Không có thay đổi thì báo và dừng.
2. Giao agent `mep-rule-reviewer` soát phạm vi đó, truyền danh sách file thay đổi.
3. Nếu thay đổi chạm `vn/mep/accounting/`, gói `events`, migration `acc/`, hoặc tính lương/giá thành: giao song song agent `mep-accounting-expert` kiểm tra tính đúng của hạch toán (tài khoản, Nợ = Có, đối tượng chi tiết) trong phạm vi đó.
4. Gộp kết quả thành một bảng phát hiện duy nhất (Chặn → Nên sửa → Gợi ý), bỏ trùng lặp, giữ vị trí `file:dòng` và nguồn quy tắc.
5. Không tự sửa. Hỏi người dùng muốn sửa mục nào; nếu đồng ý, sửa rồi chạy `/verify`.
