import { TestBed } from '@angular/core/testing';
import { Notifier } from '@shared/notify/notifier';
import { signalStore } from '@ngrx/signals';
import { NEVER, Observable, of, Subject, throwError } from 'rxjs';
import { ApiError } from '../errors/api-error';
import { UpdatesListener, UpdatesService } from '../updates/updates.service';
import { RecordResult, TransitionInput, withRecord } from './with-record';

interface Item {
  id: string;
  name: string;
}

const item = (name: string, version: number, id = 'a'): RecordResult<Item> => ({
  body: { id, name },
  etag: `"${String(version)}"`,
});

const failure = (status: number, code: string): ApiError =>
  new ApiError({ status, code, title: 'Tiêu đề', detail: 'Chi tiết', traceId: 'b'.repeat(32) });

/** Phần của `withRecord` mà `with-document.spec.ts` chưa kiểm: lập mới, xóa, lời kèm theo, và giữ nguyên bản đang sửa. */
describe('withRecord', () => {
  let load: ReturnType<typeof vi.fn<(id: string) => Observable<RecordResult<Item>>>>;
  let create: ReturnType<typeof vi.fn<(input: { name: string }, key: string) => Observable<RecordResult<Item>>>>;
  let save: ReturnType<typeof vi.fn<(id: string, name: string, ifMatch: string) => Observable<RecordResult<Item>>>>;
  let remove: ReturnType<typeof vi.fn<(id: string, ifMatch: string) => Observable<unknown>>>;
  let said: TransitionInput[];
  let listener: UpdatesListener | null;
  const notifier = { error: vi.fn(), info: vi.fn(), confirmConflict: vi.fn(() => NEVER), ask: vi.fn() };

  const Store = signalStore(
    withRecord<Item, string, 'approve', { name: string }>(() => ({
      topic: 'thing',
      load: (id) => load(id),
      create: (input, key) => create(input, key),
      save: (id, name, ifMatch) => save(id, name, ifMatch),
      remove: (id, ifMatch) => remove(id, ifMatch),
      transition: (_id, _action, _ifMatch, _key, input) => {
        said.push(input);
        return of(item('đã duyệt', 9));
      },
    })),
  );
  let store: InstanceType<typeof Store>;

  beforeEach(() => {
    load = vi.fn(() => of(item('một', 1)));
    create = vi.fn(() => of(item('mới', 0, 'n')));
    save = vi.fn(() => of(item('hai', 2)));
    remove = vi.fn(() => of(undefined));
    said = [];
    listener = null;
    vi.clearAllMocks();
    TestBed.configureTestingModule({
      providers: [
        Store,
        { provide: Notifier, useValue: notifier },
        {
          provide: UpdatesService,
          useValue: {
            watch: (_topic: string, l: UpdatesListener) => {
              listener = l;
              return () => undefined;
            },
          },
        },
      ],
    });
    store = TestBed.inject(Store);
  });

  describe('lập mới', () => {
    it('xong thì bản ghi vừa lập thành bản đang mở, kèm ETag', () => {
      const done = vi.fn();
      store.create({ name: 'mới' }, done);
      expect(store.doc()).toEqual({ id: 'n', name: 'mới' });
      expect(store.etag()).toBe('"0"');
      expect(done).toHaveBeenCalledOnce();
      expect(store.idle()).toBe(true);
    });

    it('lỗi tạm thời thì gửi lại đúng khóa cũ', () => {
      create.mockReturnValueOnce(throwError(() => failure(503, 'MEP-API-BUSY')));
      store.create({ name: 'mới' });
      expect(store.error()?.code).toBe('MEP-API-BUSY');
      store.retryLast();
      const keys = create.mock.calls.map(([, key]) => key);
      expect(keys).toHaveLength(2);
      expect(keys[0]).toBe(keys[1]);
      expect(store.doc()?.id).toBe('n');
    });

    it('lỗi dữ liệu thì không gọi onSuccess và không giữ khóa để gửi lại', () => {
      create.mockReturnValueOnce(throwError(() => failure(400, 'MEP-API-VALIDATION')));
      const done = vi.fn();
      store.create({ name: '' }, done);
      expect(done).not.toHaveBeenCalled();
      expect(store.saving()).toBe(false);
      expect(() => store.retryLast()).toThrow();
    });
  });

  describe('xóa', () => {
    beforeEach(() => store.load('a'));

    it('gửi If-Match đang giữ; xong thì kho trống', () => {
      const done = vi.fn();
      store.remove(done);
      expect(remove).toHaveBeenCalledWith('a', '"1"');
      expect(store.doc()).toBeNull();
      expect(done).toHaveBeenCalledOnce();
    });

    it('lệch phiên bản: giữ bản ghi, bật xung đột, không gọi onSuccess', () => {
      remove.mockReturnValueOnce(throwError(() => failure(409, 'MEP-API-CONFLICT')));
      const done = vi.fn();
      store.remove(done);
      expect(done).not.toHaveBeenCalled();
      expect(store.conflict()).toBe(true);
      expect(store.doc()).not.toBeNull();
    });

    it('màn hình đóng giữa chừng thì không gọi onSuccess', () => {
      remove.mockReturnValueOnce(new Subject());
      const done = vi.fn();
      store.remove(done);
      TestBed.resetTestingModule();
      expect(done).not.toHaveBeenCalled();
    });
  });

  it('chuyển trạng thái mang theo ý kiến và lý do ngoại lệ; không có thì là null', () => {
    store.load('a');
    store.transition('approve');
    store.transition('approve', { comment: 'Đồng ý' });
    expect(said).toEqual([
      { comment: null, exceptionReason: null },
      { comment: 'Đồng ý', exceptionReason: null },
    ]);
  });

  describe('đang sửa', () => {
    beforeEach(() => {
      store.load('a');
      load.mockClear();
      load.mockReturnValue(of(item('người khác sửa', 5)));
    });

    it('change feed không đổi bản đang giữ, nên lần lưu gửi ETag cũ và lõi phát hiện được xung đột', () => {
      store.beginEdit();
      listener?.changed(['a']);
      expect(load).not.toHaveBeenCalled();
      store.save('tên tôi gõ');
      expect(save).toHaveBeenCalledWith('a', 'tên tôi gõ', '"1"');
    });

    it('thôi sửa thì tải lại nếu đã lỡ thay đổi', () => {
      store.beginEdit();
      listener?.changed(['a']);
      store.endEdit();
      expect(load).toHaveBeenCalledOnce();
      expect(store.doc()?.name).toBe('người khác sửa');
    });

    it('thôi sửa mà không lỡ gì thì không tải; vừa lưu xong cũng không', () => {
      store.beginEdit();
      store.endEdit();
      store.beginEdit();
      listener?.changed(['a']);
      store.save('hai');
      store.endEdit();
      expect(load).not.toHaveBeenCalled();
    });

    it('bắt đầu sửa thì lỗi của lần trước biến mất', () => {
      save.mockReturnValueOnce(throwError(() => failure(409, 'MEP-MD-TAX-CODE-TAKEN')));
      store.save('x');
      expect(store.error()).not.toBeNull();
      store.beginEdit();
      expect(store.error()).toBeNull();
    });
  });
});
