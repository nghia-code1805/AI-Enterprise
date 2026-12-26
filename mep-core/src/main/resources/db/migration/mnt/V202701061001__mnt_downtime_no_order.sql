-- Lý do dừng "không có việc" (GĐ 5 lát 6a, TK-95): không trừ vào khả dụng, như bảo trì có kế hoạch.

alter table mnt.downtime drop constraint downtime_reason_check;
alter table mnt.downtime add constraint downtime_reason_check
    check (reason in ('BREAKDOWN', 'SETUP', 'NO_MATERIAL', 'NO_OPERATOR', 'NO_ORDER', 'OTHER', 'MAINTENANCE'));
