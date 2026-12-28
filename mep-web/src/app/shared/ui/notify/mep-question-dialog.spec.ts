import { TestBed } from '@angular/core/testing';
import type { Question, QuestionAnswer } from '@shared/notify/notifier';
import { Notifier } from '@shared/notify/notifier';
import { firstValueFrom } from 'rxjs';
import { provideMepUi } from '../provide-mep-ui';
import { quietPrimeLicense } from '../testing/quiet-prime-license';
import { MepNotifyHost } from './mep-notify-host';

/** Hỏi qua `Notifier.ask` như màn hình thật: `mep-notify-host` dựng hộp thoại và trả lời về đúng nơi hỏi. */
describe('Notifier.ask và mep-question-dialog', () => {
  let restoreLicense: () => void;
  const proto = HTMLDialogElement.prototype;
  const original = { showModal: proto.showModal, close: proto.close };

  beforeEach(() => {
    restoreLicense = quietPrimeLicense();
    // jsdom chưa có hộp thoại thật: chỉ cần thuộc tính `open`.
    proto.showModal = function (this: HTMLDialogElement) {
      this.setAttribute('open', '');
    };
    proto.close = function (this: HTMLDialogElement) {
      this.removeAttribute('open');
    };
    TestBed.configureTestingModule({ providers: [provideMepUi()] });
  });

  afterEach(() => {
    Object.assign(proto, original);
    TestBed.resetTestingModule();
    document.body.replaceChildren();
    restoreLicense();
  });

  async function open(question: Partial<Question> = {}) {
    const fixture = TestBed.createComponent(MepNotifyHost);
    await fixture.whenStable();
    const notifier = TestBed.inject(Notifier);
    const answer = firstValueFrom(notifier.ask({ title: 'Duyệt?', acceptLabel: 'Duyệt', ...question }));
    await fixture.whenStable();
    const dialog = (fixture.nativeElement as HTMLElement).querySelector('dialog') as HTMLDialogElement;
    const click = async (role: 'accept' | 'reject') => {
      dialog.querySelector<HTMLButtonElement>(`[data-role=${role}]`)?.click();
      await fixture.whenStable();
    };
    const write = async (text: string) => {
      const area = dialog.querySelector('textarea') as HTMLTextAreaElement;
      area.value = text;
      area.dispatchEvent(new Event('input'));
      await fixture.whenStable();
    };
    return { fixture, notifier, dialog, answer, click, write };
  }

  it('đồng ý thì trả câu trả lời và đóng; quay lại thì trả null', async () => {
    const first = await open();
    expect(first.dialog.open).toBe(true);
    await first.click('accept');
    await expect(first.answer).resolves.toEqual<QuestionAnswer>({ comment: null });
    expect(first.dialog.open).toBe(false);

    const again = firstValueFrom(first.notifier.ask({ title: 'Xóa?', acceptLabel: 'Xóa' }));
    await first.fixture.whenStable();
    await first.click('reject');
    await expect(again).resolves.toBeNull();
  });

  it('phím Esc là quay lại', async () => {
    const { dialog, answer } = await open();
    dialog.dispatchEvent(new Event('cancel', { cancelable: true }));
    await expect(answer).resolves.toBeNull();
  });

  it('ý kiến bắt buộc: sai thì nói lý do và chưa trả lời; đúng thì trả chữ đã cắt khoảng trắng', async () => {
    const { dialog, answer, click, write } = await open({ comment: { label: 'Lý do', required: true, minLength: 10 } });
    await click('accept');
    expect(dialog.textContent).toContain('Bắt buộc nhập');
    await write('ngắn');
    await click('accept');
    expect(dialog.textContent).toContain('ít nhất 10 ký tự');
    expect(dialog.querySelector('textarea')?.getAttribute('aria-invalid')).toBe('true');
    await write('  Thiếu điều khoản thanh toán  ');
    await click('accept');
    await expect(answer).resolves.toEqual({ comment: 'Thiếu điều khoản thanh toán' });
  });

  it('chữ của câu hỏi là văn bản thuần', async () => {
    const { dialog } = await open({ message: '<img src=x>' });
    expect(dialog.querySelector('img')).toBeNull();
    expect(dialog.textContent).toContain('<img src=x>');
  });

  it('câu hỏi mới thay câu đang mở: câu cũ coi như quay lại', async () => {
    const { answer, notifier } = await open();
    const second = notifier.ask({ title: 'Khác', acceptLabel: 'Được' }).subscribe();
    await expect(answer).resolves.toBeNull();
    second.unsubscribe();
  });
});
