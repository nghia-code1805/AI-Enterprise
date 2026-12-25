import { MODULE_CATALOG } from './app.modules';

describe('MODULE_CATALOG', () => {
  it('đủ 12 phân hệ của đặc tả với nhãn tiếng Việt', () => {
    expect(MODULE_CATALOG.map((m) => [m.code, m.label])).toEqual([
      ['platform', 'Quản trị hệ thống'],
      ['masterdata', 'Danh mục'],
      ['accounting', 'Kế toán'],
      ['finance', 'Tài chính'],
      ['sales', 'Bán hàng'],
      ['purchasing', 'Mua hàng'],
      ['inventory', 'Kho'],
      ['manufacturing', 'Sản xuất'],
      ['quality', 'Chất lượng'],
      ['hr', 'Nhân sự'],
      ['reporting', 'Báo cáo'],
      ['maintenance', 'Bảo trì'],
    ]);
  });

  it('giai đoạn theo bảng module của CLAUDE.md', () => {
    expect(Object.fromEntries(MODULE_CATALOG.map((m) => [m.code, m.phase]))).toEqual({
      platform: 0,
      masterdata: 0,
      accounting: 1,
      finance: 1,
      sales: 2,
      purchasing: 2,
      inventory: 2,
      manufacturing: 3,
      quality: 3,
      hr: 4,
      reporting: 5,
      maintenance: 5,
    });
  });

  it('mã duy nhất, chỉ chữ thường (dùng làm đường dẫn và tiền tố quyền), có biểu tượng primeicons', () => {
    expect(new Set(MODULE_CATALOG.map((m) => m.code)).size).toBe(MODULE_CATALOG.length);
    for (const item of MODULE_CATALOG) {
      expect(item.code).toMatch(/^[a-z]+$/);
      expect(item.icon).toMatch(/^pi pi-[a-z-]+$/);
    }
  });
});
