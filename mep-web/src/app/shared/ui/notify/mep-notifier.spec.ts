import { TestBed } from '@angular/core/testing';
import { Confirmation, ConfirmationService, MessageService, ToastMessageOptions } from 'primeng/api';
import { Notifier } from '@shared/notify/notifier';
import { MepNotifier, MepToastData } from './mep-notifier';

describe('MepNotifier', () => {
  let notifier: Notifier;
  let added: ToastMessageOptions[];
  let confirmations: Confirmation[];

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [MessageService, ConfirmationService, { provide: Notifier, useClass: MepNotifier }],
    });
    added = [];
    confirmations = [];
    TestBed.inject(MessageService).messageObserver.subscribe((message) => {
      added.push(...(Array.isArray(message) ? message : [message]));
    });
    TestBed.inject(ConfirmationService).requireConfirmation$.subscribe((confirmation) => {
      if (confirmation !== null) {
        confirmations.push(confirmation);
      }
    });
    notifier = TestBed.inject(Notifier);
  });

  it('được cấp qua token Notifier', () => {
    expect(notifier).toBeInstanceOf(MepNotifier);
  });

  describe('error', () => {
    it('gọi MessageService.add với severity error, summary là tiêu đề, detail là văn bản', () => {
      notifier.error({ title: 'Không có quyền', detail: 'Bạn không có quyền thực hiện thao tác này.' });
      expect(added).toHaveLength(1);
      expect(added[0]).toMatchObject({
        severity: 'error',
        summary: 'Không có quyền',
        detail: 'Bạn không có quyền thực hiện thao tác này.',
      });
    });

    it('mang traceId và hành động trong data để mẫu thông báo hiện nút chép và nút hành động', () => {
      const retry = vi.fn();
      notifier.error({
        title: 'Máy chủ bận',
        detail: 'Thử lại sau.',
        traceId: '4bf92f3577b34da6a3ce929d0e0e4736',
        actions: [{ label: 'Thử lại', run: retry }],
      });
      const data = added[0]?.data as MepToastData;
      expect(data.traceId).toBe('4bf92f3577b34da6a3ce929d0e0e4736');
      expect(data.actions.map((action) => action.label)).toEqual(['Thử lại']);
      data.actions[0]?.run();
      expect(retry).toHaveBeenCalledTimes(1);
    });

    it('không có traceId thì data không có traceId; không có hành động thì mảng rỗng', () => {
      notifier.error({ title: 'Lỗi', detail: 'x' });
      const data = added[0]?.data as MepToastData;
      expect(data.traceId).toBeUndefined();
      expect(data.actions).toEqual([]);
    });

    it('hai lỗi giống hệt (cùng tiêu đề và nội dung, không nút) chỉ hiện một toast', () => {
      notifier.error({ title: 'Mất kết nối', detail: 'Không kết nối được.', traceId: 'a'.repeat(32) });
      notifier.error({ title: 'Mất kết nối', detail: 'Không kết nối được.', traceId: 'b'.repeat(32) });
      expect(added).toHaveLength(1);
    });

    it('lỗi khác nội dung vẫn hiện; lỗi có nút hành động không bị gộp (nút mới phải tới tay người dùng)', () => {
      const run = vi.fn();
      notifier.error({ title: 'Lỗi', detail: 'a' });
      notifier.error({ title: 'Lỗi', detail: 'b' });
      notifier.error({ title: 'Bận', detail: 'c', actions: [{ label: 'Thử lại', run }] });
      notifier.error({ title: 'Bận', detail: 'c', actions: [{ label: 'Thử lại', run }] });
      expect(added.map((m) => m.detail)).toEqual(['a', 'b', 'c', 'c']);
    });

    it('đóng toast (hoặc xóa hết) thì lỗi giống hệt hiện lại được', () => {
      notifier.error({ title: 'Lỗi', detail: 'x' });
      (notifier as MepNotifier).toastClosed(added[0] as ToastMessageOptions);
      notifier.error({ title: 'Lỗi', detail: 'x' });
      expect(added).toHaveLength(2);
      TestBed.inject(MessageService).clear();
      notifier.error({ title: 'Lỗi', detail: 'x' });
      expect(added).toHaveLength(3);
    });

    it('giữ thông báo lỗi cho tới khi người dùng đóng (cần thời gian chép mã)', () => {
      notifier.error({ title: 'Lỗi', detail: 'x', traceId: 'a'.repeat(32) });
      expect(added[0]?.sticky).toBe(true);
      expect(added[0]?.closable).not.toBe(false);
    });

    it('không diễn giải HTML: chuyển nguyên văn bản cho toast (toast hiện bằng nội suy)', () => {
      notifier.error({ title: '<b>x</b>', detail: '<img src=x onerror=alert(1)>' });
      expect(added[0]?.summary).toBe('<b>x</b>');
      expect(added[0]?.detail).toBe('<img src=x onerror=alert(1)>');
    });

    it('chép bản sao danh sách hành động (đổi mảng gốc sau đó không ảnh hưởng thông báo)', () => {
      const actions = [{ label: 'Tải lại', run: () => undefined }];
      notifier.error({ title: 'x', detail: 'y', actions });
      actions.length = 0;
      expect((added[0]?.data as MepToastData).actions).toHaveLength(1);
    });
  });

  describe('info', () => {
    it('hiện severity info, tự đóng sau vài giây', () => {
      notifier.info({ title: 'Đã lưu', detail: 'Chứng từ đã được lưu.' });
      expect(added[0]).toMatchObject({ severity: 'info', summary: 'Đã lưu', detail: 'Chứng từ đã được lưu.' });
      expect(added[0]?.sticky).not.toBe(true);
      expect(added[0]?.life).toBeGreaterThan(0);
    });

    it('detail tùy chọn', () => {
      notifier.info({ title: 'Xong' });
      expect(added[0]?.summary).toBe('Xong');
      expect(added[0]?.detail).toBeUndefined();
    });
  });

  describe('confirmConflict', () => {
    it('mở hộp thoại ngay (không cần ai subscribe), nội dung là detail và mang traceId', () => {
      notifier.confirmConflict({ detail: 'Bản ghi đã bị người khác sửa.', traceId: 'b'.repeat(32) });
      expect(confirmations).toHaveLength(1);
      expect(confirmations[0]?.message).toBe('Bản ghi đã bị người khác sửa.');
      expect((confirmations[0] as { traceId?: string }).traceId).toBe('b'.repeat(32));
      expect(confirmations[0]?.header).toBe('Dữ liệu đã bị thay đổi');
      expect(confirmations[0]?.closeOnEscape).toBe(true);
      expect(confirmations[0]?.dismissableMask).toBe(true);
    });

    it('chấp nhận thì trả "reload" rồi hoàn tất', () => {
      const values: string[] = [];
      let completed = false;
      notifier
        .confirmConflict({ detail: 'x' })
        .subscribe({ next: (v) => values.push(v), complete: () => (completed = true) });
      confirmations[0]?.accept?.();
      expect(values).toEqual(['reload']);
      expect(completed).toBe(true);
    });

    it('từ chối (hoặc đóng bằng ESC, bấm nền, nút X — PrimeNG đều gọi reject) thì trả "cancel" rồi hoàn tất', () => {
      const values: string[] = [];
      let completed = false;
      notifier
        .confirmConflict({ detail: 'x' })
        .subscribe({ next: (v) => values.push(v), complete: () => (completed = true) });
      confirmations[0]?.reject?.();
      expect(values).toEqual(['cancel']);
      expect(completed).toBe(true);
    });

    it('phát đúng một giá trị dù accept và reject bị gọi nhiều lần', () => {
      const values: string[] = [];
      notifier.confirmConflict({ detail: 'x' }).subscribe((v) => values.push(v));
      confirmations[0]?.accept?.();
      confirmations[0]?.reject?.();
      confirmations[0]?.accept?.();
      expect(values).toEqual(['reload']);
    });

    it('người đăng ký muộn (sau khi người dùng đã chọn) vẫn nhận được giá trị', () => {
      const result = notifier.confirmConflict({ detail: 'x' });
      confirmations[0]?.accept?.();
      const values: string[] = [];
      result.subscribe((v) => values.push(v));
      expect(values).toEqual(['reload']);
    });

    it('hộp thoại mới thay hộp thoại đang mở thì hộp cũ được coi là "cancel" (không treo)', () => {
      const first: string[] = [];
      const second: string[] = [];
      notifier.confirmConflict({ detail: 'một' }).subscribe((v) => first.push(v));
      notifier.confirmConflict({ detail: 'hai' }).subscribe((v) => second.push(v));
      expect(first).toEqual(['cancel']);
      expect(second).toEqual([]);
      confirmations[1]?.accept?.();
      expect(second).toEqual(['reload']);
    });
  });
});
