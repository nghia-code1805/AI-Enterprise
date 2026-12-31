/** Phép tính trên ngày dạng `yyyy-MM-dd` của API. "Hôm nay" là ngày ở Việt Nam, không theo múi giờ của máy người dùng. */

const VIETNAM_OFFSET_MS = 7 * 60 * 60_000;
const ISO_DATE = /^\d{4}-\d{2}-\d{2}$/;

const utc = (date: string): Date => new Date(`${date}T00:00:00Z`);
const iso = (date: Date): string => date.toISOString().slice(0, 10);

export function vietnamToday(now = new Date()): string {
  return iso(new Date(now.getTime() + VIETNAM_OFFSET_MS));
}

/** Đúng dạng và có thật trên lịch (`2026-02-30` thì không). */
export function isIsoDate(text: string | undefined): text is string {
  if (text === undefined || !ISO_DATE.test(text)) {
    return false;
  }
  const date = utc(text);
  return !Number.isNaN(date.getTime()) && iso(date) === text;
}

/** Thời điểm bắt đầu một ngày ở Việt Nam, sau `date` một số ngày; để lọc cột giờ của lõi theo ngày. */
export function vietnamDayStart(date: string, daysAfter = 0): string {
  return new Date(utc(date).getTime() + daysAfter * 24 * 60 * 60_000 - VIETNAM_OFFSET_MS).toISOString();
}

export function dayBefore(date: string): string {
  return iso(new Date(utc(date).getTime() - 24 * 60 * 60_000));
}

/** Ngày đầu của tháng cách tháng chứa `date` một số tháng (`-1` là tháng trước). */
export function monthStart(date: string, offset = 0): string {
  const base = utc(date);
  return iso(new Date(Date.UTC(base.getUTCFullYear(), base.getUTCMonth() + offset, 1)));
}

/** Ngày cuối của tháng cách tháng chứa `date` một số tháng. */
export function monthEnd(date: string, offset = 0): string {
  const base = utc(date);
  return iso(new Date(Date.UTC(base.getUTCFullYear(), base.getUTCMonth() + offset + 1, 0)));
}

export interface DateRange {
  from: string;
  to: string;
}

/** Khoảng ngày mở sẵn của mọi danh sách chứng từ: từ đầu tháng trước tới cuối tháng này. */
export function recentRange(): DateRange {
  const today = vietnamToday();
  return { from: monthStart(today, -1), to: monthEnd(today) };
}

/** Mười hai tháng gần đây, tính cả tháng này. */
export function lastYear(): DateRange {
  const today = vietnamToday();
  return { from: monthStart(today, -11), to: monthEnd(today) };
}
