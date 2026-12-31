const MIB = 1024 * 1024;

export type SheetFormat = 'XLSX' | 'CSV';

const CONTENT_TYPES: Readonly<Record<SheetFormat, string>> = {
  XLSX: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  CSV: 'text/csv',
};

function formatOf(fileName: string): SheetFormat | null {
  const name = fileName.toLowerCase();
  return name.endsWith('.xlsx') ? 'XLSX' : name.endsWith('.csv') ? 'CSV' : null;
}

/** Kiểu nội dung gửi lõi, theo đuôi tệp: kiểu trình duyệt tự đoán cho tệp CSV khác nhau giữa các máy. */
export const sheetContentType = (fileName: string): string => CONTENT_TYPES[formatOf(fileName) ?? 'CSV'];

/** Vì sao chưa gửi được bảng tính này, xét ngay ở trình duyệt; `null` là gửi được. */
export function refuseSheet(file: File, maxMib: number): string | null {
  if (formatOf(file.name) === null) {
    return file.name.toLowerCase().endsWith('.xls')
      ? 'Tệp .xls là dạng cũ của Excel. Hãy mở tệp, chọn Lưu thành, chọn dạng .xlsx rồi nạp lại.'
      : 'Chỉ nhận tệp Excel (.xlsx) hoặc CSV (.csv).';
  }
  return file.size > maxMib * MIB ? `Tệp lớn hơn ${String(maxMib)} MB. Hãy chia thành nhiều tệp nhỏ hơn.` : null;
}

export const UNREADABLE_FILE =
  'Không đọc được tệp. Có thể tệp vừa bị sửa hoặc đang bị khóa: hãy lưu, đóng tệp rồi chọn lại.';
