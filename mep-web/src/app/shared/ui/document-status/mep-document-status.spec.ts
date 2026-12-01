import { TestBed } from '@angular/core/testing';
import { DOCUMENT_STATUSES } from '@shared/document';
import { DOCUMENT_STATUS_SEVERITY, MepDocumentStatus } from './mep-document-status';

async function render(status: string | null | undefined) {
  const fixture = TestBed.createComponent(MepDocumentStatus);
  fixture.componentRef.setInput('status', status);
  await fixture.whenStable();
  const host = fixture.nativeElement as HTMLElement;
  return { host, text: () => (host.textContent ?? '').trim() };
}

/** `p-tag` gắn `data-p` dạng "<severity> ..." và class `p-tag-<severity>` tùy bản; kiểm theo mọi dấu vết có thể. */
function severityOf(host: HTMLElement): string {
  const tag = host.querySelector('.p-tag');
  return `${tag?.getAttribute('data-p') ?? ''} ${tag?.className ?? ''}`;
}

describe('mep-document-status', () => {
  it.each([
    ['DRAFT', 'Nháp', 'secondary'],
    ['PENDING_APPROVAL', 'Chờ duyệt', 'warn'],
    ['APPROVED', 'Đã duyệt', 'info'],
    ['POSTED', 'Đã ghi sổ', 'success'],
  ])('%s hiện "%s" với severity %s', async (status, label, severity) => {
    const { text, host } = await render(status);
    expect(text()).toBe(label);
    expect(severityOf(host)).toContain(severity);
  });

  it('bảng severity khớp brief và đủ bốn trạng thái của kernel', () => {
    expect(DOCUMENT_STATUS_SEVERITY).toEqual({
      DRAFT: 'secondary',
      PENDING_APPROVAL: 'warn',
      APPROVED: 'info',
      POSTED: 'success',
    });
    expect(Object.keys(DOCUMENT_STATUS_SEVERITY).sort()).toEqual([...DOCUMENT_STATUSES].sort());
  });

  it('trạng thái có chữ, không chỉ màu (người dùng mù màu vẫn đọc được)', async () => {
    for (const status of DOCUMENT_STATUSES) {
      expect((await render(status)).text().length).toBeGreaterThan(0);
    }
  });

  it.each(['ARCHIVED', '', 'draft', '__proto__', 'constructor', 'toString'])(
    'trạng thái lạ %j: hiện "Không rõ", không ném lỗi, không tra bảng qua prototype',
    async (status) => {
      const { text, host } = await render(status);
      expect(text()).toBe('Không rõ');
      expect(severityOf(host)).toContain('contrast');
    },
  );

  it.each([null, undefined])('%j: hiện "Không rõ"', async (status) => {
    expect((await render(status)).text()).toBe('Không rõ');
  });

  it('đổi trạng thái thì nhãn đổi theo', async () => {
    const fixture = TestBed.createComponent(MepDocumentStatus);
    fixture.componentRef.setInput('status', 'DRAFT');
    await fixture.whenStable();
    expect((fixture.nativeElement as HTMLElement).textContent?.trim()).toBe('Nháp');
    fixture.componentRef.setInput('status', 'POSTED');
    await fixture.whenStable();
    expect((fixture.nativeElement as HTMLElement).textContent?.trim()).toBe('Đã ghi sổ');
  });
});
