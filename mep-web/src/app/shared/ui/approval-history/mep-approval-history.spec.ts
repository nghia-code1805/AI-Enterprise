import { TestBed } from '@angular/core/testing';
import { ApiClient } from '@api/api-client';
import type { DocumentHistoryEntry } from '@api/generated';
import { of } from 'rxjs';
import { provideMepUi } from '../provide-mep-ui';
import { quietPrimeLicense } from '../testing/quiet-prime-license';
import { MepApprovalHistory } from './mep-approval-history';

function entry(n: number, extra: Partial<DocumentHistoryEntry> = {}): DocumentHistoryEntry {
  return {
    levelNo: 1,
    actorId: `u-${String(n)}`,
    occurredAt: '2026-11-30T17:30:00Z',
    action: 'APPROVE',
    comment: null,
    separationException: false,
    ...extra,
  };
}

async function render(entries: DocumentHistoryEntry[] | null | undefined) {
  const fixture = TestBed.createComponent(MepApprovalHistory);
  fixture.componentRef.setInput('entries', entries);
  await fixture.whenStable();
  await new Promise((resolve) => setTimeout(resolve)); // tên người tra gộp ở nhịp sau
  await fixture.whenStable();
  const host = fixture.nativeElement as HTMLElement;
  return { fixture, host, text: () => (host.textContent ?? '').replace(/\s+/g, ' ').trim() };
}

describe('mep-approval-history', () => {
  let restoreLicense: () => void;

  beforeEach(() => {
    restoreLicense = quietPrimeLicense();
    TestBed.configureTestingModule({
      providers: [
        provideMepUi(),
        {
          provide: ApiClient,
          useValue: {
            // `u-1` tên là "Người 1"; id khác dạng đó thì lõi không trả dòng nào.
            get: ({ query }: { query: { ids: string[] } }) =>
              of(
                query.ids
                  .filter((id) => id.startsWith('u-'))
                  .map((id) => ({ id, code: null, name: `Người ${id.slice(2)}`, inactive: false })),
              ),
          },
        },
      ],
    });
  });

  afterEach(() => {
    TestBed.resetTestingModule();
    document.body.replaceChildren();
    restoreLicense();
  });

  it('chỉ hiện lần sửa lúc còn nháp: dòng do chính lần gửi hay lần duyệt ghi ra thì bỏ', async () => {
    const actions = ['EDIT', 'SUBMIT', 'EDIT', 'RETURN', 'EDIT', 'SUBMIT', 'EDIT', 'APPROVE', 'EDIT'] as const;
    const { host } = await render(actions.map((action) => entry(1, { action })));
    expect(Array.from(host.querySelectorAll('strong')).map((e) => e.textContent)).toEqual([
      'Sửa',
      'Gửi duyệt',
      'Trả về Nháp',
      'Sửa',
      'Gửi duyệt',
      'Đã duyệt',
    ]);
  });

  it.each([
    ['EDIT', 'Sửa'],
    ['SUBMIT', 'Gửi duyệt'],
    ['APPROVE', 'Đã duyệt'],
    ['RETURN', 'Trả về Nháp'],
  ] as const)('việc %s hiện nhãn tiếng Việt "%s"', async (action, label) => {
    const { text } = await render([entry(1, { action })]);
    expect(text()).toContain(label);
  });

  it('việc lạ (lõi mới hơn giao diện) hiện "Không rõ", không ném lỗi', async () => {
    const { text } = await render([entry(1, { action: 'ESCALATED' as DocumentHistoryEntry['action'] })]);
    expect(text()).toContain('Không rõ');
  });

  it('hiện cấp duyệt, tên người, thời điểm theo giờ Việt Nam', async () => {
    const { text, host } = await render([entry(1, { levelNo: 2 })]);
    expect(text()).toContain('Cấp 2');
    expect(text()).toContain('Người 1');
    expect(text()).toContain('01/12/2026 00:30');
    expect(host.querySelector('time')?.getAttribute('datetime')).toBe('2026-11-30T17:30:00Z');
  });

  it('không tra được tên người thì hiện "Không rõ", không lộ UUID', async () => {
    const { text } = await render([entry(1, { actorId: '0190aaaa-0000-7000-8000-000000000001' })]);
    expect(text()).toContain('Không rõ');
    expect(text()).not.toContain('0190aaaa');
  });

  it('ý kiến là văn bản thuần (HTML không được diễn giải)', async () => {
    const { host, text } = await render([entry(1, { comment: '<img src=x onerror=alert(1)>\nSửa lại giá' })]);
    expect(host.querySelector('img')).toBeNull();
    expect(text()).toContain('<img src=x onerror=alert(1)>');
    expect(text()).toContain('Sửa lại giá');
  });

  it('không có ý kiến thì không hiện dòng ý kiến', async () => {
    const { host } = await render([entry(1, { comment: null })]);
    expect(host.querySelector('.mep-history-comment')).toBeNull();
  });

  it('lần sửa không có cấp duyệt; lần duyệt bằng ngoại lệ tách nhiệm có ghi rõ', async () => {
    const edit = await render([entry(1, { action: 'EDIT', levelNo: null })]);
    expect(edit.text()).not.toContain('Cấp');
    const exception = await render([entry(1, { separationException: true })]);
    expect(exception.text()).toContain('Ngoại lệ tách nhiệm');
  });

  it('thời điểm sai định dạng hiện — và không làm hỏng các dòng khác', async () => {
    const error = vi.spyOn(console, 'error').mockImplementation(() => undefined);
    const { text } = await render([entry(1, { occurredAt: 'hôm qua' }), entry(2)]);
    expect(text()).toContain('—');
    expect(text()).toContain('Người 2');
    expect(text()).toContain('01/12/2026 00:30');
    error.mockRestore();
  });

  it('giữ nguyên thứ tự máy chủ trả về (không tự sắp xếp lại)', async () => {
    const { text } = await render([entry(2), entry(1), entry(3)]);
    const t = text();
    expect(t.indexOf('Người 2')).toBeLessThan(t.indexOf('Người 1'));
    expect(t.indexOf('Người 1')).toBeLessThan(t.indexOf('Người 3'));
  });

  it.each([[[]], [null], [undefined]])('rỗng (%j) hiện "Chưa có lịch sử duyệt"', async (entries) => {
    const { text } = await render(entries as DocumentHistoryEntry[] | null | undefined);
    expect(text()).toContain('Chưa có lịch sử duyệt');
  });

  it('có dữ liệu thì không hiện thông điệp rỗng', async () => {
    const { text } = await render([entry(1)]);
    expect(text()).not.toContain('Chưa có lịch sử duyệt');
  });

  it('vùng lịch sử có nhãn cho trình đọc màn hình', async () => {
    const { host } = await render([entry(1)]);
    expect(host.querySelector('section')?.getAttribute('aria-label')).toBe('Lịch sử duyệt');
  });
});
