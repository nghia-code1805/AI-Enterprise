import type { NettingVoucherView } from '@api/generated';
import { linkTo } from '@core/testing/documents';
import { pageOf, pick } from '@core/testing/forms';
import type { Screen } from '@core/testing/screen';
import { accountingScreen, answerDesk, openItem } from '../common/accounting-screen';

const ID = '01900000-0000-7000-8000-0000000000d1';
const URL = `/api/netting-vouchers/${ID}`;
const ENTRY = ['accounting.netting:read', 'accounting.netting:create', 'accounting.open-item:read'];

const receivable = openItem({ partnerId: 'kh' });
const payable = openItem({
  id: 'k2',
  accountCode: '331',
  partnerType: 'SUPPLIER',
  partnerId: 'ncc',
  side: 'CREDIT',
  openAmount: '1000000',
  sourceDocType: 'SUPPLIER_INVOICE',
  sourceDocNo: 'HDMV-2026-000001',
});
const source = (item: typeof receivable) => ({
  sourceDocType: item.sourceDocType,
  sourceDocId: item.sourceDocId,
  docNo: item.sourceDocNo,
  docDate: item.docDate,
  dueDate: item.dueDate,
  side: item.side,
});
const voucher = (extra: Partial<NettingVoucherView> = {}): NettingVoucherView => ({
  id: ID,
  docNo: null,
  docDate: '2026-12-31',
  orgUnitId: 'cn-a',
  status: 'DRAFT',
  customerId: 'kh',
  supplierId: 'ncc',
  minutesNo: 'BB-01',
  minutesDate: '2026-12-30',
  description: 'Bù trừ tháng 12',
  amount: '1000000',
  reversalOfId: null,
  reversedById: null,
  version: 1,
  lines: [
    {
      lineNo: 1,
      partnerType: 'CUSTOMER',
      accountCode: '131',
      openItemId: 'k1',
      amount: '1000000',
      openItem: source(receivable),
    },
    {
      lineNo: 2,
      partnerType: 'SUPPLIER',
      accountCode: '331',
      openItemId: 'k2',
      amount: '1000000',
      openItem: source(payable),
    },
  ],
  ...extra,
});

describe('màn hình bù trừ công nợ', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  const checks = () => Array.from(screen.root().querySelectorAll<HTMLInputElement>('td input[type="checkbox"]'));
  const tick = async (index: number) => {
    checks()[index]?.click();
    await screen.settle();
  };
  const answerPair = async (receivables = [receivable], payables = [payable]) => {
    const link = screen.request('GET', '/api/customer-supplier-links');
    expect(link.request.params.get('status')).toBe('ACTIVE');
    await screen.reply(link, pageOf([{ id: 'lk', customerId: 'kh', supplierId: 'ncc' }]));
    for (const asked of screen.pending('/api/open-items')) {
      const supplier = asked.request.params.get('partnerType') === 'SUPPLIER';
      expect(asked.request.params.get('side')).toBe(supplier ? 'CREDIT' : 'DEBIT');
      await screen.reply(asked, pageOf(supplier ? payables : receivables));
    }
    await screen.nameLabels();
  };
  const openNew = async () => {
    screen = accountingScreen(ENTRY);
    await screen.open('/accounting/nettings/new');
    await pick(screen, 'Khách hàng', '/api/customers', [{ id: 'kh', code: 'KH', name: 'Công ty A' }]);
  };
  const openPage = async (view: NettingVoucherView) => {
    screen = accountingScreen(ENTRY);
    await screen.open(`/accounting/nettings/${ID}`);
    await screen.reply(screen.request('GET', URL), view);
    await answerDesk(screen, URL, 'NETTING_VOUCHER', ID);
  };

  it('chọn khách hàng là có nhà cung cấp theo liên kết; hai bên bằng nhau mới lưu', async () => {
    await openNew();
    await answerPair();
    expect(screen.text('[data-testid="linked-supplier"]')).toContain('tên-ncc');
    await pick(screen, 'Đơn vị', '/api/org-units', [{ id: 'cn-a', code: 'CNA', name: 'Chi nhánh A' }]);
    await screen.type(screen.field('Số biên bản bù trừ'), 'BB-01');
    await screen.type(screen.field('Ngày biên bản'), '30/12/2026');
    await screen.type(screen.field('Diễn giải'), 'Bù trừ');
    await tick(0);
    await screen.click('Lưu nháp');
    expect(screen.pending('/api/netting-vouchers')).toEqual([]);
    expect(screen.text('[data-testid="netting-problem"]')).toContain('Bên phải thu nhiều hơn 3.000.000');
    await tick(0);
    await tick(1);
    await tick(0);
    expect(screen.root().querySelector('[data-testid="netting-problem"]')).toBeNull();
    await screen.click('Lưu nháp');
    const sent = screen.request('POST', '/api/netting-vouchers');
    expect(sent.request.body).toMatchObject({
      customerId: 'kh',
      supplierId: 'ncc',
      orgUnitId: 'cn-a',
      minutesNo: 'BB-01',
      minutesDate: '2026-12-30',
      lines: [
        { openItemId: 'k1', amount: '1000000' },
        { openItemId: 'k2', amount: '1000000' },
      ],
    });
    // Dòng thứ hai của thân đã gửi là khoản ở bảng bên phải.
    await screen.problem(sent, 422, 'MEP-ACC-NETTING-INVALID', [
      { field: 'lines[1].openItemId', message: 'Khoản này đã được khớp' },
    ]);
    const tables = Array.from(screen.root().querySelectorAll('mep-open-item-table'));
    expect(tables[0]?.textContent).not.toContain('Khoản này đã được khớp');
    expect(tables[1]?.textContent).toContain('Khoản này đã được khớp');
  });

  it('khách hàng chưa có liên kết thì chỉ chỗ tạo', async () => {
    await openNew();
    await screen.reply(screen.request('GET', '/api/customer-supplier-links'), pageOf([]));
    expect(screen.text('[data-testid="no-link"]')).toContain('chưa có liên kết bù trừ');
    expect(linkTo(screen, 'Mở trang liên kết bù trừ')).toBe('/masterdata/partner-links');
  });

  it('chi tiết nêu từng khoản của hai bên', async () => {
    await openPage(voucher());
    expect(screen.text()).toContain('Hóa đơn bán HDB-2026-000001');
    expect(linkTo(screen, 'Hóa đơn mua HDMV-2026-000001')).toBe('/accounting/open-items/k2');
  });

  it('sửa bản nháp: khoản đã lưu tích sẵn, khoản không còn mở thì nhắc bỏ', async () => {
    await openPage(voucher());
    await screen.click('Sửa');
    await answerPair([receivable], []);
    expect(checks().map(({ checked }) => checked)).toEqual([true, true]);
    expect(screen.text()).toContain('Không còn mở, nên bỏ chọn');
  });

  it('đã ghi sổ thì lập được phiếu đảo', async () => {
    await openPage(voucher({ status: 'POSTED', docNo: 'BTCN-2026-000001' }));
    screen.notifier.answer = { comment: 'Chọn nhầm hóa đơn' };
    await screen.click('Lập phiếu đảo');
    expect(screen.request('POST', `${URL}/reverse`).request.body).toEqual({
      docDate: null,
      description: 'Chọn nhầm hóa đơn',
    });
  });

  it('danh sách có hai đối tác và số bù trừ', async () => {
    screen = accountingScreen(ENTRY);
    await screen.open('/accounting/nettings');
    await screen.reply(
      screen.request('GET', '/api/netting-vouchers'),
      pageOf([voucher({ docNo: 'BTCN-2026-000001' })]),
    );
    await screen.nameLabels();
    expect(screen.text('mep-document-list')).toContain('tên-kh');
    expect(screen.text('mep-document-list')).toContain('tên-ncc');
  });
});
