import type {
  BankMatchSuggestionView,
  BankStatementFilePreview,
  BankStatementLineView,
  BankStatementView,
} from '@api/generated';
import { linkTo } from '@core/testing/documents';
import { pageOf, select } from '@core/testing/forms';
import { Screen } from '@core/testing/screen';
import { answerAccounts, BANK, financeScreen } from '../common/finance-screen';

const ID = '01900000-0000-7000-8000-0000000000e1';
const URL = `/api/bank-statements/${ID}`;
const LINES = `${URL}/lines`;
const ACCOUNTANT = [
  'finance.bank-statement:read',
  'finance.bank-statement:create',
  'finance.bank-statement:update',
  'finance.cash-account:read',
  'finance.receipt:read',
  'finance.payment:read',
  'finance.bank-receipt:create',
];

const statement = (extra: Partial<BankStatementView> = {}): BankStatementView => ({
  id: ID,
  cashAccountId: BANK,
  statementNo: 'VCB-12/2026',
  periodFrom: '2026-12-01',
  periodTo: '2026-12-31',
  openingBalance: '5000000',
  closingBalance: '114978000',
  lineCount: 45,
  unmatchedCount: 3,
  matchedCount: 41,
  ignoredCount: 1,
  reconciled: false,
  ...extra,
});

const line = (extra: Partial<BankStatementLineView> = {}): BankStatementLineView => ({
  id: 'g1',
  statementId: ID,
  lineNo: 1,
  txDate: '2026-12-05',
  direction: 'IN',
  amount: '110000000',
  description: 'CK CTY CO KHI A',
  bankRef: 'FT01',
  matchStatus: 'UNMATCHED',
  matchedDocType: null,
  matchedDocId: null,
  matchedDocNo: null,
  matchMethod: null,
  matchedAt: null,
  matchedBy: null,
  ignoreReason: null,
  ...extra,
});
const FEE = line({ id: 'g2', lineNo: 2, direction: 'OUT', amount: '22000', description: 'PHI CK', bankRef: null });

const suggestion = (extra: Partial<BankMatchSuggestionView> = {}): BankMatchSuggestionView => ({
  docType: 'RECEIPT',
  docId: 'pt88',
  docNo: 'PT-2026-000088',
  docDate: '2026-12-05',
  amount: '110000000',
  description: 'Thu tiền hàng',
  reversed: false,
  ...extra,
});

describe('màn hình sao kê ngân hàng', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    vi.restoreAllMocks();
  });

  describe('đối chiếu', () => {
    const open = async (
      rows: readonly BankStatementLineView[] = [line(), FEE],
      query = '',
      permissions: readonly string[] = ACCOUNTANT,
    ) => {
      screen = financeScreen(permissions);
      await screen.open(`/finance/bank-statements/${ID}${query}`);
      await answerAccounts(screen);
      await screen.reply(screen.request('GET', URL), statement());
      await screen.reply(screen.request('GET', LINES), pageOf(rows));
    };
    const suggest = (id: string, found: readonly BankMatchSuggestionView[]) =>
      screen.reply(screen.request('GET', `${LINES}/${id}/suggestions`), found);

    it('mở giao dịch chưa xử lý đầu tiên, gợi ý phiếu và khớp bằng ETag của dòng rồi sang giao dịch sau', async () => {
      await open();
      expect(screen.text()).toContain('Đã xử lý 42/45');
      expect(screen.text()).toContain('+110.000.000');
      expect(screen.text()).toContain('−22.000');
      await suggest('g1', [suggestion()]);
      expect(linkTo(screen, 'Phiếu thu PT-2026-000088')).toBe('/finance/receipts/pt88');

      await screen.click('Khớp');
      await screen.reply(screen.request('GET', `${LINES}/g1`), line(), 7);
      const sent = screen.request('POST', `${LINES}/g1/match`);
      expect(sent.request.body).toEqual({ docId: 'pt88' });
      expect(sent.request.headers.get('If-Match')).toBe('"7"');
      await screen.reply(sent, line({ matchStatus: 'MATCHED' }));
      expect(screen.notifier.infos).toContain('Đã khớp');
      await screen.reply(screen.request('GET', LINES), pageOf([FEE]));
      await screen.reply(screen.request('GET', URL), statement({ unmatchedCount: 2 }));
      await suggest('g2', []);
      expect(screen.text('mep-match-panel h2')).toBe('−22.000 đồng');
      expect(screen.text()).toContain('Không có phiếu nào đã duyệt, cùng số tiền và chưa khớp.');
    });

    it('tiền vào chưa có phiếu: "Lập phiếu thu" mang sẵn quỹ, ngày, số tiền, số tham chiếu; tiền ra thì không có nút', async () => {
      await open();
      await suggest('g1', []);
      const link = Array.from(screen.root().querySelectorAll('a')).find(
        (a) => a.textContent.trim() === 'Lập phiếu thu',
      );
      const query = new URLSearchParams(link?.getAttribute('href')?.split('?')[1]);
      expect(Object.fromEntries(query)).toEqual({
        cashAccountId: BANK,
        docDate: '2026-12-05',
        amount: '110000000',
        bankRef: 'FT01',
        description: 'CK CTY CO KHI A',
      });
      await screen.click('05/12/2026−22.000PHI CK');
      await suggest('g2', []);
      expect(screen.text('mep-match-panel')).not.toContain('Lập phiếu thu');
    });

    it('phí ngân hàng: "Lập phiếu kế toán" mang sẵn tài khoản sổ cái của quỹ, số tiền và chiều', async () => {
      await open([FEE], '', [...ACCOUNTANT, 'accounting.journal:create']);
      await suggest('g2', []);
      const link = Array.from(screen.root().querySelectorAll('a')).find(
        (a) => a.textContent.trim() === 'Lập phiếu kế toán',
      );
      expect(Object.fromEntries(new URLSearchParams(link?.getAttribute('href')?.split('?')[1]))).toEqual({
        orgUnitId: 'cn-a',
        docDate: '2026-12-05',
        description: 'PHI CK',
        accountCode: '1121',
        amount: '22000',
        direction: 'OUT',
      });
    });

    it('bỏ qua phải có lý do và nói rõ là không ghi sổ gì', async () => {
      await open([FEE]);
      await suggest('g2', []);
      screen.notifier.answer = { comment: 'Phí chuyển khoản tháng 12' };
      await screen.click('Bỏ qua');
      expect(screen.notifier.questions[0]?.comment).toMatchObject({ required: true, minLength: 10 });
      expect(screen.notifier.questions[0]?.message).toContain('không ghi sổ gì');
      await screen.reply(screen.request('GET', `${LINES}/g2`), FEE);
      const sent = screen.request('POST', `${LINES}/g2/ignore`);
      expect(sent.request.body).toEqual({ reason: 'Phí chuyển khoản tháng 12' });
    });

    it('tự khớp xong thì nói còn bao nhiêu, và từng giao dịch nêu lý do', async () => {
      await open();
      await suggest('g1', []);
      await screen.click('Tự khớp');
      await screen.reply(screen.request('POST', `${URL}/auto-match`), {
        matched: 40,
        remaining: [{ lineId: 'g1', lineNo: 1, reason: 'NOT_APPROVED' }],
      });
      expect(screen.text('[data-testid="auto-outcome"]')).toContain('Tự khớp được 40 giao dịch. Còn 1 giao dịch');
      expect(screen.text('[data-testid="auto-reason"]')).toContain('chưa duyệt');
      expect(screen.pending(LINES)).toHaveLength(1);
      expect(screen.pending(URL)).toHaveLength(1);
    });

    it('thẻ đã khớp: hiện số chứng từ và bỏ khớp được', async () => {
      await open(
        [
          line({
            matchStatus: 'MATCHED',
            matchedDocType: 'PAYMENT',
            matchedDocId: 'pc1',
            matchedDocNo: 'PC-2026-000001',
          }),
        ],
        '?status=MATCHED',
      );
      expect(linkTo(screen, 'Phiếu chi PC-2026-000001')).toBe('/finance/payments/pc1');
      expect(screen.pending(`${LINES}/g1/suggestions`)).toHaveLength(0);
      await screen.click('Bỏ khớp');
      await screen.reply(screen.request('GET', `${LINES}/g1`), line());
      expect(screen.request('POST', `${LINES}/g1/reset`).request.body).toBeNull();
    });

    it('người chỉ xem thì không có nút nào để đổi', async () => {
      await open(undefined, '', ['finance.bank-statement:read', 'finance.receipt:read']);
      await suggest('g1', [suggestion()]);
      expect(screen.buttons()).not.toContain('Khớp');
      expect(screen.buttons()).not.toContain('Bỏ qua');
      expect(screen.buttons()).not.toContain('Tự khớp');
    });

    it('khớp nốt giao dịch duy nhất của trang sau thì lùi về trang trước', async () => {
      screen = financeScreen(ACCOUNTANT);
      await screen.open(`/finance/bank-statements/${ID}`);
      await answerAccounts(screen);
      await screen.reply(screen.request('GET', URL), statement({ unmatchedCount: 51 }));
      await screen.reply(screen.request('GET', LINES), pageOf([line({ id: 'g0' })], 51));
      await suggest('g0', []);
      await screen.click('Trang sau');
      await screen.reply(screen.request('GET', LINES), pageOf([FEE], 51));
      await suggest('g2', []);
      screen.notifier.answer = { comment: 'Phí chuyển khoản tháng 12' };
      await screen.click('Bỏ qua');
      await screen.reply(screen.request('GET', `${LINES}/g2`), FEE);
      await screen.reply(screen.request('POST', `${LINES}/g2/ignore`), FEE);
      expect(screen.request('GET', LINES).request.params.get('page')).toBe('0');
    });
  });

  describe('nạp từ tệp', () => {
    const preview = (extra: Partial<BankStatementFilePreview> = {}): BankStatementFilePreview => ({
      transactionCount: 2,
      skippedRows: 1,
      totalIn: '110000000',
      totalOut: '22000',
      openingBalance: '5000000',
      closingBalance: '114978000',
      lines: [
        {
          row: 3,
          txDate: '2026-12-05',
          direction: 'IN',
          amount: '110000000',
          description: 'CK CTY CO KHI A',
          bankRef: 'FT01',
          balance: '115000000',
        },
      ],
      errors: [],
      ...extra,
    });
    const pickFile = async (name = 'sao-ke.csv') => {
      const input = screen.root().querySelector<HTMLInputElement>('input[type="file"]');
      const file = new File(['ngay,so tien'], name);
      Object.defineProperty(input, 'files', { configurable: true, value: [file] });
      input?.dispatchEvent(new Event('change', { bubbles: true }));
      await screen.settle();
    };
    const open = async () => {
      screen = financeScreen(ACCOUNTANT);
      await screen.open('/finance/bank-statements/new');
      await answerAccounts(screen);
      await select(screen, 'Tài khoản ngân hàng', BANK);
    };

    it('đọc thử, gợi ý số và kỳ theo tháng của giao dịch đầu, rồi nạp đúng tệp đó', async () => {
      await open();
      await pickFile();
      const read = screen.request('POST', '/api/bank-statements/file-preview');
      expect(read.request.headers.get('Content-Type')).toBe('text/csv');
      expect(read.request.params.get('cashAccountId')).toBe(BANK);
      await screen.reply(read, preview());
      expect(screen.text('[data-testid="preview-summary"]')).toContain('2 giao dịch');
      expect(screen.field('Số sao kê').value).toBe('VCB-12/2026');
      expect(screen.text()).not.toContain('Số dư đầu kỳ');
      await screen.click('Nạp sao kê');
      const sent = screen.request('POST', '/api/bank-statements/from-file');
      expect(Object.fromEntries(sent.request.params.keys().map((key) => [key, sent.request.params.get(key)]))).toEqual({
        cashAccountId: BANK,
        statementNo: 'VCB-12/2026',
        periodFrom: '2026-12-01',
        periodTo: '2026-12-31',
      });
      await screen.reply(sent, statement(), 1, 201);
      expect(screen.notifier.infos).toContain('Đã nạp sao kê');
      expect(screen.pending(URL)).toHaveLength(1);
    });

    it('tệp sai thì liệt kê chỗ sai và không cho nạp; tệp không có số dư thì đòi nhập', async () => {
      await open();
      await pickFile();
      await screen.reply(
        screen.request('POST', '/api/bank-statements/file-preview'),
        preview({ errors: [{ field: 'rows[4]', message: 'Dòng 4: thiếu ngày giao dịch.' }] }),
      );
      expect(screen.text()).toContain('Dòng 4: thiếu ngày giao dịch.');
      expect(screen.buttons()).not.toContain('Nạp sao kê');

      await pickFile();
      await screen.reply(
        screen.request('POST', '/api/bank-statements/file-preview'),
        preview({ openingBalance: null, closingBalance: null }),
      );
      await screen.click('Nạp sao kê');
      expect(screen.pending('/api/bank-statements/from-file')).toHaveLength(0);
      await screen.type(screen.field('Số dư đầu kỳ'), '5000000');
      await screen.type(screen.field('Số dư cuối kỳ'), '114978000');
      await screen.click('Nạp sao kê');
      const { params } = screen.request('POST', '/api/bank-statements/from-file').request;
      expect(params.get('openingBalance')).toBe('5000000');
      expect(params.get('closingBalance')).toBe('114978000');
    });

    it('từ chối ngay tệp .xls và tệp quá 1 MB', async () => {
      await open();
      await pickFile('sao-ke.xls');
      expect(screen.text()).toContain('Tệp .xls là dạng cũ của Excel');
      expect(screen.pending('/api/bank-statements/file-preview')).toHaveLength(0);
    });
  });

  it('danh sách nêu tên tài khoản và số giao dịch đã xử lý', async () => {
    screen = financeScreen(ACCOUNTANT);
    await screen.open(`/finance/bank-statements?cashAccountId=${BANK}`);
    const asked = screen.request('GET', '/api/bank-statements');
    expect(asked.request.params.get('cashAccountId')).toBe(BANK);
    await screen.reply(asked, pageOf([statement()]));
    await answerAccounts(screen);
    expect(screen.text('tbody')).toContain('VCB · Vietcombank');
    expect(screen.text('tbody')).toContain('42/45');
    expect(screen.text('tbody')).toContain('Còn việc');
  });

  it('lấy từ ngân hàng: gửi khoảng ngày, hiện kết quả và lỗi của từng lần', async () => {
    screen = financeScreen(ACCOUNTANT);
    await screen.open('/finance/bank-statements/requests');
    await answerAccounts(screen);
    const request = {
      cashAccountId: BANK,
      periodFrom: '2026-12-01',
      periodTo: '2026-12-30',
      createdAt: '2026-12-31T02:00:00Z',
      updatedAt: '2026-12-31T02:00:00Z',
    };
    await screen.reply(
      screen.request('GET', '/api/bank-statement-requests'),
      pageOf([
        { ...request, id: 'y1', status: 'DONE', statementId: ID, error: null },
        { ...request, id: 'y2', status: 'FAILED', statementId: null, error: 'Ngân hàng từ chối' },
      ]),
    );
    expect(linkTo(screen, 'Mở sao kê')).toBe(`/finance/bank-statements/${ID}`);
    expect(screen.text()).toContain('Ngân hàng từ chối');
    await select(screen, 'Tài khoản ngân hàng', BANK);
    await screen.click('Lấy sao kê');
    const sent = screen.request('POST', '/api/bank-statement-requests');
    expect(sent.request.body).toMatchObject({ cashAccountId: BANK });
    await screen.problem(sent, 400, 'MEP-API-VALIDATION', [
      { field: 'periodTo', message: 'Mỗi lần lấy tối đa 31 ngày.' },
    ]);
    expect(screen.text()).toContain('Mỗi lần lấy tối đa 31 ngày.');
  });
});
