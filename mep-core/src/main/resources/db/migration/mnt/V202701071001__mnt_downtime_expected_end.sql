-- Dự kiến máy chạy lại (GĐ 5 lát 6b, thiết kế lát 6 mục 4.4): lịch xưởng không xếp việc vào máy trước giờ này.

alter table mnt.downtime add column expected_end_at timestamptz;
alter table mnt.downtime add constraint downtime_expected_ck check (expected_end_at > started_at);
comment on column mnt.downtime.expected_end_at is 'Dự kiến máy chạy lại, không bắt buộc; trống thì lịch xưởng coi là dừng hết ngày xếp';
