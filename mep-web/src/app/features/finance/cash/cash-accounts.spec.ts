import { pageOf, pick, select } from '@core/testing/forms';
import { Screen } from '@core/testing/screen';
import { ACCOUNTS, BANK, CASH, cashAccount, financeScreen } from '../common/finance-screen';

const ALL = ['finance.cash-account:read', 'finance.cash-account:create', 'finance.cash-account:update'];
const UNIT = '01900000-0000-7000-8000-0000000000a1';

describe('màn hình quỹ', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    vi.restoreAllMocks();
  });

  const openPage = async (id: string, tab: string, permissions: readonly string[] = ALL) => {
    screen = financeScreen(permissions);
    await screen.open(`/finance/cash-accounts/${id}?tab=${tab}`);
    await screen.reply(
      screen.request('GET', `/api/cash-accounts/${id}`),
      ACCOUNTS.find((account) => account.id === id) ?? null,
    );
  };

  it('danh sách có số dư, và nói rõ khi số dư chung hoặc không xem được', async () => {
    screen = financeScreen(ALL);
    await screen.open('/finance/cash-accounts');
    await screen.reply(screen.request('GET', '/api/cash-accounts'), pageOf(ACCOUNTS));
    await screen.reply(screen.request('GET', '/api/cash-accounts/balances'), [
      { cashAccountId: CASH, balance: '1500000', sharedWith: ['QTM2'] },
      { cashAccountId: BANK, balance: null, sharedWith: [] },
    ]);
    expect(screen.text('table')).toContain('1.500.000');
    expect(screen.text('table')).toContain('Số dư chung với quỹ QTM2');
    expect(screen.text('table')).toContain('không hiện số dư');
  });

  it('thêm quỹ ngân hàng: chỉ tìm tài khoản 112, đổi loại thì bỏ số hiệu đã chọn', async () => {
    screen = financeScreen(ALL);
    await screen.open('/finance/cash-accounts/new');
    await select(screen, 'Loại', 'BANK');
    const ledger = screen.field('Tài khoản sổ cái');
    ledger.focus();
    await screen.type(ledger, '112');
    await new Promise((resolve) => setTimeout(resolve, 320));
    const asked = screen.request('GET', '/api/postable-accounts');
    expect(asked.request.params.getAll('prefixes')).toEqual(['112']);
    await screen.reply(asked, { items: [{ code: '1121', name: 'Tiền gửi VND' }], more: false });
    document.querySelector<HTMLElement>('[role="option"]')?.click();
    await screen.settle();
    await pick(screen, 'Đơn vị giữ quỹ', '/api/org-units', [{ id: UNIT, code: 'CN', name: 'Chi nhánh' }]);
    await screen.type(screen.field('Mã quỹ'), 'VCB');
    await screen.type(screen.field('Tên'), 'Vietcombank');
    await screen.type(screen.field('Số tài khoản'), '0123');
    await screen.click('Lưu');
    const post = screen.request('POST', '/api/cash-accounts');
    expect(post.request.body).toEqual({
      kind: 'BANK',
      code: 'VCB',
      name: 'Vietcombank',
      ledgerAccountCode: '1121',
      orgUnitId: UNIT,
      bankName: null,
      bankAccountNo: '0123',
    });
    await screen.problem(post, 409, 'MEP-FIN-CODE-TAKEN');
    expect(screen.text('mep-record-frame')).toContain('Chi tiết lỗi');
    await select(screen, 'Loại', 'CASH');
    expect(screen.field('Tài khoản sổ cái').value).toBe('');
  });

  it('sổ quỹ: số đầu và cuối kỳ, xem thêm theo con trỏ, đổi ngày thì tải lại', async () => {
    await openPage(CASH, 'ledger');
    const entry = (id: string, balance: string) => ({
      id,
      entryDate: '2026-12-30',
      docType: 'RECEIPT',
      docId: `phieu-${id}`,
      docNo: `PT-${id}`,
      description: 'Thu',
      received: '100000',
      paid: '0',
      balance,
    });
    const book = { opening: '1000000', received: '200000', paid: '0', closing: '1200000', sharedWith: ['QTM2'] };
    const path = `/api/cash-accounts/${CASH}/ledger`;
    await screen.reply(screen.request('GET', path), {
      ...book,
      entries: { items: [entry('1', '1100000')], nextCursor: 'tiep' },
    });
    expect(screen.text('[data-testid="ledger-totals"]')).toContain('1.200.000');
    expect(screen.text()).toContain('dùng chung tài khoản sổ cái với quỹ QTM2');
    await screen.click('Xem thêm');
    const more = screen.request('GET', path);
    expect(more.request.params.get('cursor')).toBe('tiep');
    await screen.reply(more, { ...book, entries: { items: [entry('2', '1200000')], nextCursor: null } });
    expect(screen.text('mep-cash-ledger table')).toContain('Phiếu thu PT-1');
    expect(screen.text('mep-cash-ledger table')).toContain('Phiếu thu PT-2');
    expect(screen.buttons()).not.toContain('Xem thêm');
  });

  it('quỹ tiền mặt không có hai thẻ mẫu tệp', async () => {
    await openPage(CASH, 'statement');
    expect(screen.root().querySelector('mep-statement-layout-tab')).toBeNull();
    expect(screen.text('mep-tabs')).not.toContain('sao kê');
  });

  it('khai mẫu sao kê lần đầu: gửi If-Match "0", chỉ các cột của cách ghi tiền đang chọn', async () => {
    await openPage(BANK, 'statement');
    const path = `/api/cash-accounts/${BANK}/statement-layout`;
    await screen.problem(screen.request('GET', path), 404, 'MEP-API-NOT-FOUND');
    expect(screen.field('Cột ngày giao dịch').disabled).toBe(true);
    await screen.click('Khai mẫu');
    await screen.type(screen.field('Cột ngày giao dịch'), 'Ngày GD');
    await select(screen, 'Cách ghi số tiền', 'ONE');
    await screen.type(screen.field('Cột số tiền'), 'Số tiền');
    const name = screen.root().querySelector<HTMLInputElement>('mep-line-grid input');
    if (name === null) {
      throw new Error('Không thấy ô tiêu đề cột diễn giải');
    }
    await screen.type(name, 'Nội dung');
    await screen.click('Lưu');
    const put = screen.request('PUT', path);
    expect(put.request.headers.get('If-Match')).toBe('"0"');
    expect(put.request.body).toEqual({
      dateColumn: 'Ngày GD',
      dateFormat: 'DMY_SLASH',
      descriptionColumns: ['Nội dung'],
      refColumn: null,
      balanceColumn: null,
      debitColumn: null,
      creditColumn: null,
      amountColumn: 'Số tiền',
      thousandsSeparator: 'COMMA',
      csvDelimiter: 'COMMA',
    });
    await screen.reply(put, put.request.body as object, 1);
    expect(screen.buttons()).toContain('Sửa mẫu');
    expect(screen.field('Cột ngày giao dịch').value).toBe('Ngày GD');
  });

  it('mẫu chuyển tiền: hiện mẫu chung khi chưa khai, chặn khi thiếu cột bắt buộc', async () => {
    await openPage(BANK, 'transfer');
    const path = `/api/cash-accounts/${BANK}/transfer-layout`;
    await screen.reply(
      screen.request('GET', path),
      {
        fileFormat: 'XLSX',
        contentMaxLength: 200,
        maxRows: 1000,
        bankCodes: [],
        columns: [
          { title: 'Số TK', field: 'ACCOUNT_NO' },
          { title: 'Tên', field: 'ACCOUNT_HOLDER' },
          { title: 'Tiền', field: 'AMOUNT' },
        ],
      },
      0,
    );
    expect(screen.text()).toContain('đang dùng mẫu chung');
    await screen.click('Khai mẫu');
    await screen.click('Lưu');
    expect(screen.text()).toContain('Thiếu cột: nội dung chuyển khoản.');
    expect(screen.pending(path)).toEqual([]);
  });

  it('không có quyền sửa thì chỉ xem mẫu', async () => {
    await openPage(BANK, 'statement', ['finance.cash-account:read']);
    await screen.problem(
      screen.request('GET', `/api/cash-accounts/${BANK}/statement-layout`),
      404,
      'MEP-API-NOT-FOUND',
    );
    expect(screen.buttons()).not.toContain('Khai mẫu');
  });

  it('ngừng dùng giữ nguyên các thông tin khác', async () => {
    await openPage(CASH, 'info');
    await screen.click('Ngừng dùng');
    const { name } = cashAccount();
    expect(screen.request('PUT', `/api/cash-accounts/${CASH}`).request.body).toEqual({
      name,
      bankName: null,
      bankAccountNo: null,
      status: 'INACTIVE',
    });
  });
});
