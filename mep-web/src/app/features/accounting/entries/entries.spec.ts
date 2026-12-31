import { linkTo } from '@core/testing/documents';
import { pageOf } from '@core/testing/forms';
import type { Screen } from '@core/testing/screen';
import { accountingScreen } from '../common/accounting-screen';

const entry = {
  id: 'bt',
  entryDate: '2026-12-31',
  sourceType: 'EVENT',
  sourceDocType: 'SALES_INVOICE',
  sourceDocId: '01900000-0000-7000-8000-0000000000d1',
  sourceDocNo: 'HDB-2026-000001',
  sourceEventId: 'e',
  description: 'Bán hàng',
  orgUnitId: 'cn-a',
  fiscalPeriodId: 'ky',
  totalAmount: '3300000',
  reversalOfId: null,
  createdAt: '2026-12-31T01:00:00Z',
  createdBy: 'u',
};
const line = { lineNo: 1, description: null, partnerType: null, partnerId: null, orgUnitId: null };

describe('màn hình sổ cái', () => {
  let screen: Screen;
  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  it('danh sách không có cột trạng thái, nêu chứng từ và lọc theo nguồn', async () => {
    screen = accountingScreen(['accounting.journal:read']);
    await screen.open('/accounting/entries?source=EVENT');
    const asked = screen.request('GET', '/api/journal-entries');
    expect(asked.request.params.get('source')).toBe('EVENT');
    await screen.reply(asked, pageOf([entry]));
    expect(screen.text('mep-document-list')).toContain('Hóa đơn bán HDB-2026-000001');
    expect(screen.root().querySelector('select[aria-label="Trạng thái"]')).toBeNull();
  });

  it('chi tiết: định khoản, tổng hai bên, liên kết về chứng từ', async () => {
    screen = accountingScreen(['accounting.journal:read']);
    await screen.open('/accounting/entries/bt');
    await screen.reply(screen.request('GET', '/api/journal-entries/bt'), {
      entry,
      lines: [
        {
          ...line,
          accountCode: '131',
          debit: '3300000',
          credit: '0',
          partnerType: 'CUSTOMER',
          partnerId: 'kh',
          productionOrderId: null,
          currency: null,
          fxAmount: null,
          fxRate: null,
        },
        {
          ...line,
          lineNo: 2,
          accountCode: '511',
          debit: '0',
          credit: '3300000',
          productionOrderId: null,
          currency: null,
          fxAmount: null,
          fxRate: null,
        },
      ],
    });
    await screen.nameLabels();
    expect(screen.text('mep-ledger-lines')).toContain('tên-kh');
    expect(screen.text('mep-ledger-lines tfoot')).toBe('Cộng3.300.0003.300.000');
    expect(linkTo(screen, 'Hóa đơn bán HDB-2026-000001')).toBe(`/sales/invoices/${entry.sourceDocId}`);
  });
});
