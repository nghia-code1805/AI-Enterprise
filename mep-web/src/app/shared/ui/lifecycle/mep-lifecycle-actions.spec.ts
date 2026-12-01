import { ComponentFixture, TestBed } from '@angular/core/testing';
import { DOCUMENT_STATUSES } from '@shared/document';
import { provideMepUi } from '../provide-mep-ui';
import { quietPrimeLicense } from '../testing/quiet-prime-license';
import { MepLifecycleAction, MepLifecycleActions, MepLifecycleCan } from './mep-lifecycle-actions';

const ALL: Required<MepLifecycleCan> = {
  edit: true,
  submit: true,
  approve: true,
  returnToDraft: true,
  delete: true,
  reverse: true,
};
const NONE: Required<MepLifecycleCan> = {
  edit: false,
  submit: false,
  approve: false,
  returnToDraft: false,
  delete: false,
  reverse: false,
};

const LABELS: Record<MepLifecycleAction, string> = {
  edit: 'Sửa',
  submit: 'Gửi duyệt',
  approve: 'Duyệt',
  returnToDraft: 'Trả về Nháp',
  delete: 'Xóa',
  reverse: 'Lập chứng từ đảo',
};

/** Hành động hợp lệ theo trạng thái (vòng đời Nháp → Chờ duyệt → Đã duyệt → Đã ghi sổ, CLAUDE.md gốc). */
const BY_STATUS: Record<string, MepLifecycleAction[]> = {
  DRAFT: ['edit', 'submit', 'delete'],
  PENDING_APPROVAL: ['approve', 'returnToDraft'],
  APPROVED: ['reverse'],
  POSTED: ['reverse'],
};

const HINT = 'Người lập không được tự duyệt';

interface Inputs {
  status: string | null | undefined;
  can: MepLifecycleCan;
  isCreator: boolean;
  busy: boolean;
}

function render(inputs: Partial<Inputs>): {
  fixture: ComponentFixture<MepLifecycleActions>;
  host: HTMLElement;
  emitted: MepLifecycleAction[];
  labels(): string[];
  button(label: string): HTMLButtonElement | undefined;
  set(name: keyof Inputs, value: unknown): Promise<void>;
} {
  const fixture = TestBed.createComponent(MepLifecycleActions);
  const emitted: MepLifecycleAction[] = [];
  const c = fixture.componentInstance;
  c.edit.subscribe(() => emitted.push('edit'));
  c.submitForApproval.subscribe(() => emitted.push('submit'));
  c.approve.subscribe(() => emitted.push('approve'));
  c.returnToDraft.subscribe(() => emitted.push('returnToDraft'));
  c.delete.subscribe(() => emitted.push('delete'));
  c.reverse.subscribe(() => emitted.push('reverse'));
  const all: Inputs = { status: 'DRAFT', can: ALL, isCreator: false, busy: false, ...inputs };
  for (const [k, v] of Object.entries(all)) {
    fixture.componentRef.setInput(k, v);
  }
  const host = fixture.nativeElement as HTMLElement;
  const buttons = () => Array.from(host.querySelectorAll('button'));
  return {
    fixture,
    host,
    emitted,
    labels: () => buttons().map((b) => (b.textContent ?? '').trim()),
    button: (label) => buttons().find((b) => (b.textContent ?? '').trim() === label),
    async set(name, value) {
      fixture.componentRef.setInput(name, value);
      await fixture.whenStable();
    },
  };
}

describe('mep-lifecycle-actions', () => {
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

  describe('ma trận trạng thái × người lập × quyền', () => {
    const cases: [string, boolean, 'đủ quyền' | 'không quyền'][] = [];
    for (const status of DOCUMENT_STATUSES) {
      for (const isCreator of [false, true]) {
        for (const grant of ['đủ quyền', 'không quyền'] as const) {
          cases.push([status, isCreator, grant]);
        }
      }
    }

    it.each(cases)('%s, isCreator=%s, %s: chỉ hiện đúng các nút được phép', async (status, isCreator, grant) => {
      const { fixture, labels } = render({ status, isCreator, can: grant === 'đủ quyền' ? ALL : NONE });
      await fixture.whenStable();
      const expected = grant === 'đủ quyền' ? (BY_STATUS[status] ?? []) : [];
      const visible = expected.filter((a) => !(a === 'approve' && isCreator));
      expect(labels()).toEqual(visible.map((a) => LABELS[a]));
    });

    it.each(Object.entries(BY_STATUS))('%s: từng quyền riêng lẻ chỉ bật đúng nút của nó', async (status, actions) => {
      for (const action of actions) {
        const { fixture, labels } = render({ status, can: { ...NONE, [action]: true } });
        await fixture.whenStable();
        expect(labels()).toEqual([LABELS[action]]);
        fixture.destroy();
      }
    });

    it('quyền của hành động không thuộc trạng thái hiện tại không làm hiện nút (DRAFT không có Duyệt hay Lập chứng từ đảo)', async () => {
      const { fixture, labels } = render({ status: 'DRAFT', can: ALL });
      await fixture.whenStable();
      expect(labels()).toEqual(['Sửa', 'Gửi duyệt', 'Xóa']);
    });

    it('Đã duyệt và Đã ghi sổ chỉ có "Lập chứng từ đảo", không bao giờ Sửa hay Xóa', async () => {
      for (const status of ['APPROVED', 'POSTED']) {
        const { fixture, labels } = render({ status, can: ALL });
        await fixture.whenStable();
        expect(labels()).toEqual(['Lập chứng từ đảo']);
        fixture.destroy();
      }
    });

    it('thiếu khóa trong can được coi là không có quyền', async () => {
      const { fixture, labels } = render({ status: 'DRAFT', can: { edit: true } });
      await fixture.whenStable();
      expect(labels()).toEqual(['Sửa']);
    });

    it.each([null, undefined, '', 'ARCHIVED', '__proto__', 'constructor'])(
      'trạng thái lạ %j: không hiện nút nào, không ném lỗi',
      async (status) => {
        const { fixture, labels } = render({ status, can: ALL });
        await fixture.whenStable();
        expect(labels()).toEqual([]);
      },
    );
  });

  describe('người lập không được tự duyệt', () => {
    it('isCreator: nút Duyệt không có, nút Trả về Nháp vẫn có; hiện chữ giải thích cho mọi người đọc được', async () => {
      const { fixture, labels, host } = render({ status: 'PENDING_APPROVAL', isCreator: true });
      await fixture.whenStable();
      expect(labels()).toEqual(['Trả về Nháp']);
      const hint = host.querySelector('[role="note"]');
      expect(hint?.textContent?.trim()).toBe(HINT);
    });

    it('không phải người lập: có nút Duyệt và không có chữ giải thích', async () => {
      const { fixture, labels, host } = render({ status: 'PENDING_APPROVAL', isCreator: false });
      await fixture.whenStable();
      expect(labels()).toEqual(['Duyệt', 'Trả về Nháp']);
      expect(host.textContent).not.toContain(HINT);
    });

    it('người lập mà vốn không có quyền duyệt: không cần giải thích (không có gì để ẩn)', async () => {
      const { fixture, host } = render({
        status: 'PENDING_APPROVAL',
        isCreator: true,
        can: { ...ALL, approve: false },
      });
      await fixture.whenStable();
      expect(host.textContent).not.toContain(HINT);
    });

    it('chữ giải thích chỉ hiện ở trạng thái Chờ duyệt', async () => {
      for (const status of ['DRAFT', 'APPROVED', 'POSTED']) {
        const { fixture, host } = render({ status, isCreator: true });
        await fixture.whenStable();
        expect(host.textContent).not.toContain(HINT);
        fixture.destroy();
      }
    });

    it('đổi isCreator thì nút Duyệt hiện/ẩn theo', async () => {
      const { fixture, labels, set } = render({ status: 'PENDING_APPROVAL', isCreator: true });
      await fixture.whenStable();
      expect(labels()).toEqual(['Trả về Nháp']);
      await set('isCreator', false);
      expect(labels()).toEqual(['Duyệt', 'Trả về Nháp']);
    });
  });

  describe('sự kiện', () => {
    const actionsByEvent: [string, MepLifecycleAction, string][] = [
      ['DRAFT', 'edit', 'Sửa'],
      ['DRAFT', 'submit', 'Gửi duyệt'],
      ['DRAFT', 'delete', 'Xóa'],
      ['PENDING_APPROVAL', 'approve', 'Duyệt'],
      ['PENDING_APPROVAL', 'returnToDraft', 'Trả về Nháp'],
      ['APPROVED', 'reverse', 'Lập chứng từ đảo'],
      ['POSTED', 'reverse', 'Lập chứng từ đảo'],
    ];

    it.each(actionsByEvent)(
      '%s: bấm "%s" phát đúng một lần sự kiện cùng tên hành động',
      async (status, action, label) => {
        const { fixture, emitted, button } = render({ status });
        await fixture.whenStable();
        button(label)?.click();
        await fixture.whenStable();
        expect(emitted).toEqual([action]);
      },
    );

    it('busy: mọi nút bị khóa và bấm không phát sự kiện', async () => {
      const { fixture, emitted, host } = render({ status: 'DRAFT', busy: true });
      await fixture.whenStable();
      const buttons = Array.from(host.querySelectorAll('button'));
      expect(buttons).toHaveLength(3);
      for (const b of buttons) {
        expect(b.disabled).toBe(true);
        b.click();
      }
      await fixture.whenStable();
      expect(emitted).toEqual([]);
    });

    it('busy xong thì bấm được lại', async () => {
      const { fixture, emitted, set, button } = render({ status: 'DRAFT', busy: true });
      await fixture.whenStable();
      await set('busy', false);
      expect(button('Sửa')?.disabled).toBe(false);
      button('Sửa')?.click();
      await fixture.whenStable();
      expect(emitted).toEqual(['edit']);
    });

    it('busy hiện trên vùng nút bằng aria-busy', async () => {
      const { fixture, host, set } = render({ status: 'DRAFT', busy: true });
      await fixture.whenStable();
      expect(host.querySelector('[role="group"]')?.getAttribute('aria-busy')).toBe('true');
      await set('busy', false);
      expect(host.querySelector('[role="group"]')?.getAttribute('aria-busy')).toBe('false');
    });

    it('trạng thái đổi rồi thì nút cũ không còn để bấm', async () => {
      const { fixture, emitted, set, button } = render({ status: 'DRAFT' });
      await fixture.whenStable();
      const submit = button('Gửi duyệt');
      await set('status', 'PENDING_APPROVAL');
      expect(button('Gửi duyệt')).toBeUndefined();
      submit?.click();
      await fixture.whenStable();
      expect(emitted).toEqual([]);
    });
  });

  describe('giao diện', () => {
    it('vùng nút có role="group" và nhãn tiếng Việt cho trình đọc màn hình', async () => {
      const { fixture, host } = render({ status: 'DRAFT' });
      await fixture.whenStable();
      const group = host.querySelector('[role="group"]');
      expect(group?.getAttribute('aria-label')).toBe('Thao tác với chứng từ');
    });

    it('mọi nút là type="button" (không vô tình gửi form bao quanh)', async () => {
      const { fixture, host } = render({ status: 'DRAFT' });
      await fixture.whenStable();
      for (const b of Array.from(host.querySelectorAll('button'))) {
        expect(b.getAttribute('type')).toBe('button');
      }
    });

    it('không có hành động nào thì không dựng vùng nút rỗng', async () => {
      const { fixture, host } = render({ status: 'DRAFT', can: NONE });
      await fixture.whenStable();
      expect(host.querySelector('button')).toBeNull();
    });
  });
});
