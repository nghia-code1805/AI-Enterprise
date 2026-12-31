import type { AssetDisposalView } from '@api/generated';
import { linkTo } from '@core/testing/documents';
import { pageOf, pick, select } from '@core/testing/forms';
import type { Screen } from '@core/testing/screen';
import { accountingScreen, answerDesk } from '../common/accounting-screen';

const ID = '01900000-0000-7000-8000-0000000000f1';
const CARD = '01900000-0000-7000-8000-0000000000f2';
const URL = `/api/asset-disposals/${ID}`;
const ROLE = [
  'accounting.fixed-asset:read',
  'accounting.deferred-expense:read',
  'accounting.asset-disposal:read',
  'accounting.asset-disposal:create',
];

const disposal = (extra: Partial<AssetDisposalView> = {}): AssetDisposalView => ({
  id: ID,
  docNo: null,
  docDate: '2026-12-31',
  orgUnitId: 'cn-a',
  status: 'DRAFT',
  kind: 'SALE',
  reason: 'Bán máy cắt cũ cho xưởng khác',
  minutesNo: 'BB-05',
  minutesDate: '2026-12-30',
  totalInitial: '120000000',
  totalDepreciation: '2000000',
  totalWrittenOff: '98000000',
  lines: [
    {
      lineNo: 1,
      fixedAssetId: CARD,
      deferredExpenseId: null,
      orgUnitId: 'px',
      initialAmount: '120000000',
      accumulatedBefore: '20000000',
      depreciationAmount: '2000000',
      writtenOffAmount: '98000000',
      writeOffAccount: '811',
    },
  ],
  invoices: [],
  result: null,
  reversalOfId: null,
  reversedById: null,
  version: 1,
  ...extra,
});
const posted = (extra: Partial<AssetDisposalView> = {}) =>
  disposal({
    status: 'POSTED',
    docNo: 'GGTS-2026-000001',
    result: { income: '0', writtenOff: '98000000', cost: '0', profit: '-98000000' },
    ...extra,
  });

describe('màn hình ghi giảm tài sản và chi phí chờ phân bổ', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  const openPage = async (view: AssetDisposalView) => {
    screen = accountingScreen(ROLE);
    await screen.open(`/accounting/fixed-assets/disposals/${ID}`);
    await screen.reply(screen.request('GET', URL), view);
    await answerDesk(screen, URL, 'ASSET_DISPOSAL', ID);
  };

  it('danh sách lọc được lần nhượng bán chưa gắn hóa đơn', async () => {
    screen = accountingScreen(ROLE);
    await screen.open('/accounting/fixed-assets/disposals');
    await screen.reply(screen.request('GET', '/api/asset-disposals'), pageOf([]));
    const choice = screen.root().querySelector<HTMLSelectElement>('select[aria-label="Hóa đơn bán"]')!;
    choice.value = 'true';
    choice.dispatchEvent(new Event('change', { bubbles: true }));
    await screen.settle();
    const asked = screen.request('GET', '/api/asset-disposals');
    expect(asked.request.params.get('missingInvoice')).toBe('true');
    await screen.reply(asked, pageOf([disposal()]));
    expect(screen.text('table')).toContain('Nhượng bán');
    expect(linkTo(screen, 'Chưa có số')).toBe(`/accounting/fixed-assets/disposals/${ID}`);
  });

  it('mở từ thẻ thì thẻ đó chọn sẵn; lõi từ chối thẻ nào thì báo ở dòng đó', async () => {
    screen = accountingScreen(ROLE);
    await screen.open(`/accounting/fixed-assets/disposals/new?asset=${CARD}`);
    await screen.nameLabels();
    const grid = screen.root().querySelector('mep-line-grid')!;
    expect(grid.querySelector<HTMLInputElement>('[data-field="card"] input')?.value).toContain(`tên-${CARD}`);
    await select(screen, 'Hình thức', 'SCRAP');
    await pick(screen, 'Đơn vị', '/api/org-units', [{ id: 'cn-a', code: 'CNA', name: 'Chi nhánh A' }]);
    await screen.type(screen.field('Số biên bản'), 'BB-05');
    await screen.type(screen.field('Ngày biên bản'), '30/12/2026');
    await screen.type(screen.field('Lý do'), 'Hỏng');
    await screen.click('Lưu nháp');
    expect(screen.pending('/api/asset-disposals')).toEqual([]);
    await screen.type(screen.field('Lý do'), 'Máy hỏng không sửa được');
    await screen.click('Lưu nháp');
    const sent = screen.request('POST', '/api/asset-disposals');
    expect(sent.request.body).toMatchObject({
      kind: 'SCRAP',
      orgUnitId: 'cn-a',
      minutesNo: 'BB-05',
      minutesDate: '2026-12-30',
      reason: 'Máy hỏng không sửa được',
      lines: [{ fixedAssetId: CARD, deferredExpenseId: null, writeOffAccount: null }],
    });
    await screen.problem(sent, 422, 'MEP-ACC-ASSET-DISPOSAL-INVALID', [
      { field: 'lines[0]', message: 'Thẻ tài sản MAY-01 đã ghi giảm.' },
    ]);
    expect(grid.textContent).toContain('Thẻ tài sản MAY-01 đã ghi giảm.');
  });

  it('ô chọn thẻ tìm ở cả tài sản và chi phí chờ phân bổ', async () => {
    screen = accountingScreen(ROLE);
    await screen.open('/accounting/fixed-assets/disposals/new');
    const cell = screen.root().querySelector<HTMLInputElement>('[data-field="card"] input')!;
    cell.focus();
    await screen.type(cell, 'may');
    await new Promise((resolve) => setTimeout(resolve, 320));
    await screen.reply(
      screen.request('GET', '/api/fixed-assets'),
      pageOf([{ id: CARD, code: 'MAY-01', name: 'Máy cắt', netBookValue: '98000000' }]),
    );
    await screen.reply(
      screen.request('GET', '/api/deferred-expenses'),
      pageOf([{ id: 'c2', code: 'MAY-KHOAN', name: 'Máy khoan tay', remainingAmount: '900000' }]),
    );
    const shown = Array.from(document.querySelectorAll('[role="option"]')).map((option) => option.textContent);
    expect(shown).toHaveLength(2);
    expect(shown[0]).toContain('Tài sản, còn 98.000.000 đồng');
    expect(shown[1]).toContain('Chi phí chờ phân bổ, còn 900.000 đồng');
  });

  it('thẻ đã đổi sau khi lập thì mời tính lại, không báo lỗi chung chung', async () => {
    await openPage(disposal());
    expect(screen.text('[data-testid="written-off"]')).toContain('98.000.000');
    screen.notifier.answer = { comment: null };
    await screen.click('Gửi duyệt');
    await screen.problem(screen.request('POST', `${URL}/submit`), 409, 'MEP-ACC-ASSET-DISPOSAL-STALE');
    expect(screen.text('[data-testid="disposal-stale"]')).toContain('Bấm "Tính lại"');
    await screen.click('Tính lại');
    const sent = screen.request('POST', `${URL}/recalculate`);
    expect(sent.request.headers.get('If-Match')).toBe('"1"');
    await screen.reply(sent, disposal({ totalWrittenOff: '96000000' }), 2);
    expect(screen.root().querySelector('[data-testid="disposal-stale"]')).toBeNull();
    expect(screen.text('[data-testid="written-off"]')).toContain('96.000.000');
  });

  it('nhượng bán chưa có hóa đơn thì nhắc; gắn hóa đơn, lỗi hiện ngay cạnh ô', async () => {
    await openPage(posted());
    expect(screen.text('[data-testid="missing-invoice"]')).toContain('Chưa gắn hóa đơn bán');
    expect(screen.text('[data-testid="disposal-result"]')).toContain('Lỗ98.000.000');
    await screen.type(screen.field('Số chứng từ'), 'HDB-2026-000009');
    await screen.click('Gắn hóa đơn');
    const refused = screen.request('POST', `${URL}/invoices`);
    expect(refused.request.body).toEqual({ docType: 'SALES_INVOICE', docNo: 'HDB-2026-000009' });
    await screen.problem(refused, 422, 'MEP-ACC-DISPOSAL-INVOICE-INVALID');
    expect(screen.text('mep-disposal-invoices [role="alert"]')).toContain('Chi tiết lỗi');
    expect(screen.notifier.errors).toEqual([]);
    await screen.click('Gắn hóa đơn');
    await screen.reply(screen.request('POST', `${URL}/invoices`), posted());
    await screen.reply(
      screen.request('GET', URL),
      posted({
        invoices: [
          {
            linkId: 'lk',
            docType: 'SALES_INVOICE',
            docId: 'hd',
            currentDocId: 'hd',
            docNo: 'HDB-2026-000009',
            amount: '110000000',
            reversed: false,
          },
        ],
        result: { income: '110000000', writtenOff: '98000000', cost: '0', profit: '12000000' },
      }),
      2,
    );
    expect(screen.root().querySelector('[data-testid="missing-invoice"]')).toBeNull();
    expect(screen.text('[data-testid="disposal-result"]')).toContain('Lãi12.000.000');
    screen.notifier.answer = { comment: 'Gắn nhầm hóa đơn' };
    await screen.click('Gỡ HDB-2026-000009');
    expect(screen.request('POST', `${URL}/invoices/lk/remove`).request.body).toEqual({ reason: 'Gắn nhầm hóa đơn' });
  });
});
