-- Giờ mất giữ bốn chữ số lẻ nên 10 phút là 0,1667 giờ, lớn hơn 10 phút một chút: so với số giờ đồng hồ đã làm tròn cùng cách.
alter table mnt.downtime drop constraint downtime_lost_ck;
alter table mnt.downtime add constraint downtime_lost_ck
    check (lost_hours <= round((extract(epoch from ended_at - started_at) / 3600)::numeric, 4));
