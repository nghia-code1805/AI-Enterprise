import type { OpeningBalanceView } from '@api/generated';
import { linkTo } from '@core/testing/documents';
import { pageOf, pick } from '@core/testing/forms';
import type { Screen } from '@core/testing/screen';
import { accountingScreen, answerDesk } from '../common/accounting-screen';

const ID = '01900000-0000-7000-8000-0000000000c1';
const URL = `/api/opening-balances/${ID}`;
const ROLE = ['accounting.opening-balance:read', 'accounting.opening-balance:create', 'platform.import-batch:create'];

const opening = (extra: Partial<OpeningBalanceView> = {}): OpeningBalanceView => ({
  id: ID,
  docNo: null,
  docDate: '2026-12-01',
  orgUnitId: 'pn',
  status: 'DRAFT',
  description: 'Số dư chuyển từ sổ cũ',
  lineCounts: { ACCOUNT: 5, OPEN_ITEM: 2, FIXED_ASSET: 0, DEFERRED_EXPENSE: 0, WORK_IN_PROGRESS: 0 },
  checks: [
    { area: 'BALANCE', accountCode: null, ledger: '36000000', detail: '36000000', matches: true },
    { area: 'OPEN_ITEM', accountCode: '131', ledger: '11000000', detail: '10000000', matches: false },
  ],
  reconciled: false,
  version: 1,
  ...extra,
});

describe('màn hình số dư đầu kỳ', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  const openPage = async (view: OpeningBalanceView, permissions = ROLE) => {
    screen = accountingScreen(permissions);
    await screen.open(`/accounting/opening-balance/${ID}`);
    await screen.reply(screen.request('GET', URL), view);
    await answerDesk(screen, URL, 'OPENING_BALANCE', ID);
    await screen.reply(
      screen.request('GET', `${URL}/account-lines`),
      pageOf([{ lineNo: 1, accountCode: '111', debit: '5000000', credit: '0', description: null }]),
    );
  };

  it('chưa có chứng từ thì lập ngay tại đây rồi mở', async () => {
    screen = accountingScreen(ROLE);
    await screen.open('/accounting/opening-balance');
    await screen.problem(screen.request('GET', '/api/opening-balances/current'), 404, 'MEP-API-NOT-FOUND');
    await screen.type(screen.field('Ngày chuyển đổi'), '01/12/2026');
    await pick(screen, 'Đơn vị', '/api/org-units', [{ id: 'pn', code: 'PN', name: 'Công ty' }]);
    await screen.click('Lập chứng từ');
    const sent = screen.request('POST', '/api/opening-balances');
    expect(sent.request.body).toEqual({
      docDate: '2026-12-01',
      orgUnitId: 'pn',
      description: 'Số dư chuyển từ sổ cũ',
    });
    await screen.reply(sent, opening(), 1, 201);
    expect(screen.request('GET', URL)).toBeDefined();
  });

  it('đã có chứng từ thì mở luôn; lỗi mạng thì mời thử lại chứ không mời lập', async () => {
    screen = accountingScreen(ROLE);
    await screen.open('/accounting/opening-balance');
    await screen.problem(screen.request('GET', '/api/opening-balances/current'), 503, 'MEP-API-BUSY');
    expect(screen.text()).toContain('Chưa tải được số dư đầu kỳ');
    await screen.click('Thử lại');
    await screen.reply(screen.request('GET', '/api/opening-balances/current'), opening());
    expect(screen.request('GET', URL)).toBeDefined();
  });

  it('còn lệch thì nêu chỗ lệch và chưa cho gửi duyệt; mỗi phần có nút nhập tệp của nó', async () => {
    await openPage(opening());
    expect(screen.text('table[aria-label="Đối chiếu số dư với chi tiết"]')).toContain('Công nợ theo hóa đơn131');
    expect(screen.text('table[aria-label="Đối chiếu số dư với chi tiết"]')).toContain('1.000.000Lệch');
    expect(screen.text('[data-testid="opening-next"]')).toContain('Còn chỗ lệch');
    expect(screen.buttons()).not.toContain('Gửi duyệt');
    expect(screen.buttons()).toContain('Công nợ theo hóa đơn (2)');
    expect(linkTo(screen, 'Nhập lại từ tệp')).toBe('/imports/new/OPENING_ACCOUNT');
    await screen.click('Tài sản cố định (0)');
    await screen.reply(screen.request('GET', `${URL}/asset-lines`), pageOf([]));
    expect(linkTo(screen, 'Nhập từ tệp')).toBe('/imports/new/OPENING_FIXED_ASSET');
    expect(screen.text()).toContain('Chưa nhập dòng nào cho phần này.');
  });

  it('khớp hết thì gửi duyệt được; lỗi của lõi nói theo phần và số dòng', async () => {
    await openPage(opening({ reconciled: true }));
    await screen.click('Gửi duyệt');
    await screen.problem(screen.request('POST', `${URL}/submit`), 422, 'MEP-ACC-OPENING-BALANCE-INVALID', [
      { field: 'openItems[1].invoiceDate', message: 'Ngày hóa đơn phải trước ngày chuyển đổi.' },
    ]);
    expect(screen.text('[data-testid="opening-problems"]')).toContain(
      'Công nợ theo hóa đơn, dòng 2: Ngày hóa đơn phải trước ngày chuyển đổi.',
    );
  });

  it('đã ghi sổ thì chỉ xem', async () => {
    await openPage(opening({ status: 'POSTED', docNo: 'SDDK-2026-000001', reconciled: true }));
    expect(screen.text('h1')).toBe('Số dư đầu kỳ SDDK-2026-000001');
    expect(linkTo(screen, 'Nhập lại từ tệp')).toBeNull();
    expect(screen.buttons()).not.toContain('Xóa nháp');
  });
});
