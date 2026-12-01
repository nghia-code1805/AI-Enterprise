import { TestBed } from '@angular/core/testing';
import { PrimeNG } from 'primeng/config';
import { PRIMENG_VI } from './primeng-vi';

/** Bản dịch mặc định (tiếng Anh) của PrimeNG 22, lấy khi chưa ai ghi đè. */
function defaultTranslation(): Record<string, unknown> {
  return TestBed.runInInjectionContext(() => TestBed.inject(PrimeNG).translation) as Record<string, unknown>;
}

describe('PRIMENG_VI', () => {
  it('có mọi khóa cấp một của bản dịch mặc định PrimeNG 22', () => {
    const defaults = Object.keys(defaultTranslation());
    // Phòng bản mặc định trống làm phép kiểm "chứa" thành vô nghĩa.
    expect(defaults.length).toBeGreaterThan(60);
    const missing = defaults.filter((key) => !(key in PRIMENG_VI));
    expect(missing).toEqual([]);
  });

  it('có mọi khóa của nhóm aria', () => {
    const defaults = Object.keys((defaultTranslation()['aria'] ?? {}) as object);
    expect(defaults.length).toBeGreaterThan(40);
    const missing = defaults.filter((key) => !(key in (PRIMENG_VI.aria ?? {})));
    expect(missing).toEqual([]);
  });

  it('không có khóa lạ so với bản mặc định (gõ nhầm tên khóa sẽ bị PrimeNG bỏ qua)', () => {
    const defaults = defaultTranslation();
    const unknown = Object.keys(PRIMENG_VI).filter((key) => !(key in defaults));
    expect(unknown).toEqual([]);
    const ariaDefaults = (defaults['aria'] ?? {}) as Record<string, unknown>;
    const unknownAria = Object.keys(PRIMENG_VI.aria ?? {}).filter((key) => !(key in ariaDefaults));
    expect(unknownAria).toEqual([]);
  });

  it('mọi giá trị chuỗi đã dịch (khác bản tiếng Anh) trừ ngoại lệ có chủ ý', () => {
    // Các giá trị giống tiếng Anh vì là ký hiệu hoặc mẫu giữ chỗ.
    const intentionallySame = new Set([
      'fileSizeTypes',
      'pageLabel',
      'slideNumber',
      'selectionMessage',
      'stars',
      'dateFormat',
      'firstDayOfWeek',
      'dayNamesMin',
      'monthNamesShort',
    ]);
    const defaults = defaultTranslation();
    const same = Object.entries(PRIMENG_VI)
      .filter(([key, value]) => typeof value === 'string' && value === defaults[key] && !intentionallySame.has(key))
      .map(([key]) => key);
    expect(same).toEqual([]);
  });

  it('mảng tên ngày đúng độ dài 7, bắt đầu từ Chủ nhật (như PrimeNG), tên tiếng Việt', () => {
    expect(PRIMENG_VI.dayNames).toEqual(['Chủ nhật', 'Thứ hai', 'Thứ ba', 'Thứ tư', 'Thứ năm', 'Thứ sáu', 'Thứ bảy']);
    expect(PRIMENG_VI.dayNamesShort).toEqual(['CN', 'T2', 'T3', 'T4', 'T5', 'T6', 'T7']);
    expect(PRIMENG_VI.dayNamesMin).toEqual(['CN', 'T2', 'T3', 'T4', 'T5', 'T6', 'T7']);
  });

  it('mảng tên tháng đúng độ dài 12', () => {
    expect(PRIMENG_VI.monthNames).toHaveLength(12);
    expect(PRIMENG_VI.monthNamesShort).toHaveLength(12);
    expect(PRIMENG_VI.monthNames?.[0]).toBe('Tháng một');
    expect(PRIMENG_VI.monthNames?.[11]).toBe('Tháng mười hai');
    expect(PRIMENG_VI.monthNamesShort?.[0]).toBe('Th1');
    expect(PRIMENG_VI.monthNamesShort?.[11]).toBe('Th12');
    expect(new Set(PRIMENG_VI.monthNames).size).toBe(12);
  });

  it('tuần bắt đầu thứ hai, ngày theo dd/mm/yy', () => {
    expect(PRIMENG_VI.firstDayOfWeek).toBe(1);
    expect(PRIMENG_VI.dateFormat).toBe('dd/mm/yy');
  });

  it('nút chung bằng tiếng Việt', () => {
    expect(PRIMENG_VI.accept).toBe('Đồng ý');
    expect(PRIMENG_VI.reject).toBe('Không');
    expect(PRIMENG_VI.cancel).toBe('Hủy');
    expect(PRIMENG_VI.clear).toBe('Xóa');
    expect(PRIMENG_VI.apply).toBe('Áp dụng');
    expect(PRIMENG_VI.today).toBe('Hôm nay');
    expect(PRIMENG_VI.emptyMessage).toBe('Không có dữ liệu');
    expect(PRIMENG_VI.aria?.close).toBe('Đóng');
  });

  it('đơn vị dung lượng đủ chín mốc như bản mặc định', () => {
    expect(PRIMENG_VI.fileSizeTypes).toEqual(['B', 'KB', 'MB', 'GB', 'TB', 'PB', 'EB', 'ZB', 'YB']);
  });

  it('mẫu giữ chỗ của PrimeNG còn nguyên ({0}, {star}, {page}, {slideNumber})', () => {
    expect(PRIMENG_VI.selectionMessage).toContain('{0}');
    expect(PRIMENG_VI.aria?.stars).toContain('{star}');
    expect(PRIMENG_VI.aria?.pageLabel).toContain('{page}');
    expect(PRIMENG_VI.aria?.slideNumber).toContain('{slideNumber}');
  });
});
