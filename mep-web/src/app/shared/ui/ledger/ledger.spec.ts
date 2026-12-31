import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { ApiClient } from '@api/api-client';
import { of } from 'rxjs';
import { MepDocumentEntries } from './mep-document-entries';
import { MepLedgerLine } from './mep-ledger-lines';

const line = (extra: Partial<MepLedgerLine>): MepLedgerLine => ({
  lineNo: 1,
  accountCode: '1122',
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

describe('mep-document-entries', () => {
  async function render(entries: unknown) {
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: ApiClient, useValue: { get: () => of([]) } }],
    });
    const fixture = TestBed.createComponent(MepDocumentEntries);
    fixture.componentRef.setInput('entries', entries);
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    return { fixture, root, text: root.textContent.replace(/\s+/g, ' ').trim() };
  }

  it('chưa ghi sổ thì không hiện gì; ghi sổ mà không có bút toán thì nói vậy', async () => {
    const { fixture, text } = await render(null);
    expect(text).toBe('');
    fixture.componentRef.setInput('entries', []);
    await fixture.whenStable();
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('không có bút toán trong sổ cái');
  });

  it('mỗi bút toán là một liên kết sang sổ cái, kèm định khoản, số ngoại tệ và tổng', async () => {
    const { root, text } = await render([
      {
        entry: { id: 'bt', entryDate: '2026-12-31', reversalOfId: 'goc' },
        lines: [
          line({ debit: '2540000', currency: 'USD', fxAmount: '100', fxRate: '25400' }),
          line({ lineNo: 2, accountCode: '515', credit: '2540000' }),
        ],
      },
    ]);
    expect(root.querySelector('a')?.getAttribute('href')).toBe('/accounting/entries/bt');
    expect(text).toContain('(đảo)');
    expect(text).toContain('100 USD, tỷ giá 25.400');
    // Ô của bên không ghi thì để trống, không hiện số 0.
    const cells = Array.from(root.querySelectorAll('tbody tr:first-child td')).map((cell) => cell.textContent.trim());
    expect(cells.slice(-2)).toEqual(['2.540.000', '']);
    expect(root.querySelector('tfoot')?.textContent).toContain('2.540.000');
  });

  it('tải lỗi thì mời thử lại', async () => {
    const { fixture, root } = await render('failed');
    const retried = vi.fn();
    fixture.componentInstance.retry.subscribe(retried);
    root.querySelector('button')?.click();
    expect(retried).toHaveBeenCalledOnce();
  });
});
