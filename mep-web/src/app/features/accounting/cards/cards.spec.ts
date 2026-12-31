import type { AssetAcquisitionView, DeferredExpenseView, FixedAssetView } from '@api/generated';
import { linkTo } from '@core/testing/documents';
import { pageOf, pick } from '@core/testing/forms';
import type { Screen } from '@core/testing/screen';
import { accountingScreen, answerDesk } from '../common/accounting-screen';

const ID = '01900000-0000-7000-8000-0000000000e1';
const ASSET_ROLE = [
  'accounting.fixed-asset:read',
  'accounting.fixed-asset:update',
  'accounting.asset-acquisition:read',
  'accounting.asset-acquisition:create',
  'accounting.asset-disposal:read',
  'accounting.asset-disposal:create',
];
const EXPENSE_ROLE = [
  'accounting.deferred-expense:read',
  'accounting.expense-recognition:read',
  'accounting.expense-recognition:create',
];

const asset = (extra: Partial<FixedAssetView> = {}): FixedAssetView => ({
  id: ID,
  code: 'MAY-01',
  name: 'Máy cắt CNC',
  orgUnitId: 'px',
  assetAccount: '211',
  accumulatedAccount: '2141',
  expenseAccount: '6274',
  originalCost: '120000000',
  accumulatedDepreciation: '10000000',
  openingAccumulated: '0',
  netBookValue: '110000000',
  usefulLifeMonths: 60,
  inServiceDate: '2026-06-15',
  depreciationStart: '2026-07-01',
  acquisitionId: 'gt-1',
  sourceDocType: null,
  sourceDocId: null,
  status: 'ACTIVE',
  cancelledOn: null,
  cancelDocId: null,
  disposedOn: null,
  disposalId: null,
  version: 1,
  ...extra,
});

const expense = (extra: Partial<DeferredExpenseView> = {}): DeferredExpenseView => ({
  id: ID,
  code: 'BH-01',
  name: 'Bảo hiểm cháy nổ',
  orgUnitId: 'vp',
  deferredAccount: '242',
  expenseAccount: '6427',
  totalAmount: '12000000',
  allocatedAmount: '3000000',
  remainingAmount: '9000000',
  periods: 12,
  allocationStart: '2026-10-01',
  recognitionId: null,
  sourceDocType: 'STOCK_ISSUE',
  sourceDocId: 'pxk-1',
  status: 'ACTIVE',
  endedOn: null,
  disposalId: null,
  cancelledOn: null,
  cancelDocId: null,
  version: 1,
  ...extra,
});

const acquisition = (extra: Partial<AssetAcquisitionView> = {}): AssetAcquisitionView => ({
  id: ID,
  docNo: null,
  docDate: '2026-12-31',
  orgUnitId: 'cn-a',
  status: 'DRAFT',
  supplierId: 'ncc',
  invoiceNo: 'HD-9',
  invoiceDate: '2026-12-30',
  assetCode: 'MAY-01',
  assetName: 'Máy cắt CNC',
  assetOrgUnitId: 'px',
  assetAccount: '211',
  accumulatedAccount: '2141',
  expenseAccount: '6274',
  vatAccount: null,
  cost: '120000000',
  vatAmount: '0',
  usefulLifeMonths: 60,
  inServiceDate: '2026-12-31',
  description: 'Mua máy cắt',
  reversalOfId: null,
  reversedById: null,
  version: 1,
  ...extra,
});

describe('thẻ tài sản cố định, chi phí chờ phân bổ và chứng từ ghi nhận', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  const tabs = () => Array.from(screen.root().querySelectorAll('[role="tab"]')).map((tab) => tab.textContent.trim());
  const openSource = async (view: AssetAcquisitionView) => {
    screen = accountingScreen(ASSET_ROLE);
    await screen.open(`/accounting/fixed-assets/acquisitions/${ID}`);
    await screen.reply(screen.request('GET', `/api/asset-acquisitions/${ID}`), view);
    await answerDesk(screen, `/api/asset-acquisitions/${ID}`, 'ASSET_ACQUISITION', ID);
  };

  it('danh sách tài sản mở theo bộ lọc của địa chỉ, có ba thẻ và liên kết tới từng thẻ', async () => {
    screen = accountingScreen(ASSET_ROLE);
    await screen.open('/accounting/fixed-assets?status=ACTIVE&q=cnc');
    const asked = screen.request('GET', '/api/fixed-assets');
    expect(asked.request.params.get('status')).toBe('ACTIVE');
    expect(asked.request.params.get('q')).toBe('cnc');
    expect(asked.request.params.get('sort')).toBe('code,asc');
    await screen.reply(asked, pageOf([asset()]));
    await screen.nameLabels();
    expect(tabs()).toEqual(['Thẻ tài sản', 'Ghi tăng', 'Ghi giảm']);
    expect(screen.text('table')).toContain('110.000.000');
    expect(linkTo(screen, 'MAY-01')).toBe(`/accounting/fixed-assets/${ID}`);
    expect(linkTo(screen, 'Lập chứng từ ghi tăng')).toBe('/accounting/fixed-assets/acquisitions/new');
  });

  it('người chỉ xem được thẻ thì không thấy danh sách khác và nút lập', async () => {
    screen = accountingScreen(['accounting.deferred-expense:read']);
    await screen.open('/accounting/deferred-expenses');
    await screen.reply(screen.request('GET', '/api/deferred-expenses'), pageOf([expense()]));
    expect(tabs()).toEqual(['Thẻ chi phí']);
    expect(linkTo(screen, 'Ghi nhận chi phí')).toBeNull();
  });

  it('thẻ nêu chứng từ sinh ra nó; sửa tên gửi đúng ba trường', async () => {
    screen = accountingScreen(ASSET_ROLE);
    await screen.open(`/accounting/fixed-assets/${ID}`);
    await screen.reply(screen.request('GET', `/api/fixed-assets/${ID}`), asset());
    await screen.nameLabels();
    expect(screen.text('h1')).toBe('MAY-01 · Máy cắt CNC');
    expect(screen.text('[data-testid="card-source"]')).toContain('Ghi tăng tài sản cố định');
    expect(linkTo(screen, 'Ghi giảm')).toBe(`/accounting/fixed-assets/disposals/new?asset=${ID}`);
    await screen.click('Sửa');
    await screen.nameLabels();
    await screen.type(screen.field('Tên'), 'Máy cắt CNC số 1');
    await screen.click('Lưu');
    const sent = screen.request('PUT', `/api/fixed-assets/${ID}`);
    expect(sent.request.body).toEqual({ name: 'Máy cắt CNC số 1', orgUnitId: 'px', expenseAccount: '6274' });
    await screen.reply(sent, asset({ name: 'Máy cắt CNC số 1' }), 2);
    expect(screen.text('h1')).toBe('MAY-01 · Máy cắt CNC số 1');
  });

  it('thẻ đã ghi giảm thì chỉ xem, và dẫn tới chứng từ ghi giảm', async () => {
    screen = accountingScreen(ASSET_ROLE);
    await screen.open(`/accounting/fixed-assets/${ID}`);
    await screen.reply(
      screen.request('GET', `/api/fixed-assets/${ID}`),
      asset({ status: 'DISPOSED', disposedOn: '2026-12-20', disposalId: 'gg-1' }),
    );
    await screen.nameLabels();
    expect(screen.buttons()).not.toContain('Sửa');
    expect(linkTo(screen, 'Ghi giảm')).toBeNull();
    expect(screen.root().querySelector('a[href="/accounting/fixed-assets/disposals/gg-1"]')).not.toBeNull();
  });

  it('thẻ chi phí nêu phiếu xuất kho sinh ra nó; thẻ không có nguồn là số dư đầu kỳ', async () => {
    screen = accountingScreen(EXPENSE_ROLE);
    await screen.open(`/accounting/deferred-expenses/${ID}`);
    await screen.reply(screen.request('GET', `/api/deferred-expenses/${ID}`), expense());
    await screen.nameLabels();
    expect(screen.text('[data-testid="card-source"]')).toContain('Phiếu xuất');
    screen.change('acc.deferred_expense', [ID]);
    await new Promise((resolve) => setTimeout(resolve, 320));
    await screen.reply(
      screen.request('GET', `/api/deferred-expenses/${ID}`),
      expense({ sourceDocType: null, sourceDocId: null }),
    );
    expect(screen.text('[data-testid="card-source"]')).toContain('Số dư đầu kỳ');
  });

  it('ghi tăng: điền giúp tài khoản hao mòn và thuế, gửi đúng tên trường của lõi, lỗi về đúng ô', async () => {
    screen = accountingScreen(ASSET_ROLE);
    await screen.open('/accounting/fixed-assets/acquisitions/new');
    await pick(screen, 'Nhà cung cấp', '/api/suppliers', [{ id: 'ncc', code: 'NCC', name: 'Cơ khí B', taxCode: null }]);
    await pick(screen, 'Đơn vị', '/api/org-units', [{ id: 'cn-a', code: 'CNA', name: 'Chi nhánh A' }]);
    await screen.nameLabels();
    await screen.type(screen.field('Diễn giải'), 'Mua máy cắt');
    await screen.type(screen.field('Mã thẻ'), 'MAY-01');
    await screen.type(screen.field('Tên'), 'Máy cắt CNC');
    await screen.type(screen.field('Nguyên giá, chưa thuế'), '120.000.000');
    await screen.type(screen.field('Tiền thuế GTGT được khấu trừ'), '12.000.000');
    await screen.type(screen.field('Số tháng sử dụng'), '60');
    for (const [label, code] of [
      ['Tài khoản nguyên giá', '211'],
      ['Chi phí khấu hao vào tài khoản', '6274'],
    ] as const) {
      // Hai ô tài khoản điền giúp cũng hỏi tên của số hiệu.
      for (const target of screen.pending('/api/postable-accounts')) {
        await screen.reply(target, { items: [], more: false });
      }
      await pick(screen, label, '/api/postable-accounts', [{ code, name: `Tài khoản ${code}`, detail: false }]);
    }
    for (const target of screen.pending('/api/postable-accounts')) {
      await screen.reply(target, { items: [], more: false });
    }
    await screen.click('Lưu nháp');
    const sent = screen.request('POST', '/api/asset-acquisitions');
    expect(sent.request.body).toMatchObject({
      supplierId: 'ncc',
      orgUnitId: 'cn-a',
      assetOrgUnitId: 'cn-a',
      invoiceNo: null,
      assetCode: 'MAY-01',
      assetName: 'Máy cắt CNC',
      assetAccount: '211',
      accumulatedAccount: '2141',
      expenseAccount: '6274',
      cost: '120000000',
      vatAmount: '12000000',
      vatAccount: '1332',
      usefulLifeMonths: 60,
    });
    await screen.problem(sent, 422, 'MEP-ACC-ASSET-INVALID', [
      { field: 'assetAccount', message: 'Nguyên giá phải là 211 hoặc 213.' },
    ]);
    const field = screen.field('Tài khoản nguyên giá').closest('mep-field');
    expect(field?.textContent).toContain('Nguyên giá phải là 211 hoặc 213.');
  });

  it('chi tiết ghi tăng đã ghi sổ: dẫn tới thẻ, lập được phiếu đảo kèm lý do', async () => {
    await openSource(acquisition({ status: 'POSTED', docNo: 'TSCD-2026-000001' }));
    expect(screen.text('h1')).toBe('Chứng từ ghi tăng TSCD-2026-000001');
    expect(linkTo(screen, 'MAY-01 · Máy cắt CNC')).toBe('/accounting/fixed-assets?q=MAY-01');
    screen.notifier.answer = { comment: 'Nhập nhầm nhà cung cấp' };
    await screen.click('Lập phiếu đảo');
    const sent = screen.request('POST', `/api/asset-acquisitions/${ID}/reverse`);
    expect(sent.request.body).toEqual({ docDate: null, reason: 'Nhập nhầm nhà cung cấp' });
    await screen.problem(sent, 409, 'MEP-ACC-NOT-REVERSIBLE', [
      { field: 'id', message: 'Thẻ MAY-01 đã khấu hao tháng 12/2026.' },
    ]);
    expect(screen.text()).toContain('Thẻ MAY-01 đã khấu hao tháng 12/2026.');
  });

  it('phiếu đảo không sửa được', async () => {
    await openSource(acquisition({ reversalOfId: 'gt-0' }));
    expect(screen.buttons()).not.toContain('Sửa');
    expect(screen.buttons()).toContain('Gửi duyệt');
  });
});
