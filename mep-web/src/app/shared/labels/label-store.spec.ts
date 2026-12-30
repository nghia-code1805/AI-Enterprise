import { TestBed } from '@angular/core/testing';
import { ApiClient } from '@api/api-client';
import { Observable, of, throwError } from 'rxjs';
import { LabelStore } from './label-store';

interface Asked {
  path: { kind: string };
  query: { ids: string[] };
}

describe('LabelStore', () => {
  const get = vi.fn<(data: Asked) => Observable<unknown>>();
  let store: LabelStore;

  beforeEach(() => {
    vi.useFakeTimers();
    get.mockReset();
    get.mockImplementation(({ query }) =>
      of(query.ids.filter((id) => id !== 'lạ').map((id) => ({ id, code: id, name: `Tên ${id}`, inactive: false }))),
    );
    TestBed.configureTestingModule({ providers: [{ provide: ApiClient, useValue: { get } }] });
    store = TestBed.inject(LabelStore);
  });

  afterEach(() => vi.useRealTimers());

  it('gộp các id hỏi cùng lúc thành một request cho mỗi loại, không hỏi trùng', () => {
    for (const id of ['a', 'b', 'a']) {
      store.request('ITEM', id);
    }
    store.request('USER', 'u');
    vi.runAllTimers();
    expect(get.mock.calls.map(([data]) => [data.path.kind, data.query.ids])).toEqual([
      ['ITEM', ['a', 'b']],
      ['USER', ['u']],
    ]);
    expect(store.label('ITEM', 'a')()?.name).toBe('Tên a');
  });

  it('quá 100 id thì chia nhiều request', () => {
    for (let n = 0; n < 150; n++) {
      store.request('ITEM', String(n));
    }
    vi.runAllTimers();
    expect(get.mock.calls.map(([data]) => data.query.ids.length)).toEqual([100, 50]);
  });

  it('chưa tra xong là undefined; lõi không trả thì là null', () => {
    const label = store.label('ITEM', 'lạ');
    store.request('ITEM', 'lạ');
    expect(label()).toBeUndefined();
    vi.runAllTimers();
    expect(label()).toBeNull();
  });

  it('còn mới thì không hỏi lại; quá 5 phút thì hỏi lại', () => {
    store.request('ITEM', 'a');
    vi.runAllTimers();
    store.request('ITEM', 'a');
    vi.runAllTimers();
    expect(get).toHaveBeenCalledTimes(1);
    vi.advanceTimersByTime(5 * 60_000);
    store.request('ITEM', 'a');
    vi.runAllTimers();
    expect(get).toHaveBeenCalledTimes(2);
  });

  it('tra lỗi: giữ tên đang có, và lần cần kế tiếp hỏi lại', () => {
    store.request('ITEM', 'a');
    vi.runAllTimers();
    vi.advanceTimersByTime(5 * 60_000);
    get.mockReturnValueOnce(throwError(() => new Error('mạng')));
    store.request('ITEM', 'a');
    vi.runAllTimers();
    expect(store.label('ITEM', 'a')()?.name).toBe('Tên a');
    store.request('ITEM', 'a');
    vi.runAllTimers();
    expect(get).toHaveBeenCalledTimes(3);
  });

  it('chứng từ chưa có số thì lần cần kế tiếp hỏi lại; có số rồi thì thôi', () => {
    get.mockReturnValueOnce(of([{ id: 'px1', code: null, name: '', inactive: false }]));
    store.request('DOCUMENT', 'px1');
    vi.runAllTimers();
    expect(store.label('DOCUMENT', 'px1')()?.code).toBeNull();
    store.request('DOCUMENT', 'px1');
    vi.runAllTimers();
    expect(store.label('DOCUMENT', 'px1')()?.code).toBe('px1');
    store.request('DOCUMENT', 'px1');
    vi.runAllTimers();
    expect(get).toHaveBeenCalledTimes(2);
  });

  it('find: gộp với ô khác cùng hỏi, phát đúng một lần, có sẵn thì phát ngay', () => {
    const seen: (string | null)[] = [];
    let completed = 0;
    const ask = (id: string) =>
      store
        .find('ITEM', id)
        .subscribe({ next: (label) => seen.push(label?.name ?? null), complete: () => (completed += 1) });
    store.request('ITEM', 'a');
    ask('a');
    ask('lạ');
    expect(seen).toEqual([]);
    vi.runAllTimers();
    expect(seen).toEqual(['Tên a', null]);
    ask('a');
    expect(seen).toEqual(['Tên a', null, 'Tên a']);
    expect(completed).toBe(3);
    expect(get).toHaveBeenCalledTimes(1);
  });
});
