import type { IntegrationJobView } from '@api/generated';
import { pageOf } from '@core/testing/forms';
import { Screen } from '@core/testing/screen';
import { provideMepUi } from '@ui';
import { PLATFORM_ROUTES } from '../platform.routes';

const job = (extra: Partial<IntegrationJobView> = {}): IntegrationJobView => ({
  id: 'v1',
  jobType: 'EINVOICE_ISSUE',
  sourceDocType: 'SALES_INVOICE',
  sourceDocId: 'd1',
  status: 'PENDING',
  attempts: 2,
  nextAttemptAt: '2026-12-28T03:00:00Z',
  lastError: 'Gateway không trả lời',
  createdAt: '2026-12-28T02:00:00Z',
  updatedAt: '2026-12-28T02:05:00Z',
  ...extra,
});

describe('việc gửi hệ thống ngoài', () => {
  let screen: Screen;
  beforeEach(async () => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
    screen = new Screen(
      [{ path: 'platform', children: PLATFORM_ROUTES }],
      ['platform.integration-job:read'],
      [provideMepUi()],
    );
    await screen.open('/platform/integration-jobs');
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  it('nói việc gì, của chứng từ nào, lỗi gì; mở được chứng từ', async () => {
    await screen.reply(
      screen.request('GET', '/api/integration-jobs'),
      pageOf([
        job(),
        job({
          id: 'v2',
          jobType: 'BANK_STATEMENT_FETCH',
          sourceDocType: 'BANK_STATEMENT_REQUEST',
          status: 'SUCCEEDED',
        }),
      ]),
    );
    await screen.nameLabels();
    const rows = Array.from(screen.root().querySelectorAll('tbody tr')).map((row) => row.textContent);
    expect(rows[0]).toContain('Phát hành hóa đơn');
    expect(rows[0]).toContain('Hóa đơn bán');
    expect(rows[0]).toContain('Chờ gửi');
    expect(rows[0]).toContain('Gateway không trả lời');
    expect(rows[1]).toContain('Lấy sao kê ngân hàng');
    const links = Array.from(screen.root().querySelectorAll('tbody a')).map((a) => a.getAttribute('href'));
    expect(new Set(links)).toEqual(new Set(['/sales/invoices/d1']));
  });

  it('lọc theo tình trạng, làm mới', async () => {
    await screen.reply(screen.request('GET', '/api/integration-jobs'), pageOf([]));
    const status = screen.root().querySelector<HTMLSelectElement>('select[aria-label="Tình trạng"]')!;
    status.value = 'FAILED';
    status.dispatchEvent(new Event('change', { bubbles: true }));
    await screen.settle();
    const list = screen.request('GET', '/api/integration-jobs');
    expect(list.request.params.get('status')).toBe('FAILED');
    await screen.reply(list, pageOf([]));
    await screen.click('Làm mới');
    screen.request('GET', '/api/integration-jobs');
  });
});
