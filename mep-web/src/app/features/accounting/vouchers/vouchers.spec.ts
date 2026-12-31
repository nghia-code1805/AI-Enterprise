import type { JournalVoucherLineView, JournalVoucherView } from '@api/generated';
import { linkTo } from '@core/testing/documents';
import { pageOf } from '@core/testing/forms';
import type { Screen } from '@core/testing/screen';
import { accountingScreen, answerDesk, cell, pickAccount } from '../common/accounting-screen';

const ID = '01900000-0000-7000-8000-0000000000d1';
const UNIT = '01900000-0000-7000-8000-0000000000b1';
const URL = `/api/journal-vouchers/${ID}`;
const ENTRY = ['accounting.journal:read', 'accounting.journal:create'];

const line = (extra: Partial<JournalVoucherLineView>): JournalVoucherLineView => ({
  lineNo: 1,
  accountCode: '642',
  debit: '0',
  credit: '0',
  description: null,
  partnerType: null,
  partnerId: null,
  orgUnitId: null,
  productionOrderId: null,
  currency: null,
  fxAmount: null,
  fxRate: null,
  ...extra,
});
const voucher = (extra: Partial<JournalVoucherView> = {}): JournalVoucherView => ({
  id: ID,
  docNo: null,
  docDate: '2026-12-31',
  orgUnitId: UNIT,
  status: 'DRAFT',
  description: 'Phí chuyển tiền',
  totalDebit: '11000',
  reversalOfId: null,
  reversedById: null,
  version: 1,
  lines: [line({ debit: '11000' }), line({ lineNo: 2, accountCode: '1121', credit: '11000' })],
  ...extra,
});

describe('màn hình phiếu kế toán', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  /** Trả lời các lần tra tài khoản để hiện tên của số hiệu đã có. */
  const nameAccounts = async () => {
    for (const target of screen.pending('/api/postable-accounts')) {
      const code = target.request.params.get('q') ?? '';
      await screen.reply(target, { items: [{ code, name: `Tài khoản ${code}`, detail: false }], more: false });
    }
    await screen.nameLabels();
  };
  const openPage = async (view: JournalVoucherView, permissions = ENTRY) => {
    screen = accountingScreen(permissions);
    await screen.open(`/accounting/journal-vouchers/${ID}`);
    await screen.reply(screen.request('GET', URL), view);
    await answerDesk(screen, URL, 'JOURNAL_VOUCHER', ID);
  };

  it('mở từ sao kê: có sẵn dòng của tài khoản ngân hàng, chỉ còn chọn tài khoản đối ứng', async () => {
    screen = accountingScreen(ENTRY);
    await screen.open(
      `/accounting/journal-vouchers/new?orgUnitId=${UNIT}&docDate=2026-12-05&description=Phi&accountCode=1121&amount=11000&direction=OUT`,
    );
    await nameAccounts();
    expect(cell(screen, 0, 'debit').value).toBe('11.000');
    expect(cell(screen, 1, 'credit').value).toBe('11.000');
    await pickAccount(screen, 0, '642');
    await screen.click('Lưu nháp');
    expect(screen.request('POST', '/api/journal-vouchers').request.body).toMatchObject({
      orgUnitId: UNIT,
      docDate: '2026-12-05',
      description: 'Phi',
      lines: [
        { accountCode: '642', debit: '11000', credit: null },
        { accountCode: '1121', debit: null, credit: '11000' },
      ],
    });
  });

  it('chọn 131 thì hiện ô khách hàng bắt buộc, chọn 331 thì là nhà cung cấp; đổi sang tài khoản khác thì bỏ', async () => {
    screen = accountingScreen(ENTRY);
    await screen.open('/accounting/journal-vouchers/new');
    await pickAccount(screen, 0, '131');
    const partner = cell(screen, 0, 'partnerId');
    partner.focus();
    await screen.type(partner, 'ab');
    await new Promise((resolve) => setTimeout(resolve, 320));
    await screen.reply(screen.request('GET', '/api/customers'), pageOf([{ id: 'kh', code: 'KH', name: 'Công ty A' }]));
    document.querySelector<HTMLElement>('[role="option"]')?.click();
    await screen.settle();
    await pickAccount(screen, 0, '331');
    expect(cell(screen, 0, 'partnerId').value).toBe('');
    await pickAccount(screen, 0, '642');
    expect(screen.root().querySelector('[data-field="partnerId"]')).toBeNull();
  });

  it('chưa cân vẫn lưu nháp được, và nói lệch bao nhiêu', async () => {
    screen = accountingScreen(ENTRY);
    await screen.open(`/accounting/journal-vouchers/new?orgUnitId=${UNIT}&description=Phi`);
    await screen.nameLabels();
    await pickAccount(screen, 0, '642');
    await screen.type(cell(screen, 0, 'debit'), '11000');
    await pickAccount(screen, 1, '1121');
    await screen.type(cell(screen, 1, 'credit'), '10000');
    expect(screen.text('[data-testid="voucher-totals"]')).toContain('1.000 (Nợ nhiều hơn)');
    await screen.click('Lưu nháp');
    expect(screen.request('POST', '/api/journal-vouchers').request.body).toMatchObject({
      lines: [{ debit: '11000' }, { credit: '10000' }],
    });
  });

  it('dòng ngoại tệ: gõ số ngoại tệ và tỷ giá thì số đồng tự tính', async () => {
    screen = accountingScreen(ENTRY);
    await screen.open(`/accounting/journal-vouchers/new?orgUnitId=${UNIT}&description=Phi`);
    await screen.nameLabels();
    const foreign = Array.from(screen.root().querySelectorAll('label'))
      .find((label) => label.textContent.includes('Có dòng ngoại tệ'))
      ?.querySelector('input');
    foreign?.click();
    await screen.settle();
    await pickAccount(screen, 0, '1122');
    await screen.type(cell(screen, 0, 'currency'), 'usd');
    await screen.type(cell(screen, 0, 'fxAmount'), '100');
    await screen.type(cell(screen, 0, 'fxRate'), '25400');
    await pickAccount(screen, 1, '515');
    await screen.type(cell(screen, 1, 'credit'), '2540000');
    await screen.click('Lưu nháp');
    expect(screen.request('POST', '/api/journal-vouchers').request.body).toMatchObject({
      lines: [
        { debit: '2540000', currency: 'USD', fxAmount: '100', fxRate: '25400' },
        { credit: '2540000', currency: null },
      ],
    });
  });

  it('bản nháp chưa cân thì chưa gửi duyệt được', async () => {
    await openPage(
      voucher({ totalDebit: '12000', lines: [line({ debit: '12000' }), line({ lineNo: 2, credit: '1000' })] }),
    );
    expect(screen.text()).toContain('Nợ và Có chưa bằng nhau');
    expect(screen.buttons()).not.toContain('Gửi duyệt');
  });

  it('đã ghi sổ: có bút toán, và lập phiếu đảo với lý do ở diễn giải', async () => {
    screen = accountingScreen(ENTRY);
    await screen.open(`/accounting/journal-vouchers/${ID}`);
    await screen.reply(screen.request('GET', URL), voucher({ status: 'POSTED', docNo: 'PKT-2026-000001' }));
    const asked = screen.request('GET', '/api/journal-entries/of-document');
    expect(asked.request.params.get('documentType')).toBe('JOURNAL_VOUCHER');
    await screen.reply(asked, [
      { entry: { id: 'bt', entryDate: '2026-12-31', reversalOfId: null }, lines: [line({ debit: '11000' })] },
    ]);
    expect(screen.root().querySelector('a[href="/accounting/entries/bt"]')).not.toBeNull();
    screen.notifier.answer = { comment: 'Ghi nhầm tài khoản' };
    await screen.click('Lập phiếu đảo');
    expect(screen.request('POST', `${URL}/reverse`).request.body).toEqual({
      docDate: null,
      description: 'Ghi nhầm tài khoản',
    });
  });

  it('người chỉ xem được sổ cái ở một đơn vị thì không tải bút toán', async () => {
    screen = accountingScreen(ENTRY);
    screen.grants.set([{ permission: 'accounting.journal:read', orgUnitId: UNIT }]);
    await screen.open(`/accounting/journal-vouchers/${ID}`);
    await screen.reply(screen.request('GET', URL), voucher({ status: 'POSTED', docNo: 'PKT-2026-000001' }));
    expect(screen.pending('/api/journal-entries/of-document')).toEqual([]);
    expect(screen.text()).not.toContain('Bút toán');
  });

  it('danh sách lọc được theo tài khoản', async () => {
    screen = accountingScreen(ENTRY);
    await screen.open('/accounting/journal-vouchers?accountCode=1121');
    const asked = screen.request('GET', '/api/journal-vouchers');
    expect(asked.request.params.get('accountCode')).toBe('1121');
    await screen.reply(asked, pageOf([voucher({ docNo: 'PKT-2026-000001', reversedById: 'x' })]));
    expect(screen.text('mep-document-list')).toContain('Đã có phiếu đảo');
    expect(linkTo(screen, 'Lập phiếu kế toán')).toBe('/accounting/journal-vouchers/new');
  });
});
