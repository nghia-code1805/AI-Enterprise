import { TestBed } from '@angular/core/testing';
import type { ApprovalHistoryEntry } from '@shared/document';
import { provideMepUi } from '../provide-mep-ui';
import { quietPrimeLicense } from '../testing/quiet-prime-license';
import { MepApprovalHistory } from './mep-approval-history';

function entry(n: number, extra: Partial<ApprovalHistoryEntry> = {}): ApprovalHistoryEntry {
  return {
    id: `e-${String(n)}`,
    step: 1,
    actorId: `u-${String(n)}`,
    actorName: `Người ${String(n)}`,
    decidedAt: '2026-11-30T17:30:00Z',
    decision: 'APPROVED',
    comment: null,
    ...extra,
  };
}

async function render(entries: ApprovalHistoryEntry[] | null | undefined) {
  const fixture = TestBed.createComponent(MepApprovalHistory);
  fixture.componentRef.setInput('entries', entries);
  await fixture.whenStable();
  const host = fixture.nativeElement as HTMLElement;
  return { fixture, host, text: () => (host.textContent ?? '').replace(/\s+/g, ' ').trim() };
}

describe('mep-approval-history', () => {
  let restoreLicense: () => void;

  beforeEach(() => {
    restoreLicense = quietPrimeLicense();
    TestBed.configureTestingModule({ providers: [provideMepUi()] });
  });

  afterEach(() => {
    TestBed.resetTestingModule();
    document.body.replaceChildren();
    restoreLicense();
  });

  it.each([
    ['SUBMITTED', 'Gửi duyệt'],
    ['APPROVED', 'Đã duyệt'],
    ['RETURNED', 'Trả về Nháp'],
  ] as const)('quyết định %s hiện nhãn tiếng Việt "%s"', async (decision, label) => {
    const { text } = await render([entry(1, { decision })]);
    expect(text()).toContain(label);
  });

  it('quyết định lạ (lõi mới hơn giao diện) hiện "Không rõ", không ném lỗi', async () => {
    const { text } = await render([entry(1, { decision: 'ESCALATED' as ApprovalHistoryEntry['decision'] })]);
    expect(text()).toContain('Không rõ');
  });

  it('hiện cấp duyệt, tên người, thời điểm theo giờ Việt Nam', async () => {
    const { text, host } = await render([entry(1, { step: 2 })]);
    expect(text()).toContain('Cấp 2');
    expect(text()).toContain('Người 1');
    expect(text()).toContain('01/12/2026 00:30');
    expect(host.querySelector('time')?.getAttribute('datetime')).toBe('2026-11-30T17:30:00Z');
  });

  it('không tra được tên người thì hiện "Người dùng không xác định", không lộ UUID', async () => {
    const { text } = await render([entry(1, { actorName: null, actorId: '0190aaaa-0000-7000-8000-000000000001' })]);
    expect(text()).toContain('Người dùng không xác định');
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

  it('tên người là văn bản thuần', async () => {
    const { host, text } = await render([entry(1, { actorName: '<b>X</b>' })]);
    expect(host.querySelector('b')).toBeNull();
    expect(text()).toContain('<b>X</b>');
  });

  it('thời điểm sai định dạng hiện — và không làm hỏng các dòng khác', async () => {
    const error = vi.spyOn(console, 'error').mockImplementation(() => undefined);
    const { text } = await render([entry(1, { decidedAt: 'hôm qua' }), entry(2)]);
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
    const { text } = await render(entries as ApprovalHistoryEntry[] | null | undefined);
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
