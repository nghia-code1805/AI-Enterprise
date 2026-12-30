import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { ApiClient } from '@api/api-client';
import { of } from 'rxjs';
import { MepRelatedDocuments } from './mep-related-documents';

describe('MepRelatedDocuments', () => {
  it('chứng từ được duyệt trong lúc trang đang mở: số hiện ra, không phải tải lại trang', async () => {
    let code: string | null = null;
    const get = vi.fn(() => of([{ id: 'px1', code, name: '', inactive: false }]));
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: ApiClient, useValue: { get } }],
    });
    const fixture = TestBed.createComponent(MepRelatedDocuments);
    const show = async (status: 'PENDING' | 'POSTED'): Promise<string> => {
      fixture.componentRef.setInput('documents', [{ type: 'STOCK_ISSUE', id: 'px1', canOpen: true, status }]);
      fixture.detectChanges();
      await new Promise((resolve) => setTimeout(resolve));
      fixture.detectChanges();
      return (fixture.nativeElement as HTMLElement).querySelector('a')?.textContent.trim() ?? '';
    };
    expect(await show('PENDING')).toBe('Phiếu xuất kho (chưa có số)');
    code = 'PXK-2026-000001';
    expect(await show('POSTED')).toBe('Phiếu xuất kho PXK-2026-000001');
  });
});
