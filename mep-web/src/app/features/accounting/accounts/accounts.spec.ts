import type { AccountView, SystemAccountView } from '@api/generated';
import { linkTo } from '@core/testing/documents';
import { pageOf, select } from '@core/testing/forms';
import type { Screen } from '@core/testing/screen';
import { accountingScreen } from '../common/accounting-screen';

const ID = '01900000-0000-7000-8000-0000000000d1';
const CATALOG: SystemAccountView[] = [
  { code: '112', name: 'Tiền gửi không kỳ hạn', level: 1, leaf: false, parentCode: null },
  { code: '1121', name: 'Tiền Việt Nam', level: 2, leaf: true, parentCode: '112' },
  { code: '131', name: 'Phải thu của khách hàng', level: 1, leaf: true, parentCode: null },
];
const account = (extra: Partial<AccountView> = {}): AccountView => ({
  id: ID,
  code: '1121-VCB',
  name: 'Tiền gửi Vietcombank',
  catalogCode: '1121',
  systemCode: '112',
  parentId: null,
  reportTag: null,
  status: 'ACTIVE',
  ...extra,
});
const CHIEF = ['accounting.account:read', 'accounting.account:create', 'accounting.account:update'];

describe('màn hình hệ thống tài khoản', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  const answerTree = async (details: AccountView[] = [account()]) => {
    await screen.reply(screen.request('GET', '/api/system-accounts'), CATALOG);
    await screen.reply(screen.request('GET', '/api/accounts'), pageOf(details));
  };
  const rows = () =>
    Array.from(screen.root().querySelectorAll('mep-tree-table tbody tr')).map((row) =>
      row.textContent.replace(/\s+/g, ' ').trim(),
    );

  it('tài khoản chi tiết nằm dưới tài khoản của Thông tư 99; chỉ nó có trang riêng', async () => {
    screen = accountingScreen(CHIEF);
    await screen.open('/accounting/accounts');
    await answerTree();
    const shown = rows();
    expect(shown.map((text) => /\d{3,4}(-VCB)?/.exec(text)?.[0])).toEqual(['112', '1121', '1121-VCB', '131']);
    expect(shown[2]).toContain('Đang dùng');
    expect(shown[1]).not.toContain('Đang dùng');
    expect(linkTo(screen, '1121-VCB')).toBe(`/accounting/accounts/${ID}`);
    expect(linkTo(screen, '1121')).toBeNull();
  });

  it('chỉ mở cấp dưới ở tài khoản cấp cuối và tài khoản chi tiết đang dùng', async () => {
    screen = accountingScreen(CHIEF);
    await screen.open('/accounting/accounts');
    await answerTree([account(), account({ id: 'cu', code: '1121-CU', status: 'INACTIVE' })]);
    const targets = Array.from(screen.root().querySelectorAll('a'))
      .map((a) => a.getAttribute('href') ?? '')
      .filter((href) => href.includes('under='));
    expect(targets).toEqual([
      '/accounting/accounts/new?under=1121',
      '/accounting/accounts/new?under=1121-VCB',
      '/accounting/accounts/new?under=131',
    ]);
  });

  it('tìm không phân biệt dấu và hiện đường đi; lọc riêng tài khoản tự mở', async () => {
    screen = accountingScreen(['accounting.account:read']);
    await screen.open('/accounting/accounts?q=vietcom');
    await answerTree();
    expect(rows()).toHaveLength(1);
    expect(rows()[0]).toContain('112 › 1121');
    await screen.go('/accounting/accounts?show=own');
    expect(rows()).toHaveLength(1);
    expect(linkTo(screen, 'Mở tài khoản chi tiết')).toBeNull();
  });

  it('mở tài khoản dưới một tài khoản chi tiết thì gửi kèm tài khoản cha', async () => {
    screen = accountingScreen(CHIEF);
    await screen.open('/accounting/accounts/new?under=1121-VCB');
    await answerTree();
    expect(screen.field('Số hiệu').value).toBe('1121-VCB');
    await screen.type(screen.field('Số hiệu'), '1121-VCB-01');
    await screen.type(screen.field('Tên'), 'VCB Hà Nội');
    await select(screen, 'Lên báo cáo tài chính ở', 'CASH_EQUIVALENT');
    await screen.click('Lưu');
    const sent = screen.request('POST', '/api/accounts');
    expect(sent.request.body).toEqual({
      catalogCode: '1121',
      parentId: ID,
      code: '1121-VCB-01',
      name: 'VCB Hà Nội',
      reportTag: 'CASH_EQUIVALENT',
    });
    await screen.problem(sent, 409, 'MEP-ACC-CODE-TAKEN');
    expect(screen.text()).toContain('Chi tiết lỗi');
    expect(screen.field('Số hiệu').getAttribute('aria-invalid')).toBe('true');
  });

  it('sửa tên thì giữ trạng thái; ngừng dùng thì giữ nội dung', async () => {
    screen = accountingScreen(CHIEF);
    await screen.open(`/accounting/accounts/${ID}`);
    await screen.reply(screen.request('GET', `/api/accounts/${ID}`), account({ reportTag: 'LONG_TERM' }));
    expect(screen.pending('/api/system-accounts')).toEqual([]);
    expect(screen.text()).toContain('Dài hạn');
    await screen.click('Sửa');
    await screen.type(screen.field('Tên'), 'Tên mới');
    await screen.click('Lưu');
    const saved = screen.request('PUT', `/api/accounts/${ID}`);
    expect(saved.request.body).toEqual({ name: 'Tên mới', reportTag: 'LONG_TERM', status: 'ACTIVE' });
    await screen.reply(saved, account({ name: 'Tên mới', reportTag: 'LONG_TERM' }), 2);
    await screen.click('Ngừng dùng');
    expect(screen.request('PUT', `/api/accounts/${ID}`).request.body).toEqual({
      name: 'Tên mới',
      reportTag: 'LONG_TERM',
      status: 'INACTIVE',
    });
  });
});
