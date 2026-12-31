import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import type { DutyExceptionEntry, Entry } from '@api/generated';
import { pageOf } from '@core/testing/forms';
import { Screen } from '@core/testing/screen';
import { provideMepUi } from '@ui';
import { PLATFORM_ROUTES } from '../platform.routes';

const entry = (extra: Partial<Entry> = {}): Entry => ({
  id: 'e1',
  documentType: 'SALES_ORDER',
  documentId: 'd1',
  levelNo: 2,
  approverId: 'u1',
  conflicts: 'EDIT,SUBMIT',
  reason: 'Trưởng phòng nghỉ',
  approvedAt: '2026-12-28T03:00:00Z',
  ...extra,
});
const duty: DutyExceptionEntry = {
  id: 'x1',
  userId: 'u2',
  pairCode: 'SOD-X',
  pairTitle: 'Giữ kho và ghi sổ kế toán',
  reason: 'Thiếu người',
  approvedBy: 'u1',
  approvedAt: '2026-12-28T03:00:00Z',
  active: false,
};
const PERSON = '0193a000-0000-7000-8000-0000000000a1';

describe('màn hình ngoại lệ', () => {
  let screen: Screen;
  const start = (...permissions: string[]) => {
    screen = new Screen(
      [{ path: 'platform', children: PLATFORM_ROUTES }],
      ['platform.separation-exception:read', ...permissions],
      [provideMepUi()],
    );
  };

  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  it('nêu vì sao là ngoại lệ; chứng từ đã có màn hình thì mở được, loại khác thì không', async () => {
    start();
    await screen.open('/platform/exceptions');
    await screen.reply(
      screen.request('GET', '/api/separation-exceptions'),
      pageOf([entry(), entry({ id: 'e2', documentId: 'd2', documentType: 'JOURNAL_VOUCHER', conflicts: 'RETURN' })]),
    );
    const labels = screen.http.match((r) => r.url.endsWith('/api/labels/DOCUMENT'));
    labels[0]!.flush([{ id: 'd1', code: 'DBH-2026-000001', name: '', inactive: false }]);
    await screen.nameLabels();
    const rows = Array.from(screen.root().querySelectorAll('tbody tr')).map((r) => r.textContent.replace(/\s+/g, ' '));
    expect(rows[0]).toContain('Đơn bán DBH-2026-000001');
    expect(rows[0]).toContain('Đã sửa chứng từ, Đã gửi duyệt');
    expect(rows[1]).toContain('Phiếu kế toán (chưa có số)');
    const links = Array.from(screen.root().querySelectorAll('tbody a')).map((a) => a.getAttribute('href'));
    expect(links).toEqual(['/sales/orders/d1']);
  });

  it('lọc tính trọn cả hai ngày đầu cuối theo giờ Việt Nam, và theo người duyệt', async () => {
    start();
    await screen.open(`/platform/exceptions?from=2026-12-01&to=2026-12-31&person=${PERSON}`);
    const { params } = screen.request('GET', '/api/separation-exceptions').request;
    expect(params.get('from')).toBe('2026-11-30T17:00:00.000Z');
    expect(params.get('to')).toBe('2026-12-31T17:00:00.000Z');
    expect(params.get('approverId')).toBe(PERSON);
    expect(params.has('person')).toBe(false);
  });

  it('thẻ giao vai trò nằm trên địa chỉ, không mang bộ lọc của thẻ kia sang', async () => {
    start('platform.user:read');
    await screen.open('/platform/exceptions?from=2026-12-01');
    await screen.reply(screen.request('GET', '/api/separation-exceptions'), pageOf([]));
    await screen.click('Lúc giao vai trò');
    expect(TestBed.inject(Router).url).toBe('/platform/exceptions?tab=duties');
    const list = screen.request('GET', '/api/duty-exceptions');
    expect(list.request.params.has('from')).toBe(false);
    await screen.reply(list, pageOf([duty]));
    await screen.nameLabels();
    expect(screen.text('tbody')).toContain('Giữ kho và ghi sổ kế toán');
    expect(screen.text('tbody')).toContain('Đã hết');
    expect(screen.root().querySelector('tbody a')?.getAttribute('href')).toBe('/platform/users/u2');
  });
});
