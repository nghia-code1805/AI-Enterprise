import type { PostingEventView } from '@api/generated';
import { linkTo } from '@core/testing/documents';
import { pageOf } from '@core/testing/forms';
import type { Screen } from '@core/testing/screen';
import { accountingScreen } from '../common/accounting-screen';
import { fixOf } from './posting-fix';

const ID = '01900000-0000-7000-8000-0000000000e1';
const URL = `/api/posting-events/${ID}`;
const CLERK = ['accounting.posting-event:read', 'accounting.posting-event:post', 'accounting.posting-rule:read'];
const CHIEF = [...CLERK, 'accounting.posting-event:cancel', 'accounting.posting-rule:create'];

const event = (extra: Partial<PostingEventView> = {}): PostingEventView => ({
  id: ID,
  eventId: 'e',
  eventType: 'sales.SalesInvoiceIssued',
  eventCode: 'SAL-INV',
  status: 'ERROR',
  errorCode: 'MEP-ACC-POSTING-RULE-NOT-FOUND',
  errorDetail: 'Chưa có quy tắc hạch toán đang dùng cho SAL-INV có hiệu lực ở ngày 2026-12-31.',
  documentType: 'SALES_INVOICE',
  documentId: 'hd-1',
  docNo: 'HDB-2026-000001',
  docDate: '2026-12-31',
  journalEntryId: null,
  postingRuleId: null,
  ignoreReason: null,
  attempts: 1,
  createdAt: '2026-12-31T01:00:00Z',
  payload: { totalAmount: '3300000' },
  version: 2,
  ...extra,
});

describe('màn hình hạch toán lỗi', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  it('mặc định chỉ dòng còn lỗi; nêu chứng từ và lý do, không hiện mã lỗi', async () => {
    screen = accountingScreen(CLERK);
    await screen.open('/accounting/posting-events');
    const asked = screen.request('GET', '/api/posting-events');
    expect(asked.request.params.get('status')).toBe('ERROR');
    await screen.reply(asked, pageOf([event()]));
    expect(screen.text('mep-data-table')).toContain('Hóa đơn bán HDB-2026-000001');
    expect(screen.text('mep-data-table')).toContain('Chưa có quy tắc hạch toán');
    expect(screen.text()).not.toContain('MEP-ACC');
    await screen.go('/accounting/posting-events?state=ALL');
    expect(screen.request('GET', '/api/posting-events').request.params.has('status')).toBe(false);
  });

  it('chạy lại cả trang: lần lượt từ dòng cũ, một dòng hỏng không cản dòng sau', async () => {
    screen = accountingScreen(CLERK);
    await screen.open('/accounting/posting-events');
    const rows = [event({ id: 'moi' }), event({ id: 'giua' }), event({ id: 'cu', version: 5 })];
    await screen.reply(screen.request('GET', '/api/posting-events'), pageOf(rows));
    await screen.click('Chạy lại 3 dòng đang hiện');
    const oldest = screen.request('POST', '/api/posting-events/cu/retry');
    expect(oldest.request.headers.get('If-Match')).toBe('"5"');
    expect(screen.pending('/api/posting-events/giua/retry')).toEqual([]);
    await screen.reply(oldest, event({ status: 'POSTED' }));
    await screen.problem(screen.request('POST', '/api/posting-events/giua/retry'), 409, 'MEP-API-CONFLICT');
    await screen.reply(screen.request('POST', '/api/posting-events/moi/retry'), event());
    expect(screen.notifier.infos).toEqual(['1 dòng đã vào sổ']);
    expect(screen.pending('/api/posting-events')).toHaveLength(1);
  });

  const open = async (permissions: readonly string[], view: PostingEventView) => {
    screen = accountingScreen(permissions);
    await screen.open(`/accounting/posting-events/${ID}`);
    await screen.reply(screen.request('GET', URL), view, 2);
  };

  it('thiếu quy tắc: kế toán trưởng có liên kết thêm quy tắc đúng loại và đúng ngày', async () => {
    await open(CHIEF, event());
    expect(screen.text('[data-testid="posting-error"]')).toContain('Chưa có quy tắc hạch toán');
    expect(linkTo(screen, 'Thêm quy tắc')).toBe(
      '/accounting/posting-rules/new?eventCode=SAL-INV&effectiveFrom=2026-12-31',
    );
    expect(linkTo(screen, 'Hóa đơn bán HDB-2026-000001')).toBe('/sales/invoices/hd-1');
  });

  it('kế toán viên không được mời thêm quy tắc và không bỏ qua được', async () => {
    await open(CLERK, event());
    expect(linkTo(screen, 'Thêm quy tắc')).toBeNull();
    expect(screen.buttons()).toEqual(['Chạy lại']);
  });

  it('chạy lại mà vẫn lỗi thì hiện lý do mới', async () => {
    await open(CLERK, event());
    await screen.click('Chạy lại');
    const sent = screen.request('POST', `${URL}/retry`);
    expect(sent.request.headers.get('If-Match')).toBe('"2"');
    await screen.reply(
      sent,
      event({ errorCode: 'MEP-ACC-PERIOD-NOT-OPEN', errorDetail: 'Kỳ 12/2026 đã khóa.', attempts: 2 }),
      3,
    );
    expect(screen.notifier.infos).toEqual(['Vẫn chưa vào sổ được']);
    expect(screen.text('[data-testid="posting-error"]')).toContain('Kỳ 12/2026 đã khóa.');
  });

  it('bỏ qua cần lý do; xong thì hết nút', async () => {
    await open(CHIEF, event());
    screen.notifier.answer = { comment: 'Đã ghi bằng phiếu kế toán' };
    await screen.click('Bỏ qua');
    const sent = screen.request('POST', `${URL}/ignore`);
    expect(sent.request.body).toEqual({ reason: 'Đã ghi bằng phiếu kế toán' });
    await screen.reply(sent, event({ status: 'IGNORED', ignoreReason: 'Đã ghi bằng phiếu kế toán' }), 3);
    expect(screen.text()).toContain('Lý do bỏ qua');
    expect(screen.buttons()).toEqual([]);
  });

  it('mỗi lỗi hạch toán thường gặp đều có lời chỉ chỗ sửa', () => {
    screen = accountingScreen(CLERK);
    const all = () => true;
    for (const code of [
      'POSTING-RULE-NOT-FOUND',
      'POSTING-FIELD-INVALID',
      'PERIOD-NOT-OPEN',
      'ACCOUNT-NOT-POSTABLE',
      'UNBALANCED',
      'PARTNER-REQUIRED',
      'PRODUCTION-ORDER-INVALID',
      'REVERSAL-BLOCKED',
      'ENTRY-BEFORE-OPENING',
    ]) {
      expect(fixOf(event({ errorCode: `MEP-ACC-${code}`, postingRuleId: 'qt' }), all)?.text, code).toBeTruthy();
    }
    expect(fixOf(event({ errorCode: 'MEP-ACC-UNBALANCED', postingRuleId: 'qt' }), all)?.link?.path).toBe(
      '/accounting/posting-rules/qt',
    );
    expect(fixOf(event({ errorCode: 'MEP-LA' }), all)).toBeNull();
  });
});
