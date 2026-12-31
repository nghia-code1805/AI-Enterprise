import type { PostingRuleLineView, PostingRuleView } from '@api/generated';
import { linkTo } from '@core/testing/documents';
import { pageOf } from '@core/testing/forms';
import type { Screen } from '@core/testing/screen';
import { accountingScreen, cell, pickAccount } from '../common/accounting-screen';

const ID = '01900000-0000-7000-8000-0000000000f1';
const URL = `/api/posting-rules/${ID}`;
const CHIEF = ['accounting.posting-rule:read', 'accounting.posting-rule:create', 'accounting.posting-rule:update'];

const line = (extra: Partial<PostingRuleLineView>): PostingRuleLineView => ({
  lineNo: 1,
  side: 'DEBIT',
  accountCode: null,
  accountField: null,
  amountField: 'amount',
  foreachField: null,
  partnerType: null,
  partnerField: null,
  orgUnitField: null,
  settleDocType: null,
  settleDocField: null,
  productionOrderField: null,
  ...extra,
});
const RULE: PostingRuleView = {
  id: ID,
  eventCode: 'FIN-RCV',
  effectiveFrom: '2000-01-01',
  description: 'Thu tiền khách hàng',
  status: 'ACTIVE',
  version: 4,
  lines: [
    line({ accountField: 'cashAccountCode' }),
    line({
      lineNo: 2,
      side: 'CREDIT',
      accountCode: '131',
      amountField: 'line.amount',
      foreachField: 'salesInvoiceLines',
      partnerType: 'CUSTOMER',
      partnerField: 'customerId',
      settleDocType: 'SALES_INVOICE',
      settleDocField: 'line.settleDocId',
    }),
  ],
};

describe('màn hình quy tắc hạch toán', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  it('đọc từng dòng thành lời', async () => {
    screen = accountingScreen(['accounting.posting-rule:read']);
    await screen.open(`/accounting/posting-rules/${ID}`);
    await screen.reply(screen.request('GET', URL), RULE);
    const rows = Array.from(screen.root().querySelectorAll('tbody tr')).map((row) => row.textContent);
    expect(rows[0]).toContain('lấy từ cashAccountCode');
    expect(rows[1]).toContain(
      'mỗi dòng của salesInvoiceLines một dòng bút toán; theo khách hàng; đóng công nợ của hóa đơn bán',
    );
    expect(screen.buttons()).toEqual([]);
  });

  it('thêm từ sự kiện lỗi: có sẵn loại và ngày; lõi báo thiếu bên Có thì hiện dưới bảng', async () => {
    screen = accountingScreen(CHIEF);
    await screen.open('/accounting/posting-rules/new?eventCode=SAL-INV&effectiveFrom=2026-12-31');
    expect(screen.field('Loại chứng từ').value).toBe('SAL-INV');
    expect(screen.field('Hiệu lực từ').value).toBe('31/12/2026');
    await screen.type(screen.field('Diễn giải'), 'Bán hàng');
    await pickAccount(screen, 0, '131');
    await screen.type(cell(screen, 0, 'amountField'), 'totalAmount');
    await pickAccount(screen, 1, '511');
    await screen.type(cell(screen, 1, 'amountField'), 'netAmount');
    await screen.click('Lưu');
    const sent = screen.request('POST', '/api/posting-rules');
    expect(sent.request.body).toMatchObject({
      eventCode: 'SAL-INV',
      effectiveFrom: '2026-12-31',
      description: 'Bán hàng',
      lines: [
        { side: 'DEBIT', accountCode: '131', accountField: null, amountField: 'totalAmount' },
        { side: 'CREDIT', accountCode: '511', amountField: 'netAmount', settleDocType: null },
      ],
    });
    await screen.problem(sent, 422, 'MEP-ACC-POSTING-RULE-INVALID', [
      { field: 'lines', message: 'Quy tắc phải có ít nhất một dòng Nợ và một dòng Có.' },
    ]);
    expect(screen.text()).toContain('ít nhất một dòng Nợ và một dòng Có');
  });

  it('chép thành quy tắc mới: giữ mọi dòng, kể cả cột ít dùng', async () => {
    screen = accountingScreen(CHIEF);
    await screen.open(`/accounting/posting-rules/new?from=${ID}`);
    await screen.reply(screen.request('GET', URL), RULE);
    expect(cell(screen, 1, 'settleDocType').value).toBe('SALES_INVOICE');
    await screen.type(screen.field('Hiệu lực từ'), '01/01/2027');
    await screen.click('Lưu');
    const { lines, ...head } = screen.request('POST', '/api/posting-rules').request.body as PostingRuleView;
    expect(head).toEqual({ eventCode: 'FIN-RCV', effectiveFrom: '2027-01-01', description: 'Thu tiền khách hàng' });
    expect(lines).toEqual(
      RULE.lines.map((rule) => Object.fromEntries(Object.entries(rule).filter(([key]) => key !== 'lineNo'))),
    );
  });

  it('sửa thì không đổi được loại và ngày; ngừng dùng có hỏi', async () => {
    screen = accountingScreen(CHIEF);
    await screen.open(`/accounting/posting-rules/${ID}`);
    await screen.reply(screen.request('GET', URL), RULE, 4);
    expect(linkTo(screen, 'Chép thành quy tắc từ ngày khác')).toBe(`/accounting/posting-rules/new?from=${ID}`);
    await screen.click('Sửa');
    expect(() => screen.field('Hiệu lực từ')).toThrow();
    await screen.type(screen.field('Diễn giải'), 'Thu tiền');
    await screen.click('Lưu');
    const saved = screen.request('PUT', URL);
    expect(saved.request.headers.get('If-Match')).toBe('"4"');
    expect(Object.keys(saved.request.body as object).sort()).toEqual(['description', 'lines']);
    await screen.reply(saved, { ...RULE, description: 'Thu tiền' }, 5);
    await screen.click('Ngừng dùng');
    expect(screen.notifier.questions[0]?.title).toBe('Ngừng dùng quy tắc này?');
    expect(screen.request('POST', `${URL}/deactivate`).request.headers.get('If-Match')).toBe('"5"');
  });

  it('danh sách hiện tên loại chứng từ, không mời chọn loại không cần quy tắc', async () => {
    screen = accountingScreen(CHIEF);
    await screen.open('/accounting/posting-rules');
    await screen.reply(screen.request('GET', '/api/posting-rules'), pageOf([RULE]));
    expect(screen.text('mep-data-table')).toContain('Thu tiền khách hàng');
    const options = Array.from(screen.root().querySelectorAll('option')).map(({ value }) => value);
    expect(options).toContain('FIN-RCV');
    expect(options).not.toContain('FIN-RCV-REV');
  });
});
