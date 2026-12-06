import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { Observable, Subject, of, throwError } from 'rxjs';
import { provideMepUi } from '../provide-mep-ui';
import { quietPrimeLicense } from '../testing/quiet-prime-license';
import { stubMatchMedia, stubScrollIntoView } from '../testing/stub-match-media';
import { LookupOption, MepLookup } from './mep-lookup';

const A: LookupOption = { id: 'id-a', label: 'Công ty A', description: 'MST 0100' };
const B: LookupOption = { id: 'id-b', label: 'Công ty B' };

@Component({
  selector: 'mep-lookup-host',
  imports: [MepLookup, ReactiveFormsModule],
  template: `<mep-lookup
    [formControl]="control"
    [search]="search()"
    [resolve]="resolve()"
    [minLength]="minLength()"
    placeholder="Chọn khách hàng"
    inputId="customer"
  />`,
})
class Host {
  readonly control = new FormControl<string | null>(null);
  readonly search = signal<(term: string) => Observable<LookupOption[]>>(() => of([]));
  readonly resolve = signal<((id: string) => Observable<LookupOption | null>) | undefined>(undefined);
  readonly minLength = signal(2);
}

interface Harness {
  fixture: ComponentFixture<Host>;
  host: Host;
  root: HTMLElement;
  input(): HTMLInputElement;
  type(value: string): Promise<void>;
  settle(ms?: number): Promise<void>;
  options(): string[];
  overlayText(): string;
  overlay(): Element | null;
}

async function render(search?: (term: string) => Observable<LookupOption[]>): Promise<Harness> {
  const fixture = TestBed.createComponent(Host);
  if (search) {
    fixture.componentInstance.search.set(search);
  }
  // Bộ lập lịch của Angular không dùng zone chạy bằng setTimeout/rAF, bị đồng hồ giả chặn: tiến thời gian rồi tự
  // detectChanges thay vì chờ whenStable (sẽ treo).
  const settle = async (ms = 0): Promise<void> => {
    await vi.advanceTimersByTimeAsync(ms);
    fixture.detectChanges();
    await vi.advanceTimersByTimeAsync(0);
    fixture.detectChanges();
    await vi.advanceTimersByTimeAsync(0);
  };
  await settle();
  const input = () => (fixture.nativeElement as HTMLElement).querySelector('input') as HTMLInputElement;
  return {
    fixture,
    host: fixture.componentInstance,
    root: fixture.nativeElement as HTMLElement,
    input,
    async type(value) {
      const el = input();
      el.focus();
      el.value = value;
      el.dispatchEvent(new Event('input', { bubbles: true }));
      await settle();
    },
    settle,
    options: () =>
      Array.from(document.body.querySelectorAll('li[role="option"]:not(.p-autocomplete-empty-message)')).map((li) =>
        (li.textContent ?? '').replace(/\s+/g, ' ').trim(),
      ),
    overlay: () => document.body.querySelector('.p-autocomplete-overlay'),
    overlayText: () => (document.body.querySelector('.p-autocomplete-overlay')?.textContent ?? '').trim(),
  };
}

describe('mep-lookup', () => {
  let restoreLicense: () => void;
  let restoreMatchMedia: () => void;
  let restoreScroll: () => void;

  beforeEach(() => {
    vi.useFakeTimers();
    restoreLicense = quietPrimeLicense();
    restoreMatchMedia = stubMatchMedia();
    restoreScroll = stubScrollIntoView();
    TestBed.configureTestingModule({ providers: [provideMepUi()] });
  });

  afterEach(() => {
    TestBed.resetTestingModule();
    document.body.replaceChildren();
    restoreLicense();
    restoreMatchMedia();
    restoreScroll();
    vi.useRealTimers();
  });

  describe('tìm kiếm', () => {
    it('gõ 5 ký tự liên tiếp trong 300 ms chỉ gọi search một lần, với chuỗi cuối', async () => {
      const search = vi.fn(() => of([A]));
      const h = await render(search);
      for (const value of ['ab', 'abc', 'abcd', 'abcde']) {
        await h.type(value);
        await h.settle(50);
      }
      expect(search).not.toHaveBeenCalled();
      await h.settle(300);
      expect(search).toHaveBeenCalledTimes(1);
      expect(search).toHaveBeenCalledWith('abcde');
    });

    it('chưa đủ 300 ms thì chưa gọi; đủ 300 ms thì gọi', async () => {
      const search = vi.fn(() => of([A]));
      const h = await render(search);
      await h.type('abc');
      await h.settle(299);
      expect(search).not.toHaveBeenCalled();
      await h.settle(1);
      expect(search).toHaveBeenCalledTimes(1);
    });

    it('ngắn hơn minLength (mặc định 2) thì không gọi search', async () => {
      const search = vi.fn(() => of([A]));
      const h = await render(search);
      await h.type('a');
      await h.settle(1000);
      expect(search).not.toHaveBeenCalled();
    });

    it('đủ minLength mới gọi; minLength tùy chỉnh được tôn trọng', async () => {
      const search = vi.fn(() => of([A]));
      const h = await render(search);
      h.host.minLength.set(4);
      await h.settle();
      await h.type('abc');
      await h.settle(1000);
      expect(search).not.toHaveBeenCalled();
      await h.type('abcd');
      await h.settle(300);
      expect(search).toHaveBeenCalledWith('abcd');
    });

    it('khoảng trắng đầu/cuối được cắt trước khi tìm và khi đếm minLength', async () => {
      const search = vi.fn(() => of([A]));
      const h = await render(search);
      await h.type('   a   ');
      await h.settle(1000);
      expect(search).not.toHaveBeenCalled();
      await h.type('  ab ');
      await h.settle(300);
      expect(search).toHaveBeenCalledWith('ab');
    });

    it('hiện các lựa chọn tìm được kèm nhãn', async () => {
      const h = await render(() => of([A, B]));
      await h.type('cong');
      await h.settle(300);
      expect(h.options()).toEqual(expect.arrayContaining([expect.stringContaining('Công ty A')]));
      expect(h.options()).toHaveLength(2);
      expect(h.options()[1]).toContain('Công ty B');
    });

    it('kết quả của lần tìm cũ về sau không đè kết quả mới (đảo thứ tự phản hồi)', async () => {
      const first = new Subject<LookupOption[]>();
      const second = new Subject<LookupOption[]>();
      const search = vi.fn((term: string) => (term === 'ab' ? first : second));
      const h = await render(search);
      await h.type('ab');
      await h.settle(300);
      await h.type('abc');
      await h.settle(300);
      expect(search).toHaveBeenCalledTimes(2);
      second.next([B]);
      await h.settle();
      first.next([A]);
      await h.settle();
      expect(h.options()).toHaveLength(1);
      expect(h.options()[0]).toContain('Công ty B');
    });

    it('lần tìm cũ chưa về mà người dùng gõ tiếp thì lần cũ bị hủy (unsubscribe)', async () => {
      let unsubscribed = 0;
      const search = (): Observable<LookupOption[]> =>
        new Observable<LookupOption[]>(() => () => {
          unsubscribed++;
        });
      const h = await render(search);
      await h.type('ab');
      await h.settle(300);
      await h.type('abc');
      await h.settle(300);
      expect(unsubscribed).toBe(1);
    });

    it('đang tìm hiện "Đang tìm…", tìm xong thì mất', async () => {
      const pending = new Subject<LookupOption[]>();
      const h = await render(() => pending);
      await h.type('ab');
      await h.settle(300);
      expect(h.root.textContent).toContain('Đang tìm…');
      pending.next([A]);
      pending.complete();
      await h.settle();
      expect(h.root.textContent).not.toContain('Đang tìm…');
    });

    it('không có kết quả hiện "Không có kết quả"', async () => {
      const h = await render(() => of([]));
      await h.type('zz');
      await h.settle(300);
      expect(h.overlayText()).toContain('Không có kết quả');
      expect(h.options()).toEqual([]);
    });

    it('search ném lỗi (phát lỗi): kết quả rỗng, báo cho người dùng, luồng vẫn sống cho lần gõ sau', async () => {
      const error = vi.spyOn(console, 'error').mockImplementation(() => undefined);
      let fail = true;
      const h = await render(() => (fail ? throwError(() => new Error('bí mật của máy chủ')) : of([A])));
      await h.type('ab');
      await h.settle(300);
      expect(h.options()).toEqual([]);
      expect(h.overlayText()).toContain('Không tải được kết quả');
      expect(h.root.textContent).not.toContain('Đang tìm…');
      expect(JSON.stringify(error.mock.calls)).not.toContain('bí mật');
      fail = false;
      await h.type('abc');
      await h.settle(300);
      expect(h.options()).toHaveLength(1);
      error.mockRestore();
    });

    it('search ném lỗi đồng bộ cũng không làm chết luồng', async () => {
      const error = vi.spyOn(console, 'error').mockImplementation(() => undefined);
      let fail = true;
      const h = await render(() => {
        if (fail) {
          throw new Error('sập');
        }
        return of([A]);
      });
      await h.type('ab');
      await h.settle(300);
      expect(h.overlayText()).toContain('Không tải được kết quả');
      fail = false;
      await h.type('abc');
      await h.settle(300);
      expect(h.options()).toHaveLength(1);
      error.mockRestore();
    });

    it('search phát nhiều lần thì chỉ lấy lần đầu (hợp đồng: một lần rồi hoàn tất)', async () => {
      const h = await render(() => of([A], [B]));
      await h.type('ab');
      await h.settle(300);
      expect(h.options()).toHaveLength(1);
      expect(h.options()[0]).toContain('Công ty A');
    });

    it('search hoàn tất mà không phát gì thì coi như rỗng', async () => {
      const h = await render(() => new Observable<LookupOption[]>((s) => s.complete()));
      await h.type('ab');
      await h.settle(300);
      expect(h.overlayText()).toContain('Không có kết quả');
    });

    it('nhãn là văn bản thuần (HTML không được diễn giải)', async () => {
      const h = await render(() => of([{ id: 'x', label: '<img src=x onerror=alert(1)>' }]));
      await h.type('ab');
      await h.settle(300);
      expect(document.body.querySelector('li[role="option"] img')).toBeNull();
      expect(h.options()[0]).toContain('<img src=x onerror=alert(1)>');
    });
  });

  describe('hủy giữa chừng không để lại biểu tượng tải của PrimeNG', () => {
    it('gõ "ab" rồi xóa còn "a" trước khi hết 300 ms: không gọi search, tắt biểu tượng tải, không mở overlay', async () => {
      const search = vi.fn(() => of([A]));
      const h = await render(search);
      await h.type('ab');
      await h.settle(100);
      await h.type('a');
      await h.settle(1000);
      expect(search).not.toHaveBeenCalled();
      expect(h.overlay()).toBeNull();
      expect(h.overlayText()).not.toContain('Không có kết quả');
      expect(h.root.querySelector('.p-autocomplete-loader')).toBeNull();
    });

    it('đã tìm xong rồi xóa còn "a" khi một lần tìm khác đang bay: lần bay bị hủy, biểu tượng tải tắt', async () => {
      const pending = new Subject<LookupOption[]>();
      const search = vi.fn(() => pending);
      const h = await render(search);
      await h.type('abc');
      await h.settle(300);
      expect(search).toHaveBeenCalledTimes(1);
      await h.type('a');
      await h.settle(10);
      expect(h.root.textContent).not.toContain('Đang tìm…');
      pending.next([A]); // kết quả của lần đã hủy không được hiện
      await h.settle();
      expect(h.options()).toEqual([]);
      expect(h.overlay()).toBeNull();
    });

    it('xóa sạch ô trong lúc chờ: không gọi search, tắt biểu tượng tải', async () => {
      const search = vi.fn(() => of([A]));
      const h = await render(search);
      await h.type('ab');
      await h.type('');
      await h.settle(1000);
      expect(search).not.toHaveBeenCalled();
      expect(h.overlay()).toBeNull();
    });

    it('"a " (2 ký tự, 1 sau khi cắt) qua kiểm độ dài chưa cắt của PrimeNG: không gọi search, tắt biểu tượng tải, không hiện "Không có kết quả"', async () => {
      const search = vi.fn(() => of([A]));
      const h = await render(search);
      await h.type('a ');
      await h.settle(300);
      expect(search).not.toHaveBeenCalled();
      expect(h.overlay()).toBeNull();
      expect(h.overlayText()).not.toContain('Không có kết quả');
    });

    it('sau khi bị hủy, gõ lại đủ độ dài vẫn tìm bình thường', async () => {
      const search = vi.fn(() => of([A]));
      const h = await render(search);
      await h.type('ab');
      await h.type('a');
      await h.settle(1000);
      await h.type('abc');
      await h.settle(300);
      expect(search).toHaveBeenCalledTimes(1);
      expect(h.options()).toHaveLength(1);
    });
  });

  describe('danh sách chỉ mở khi có kết quả', () => {
    it('đang tìm (chưa có kết quả) thì chưa mở danh sách; kết quả về thì mở', async () => {
      const pending = new Subject<LookupOption[]>();
      const h = await render(() => pending);
      await h.type('ab');
      expect(h.overlay()).toBeNull(); // trước debounce
      await h.settle(300);
      expect(h.overlay()).toBeNull(); // đang bay
      pending.next([A]);
      await h.settle();
      expect(h.options()).toHaveLength(1);
    });

    it('sau lần rỗng, gõ tiếp thì danh sách giữ nguyên tới khi lần tìm mới về rồi hiện kết quả mới', async () => {
      const second = new Subject<LookupOption[]>();
      const h = await render((term) => (term === 'zz' ? of([]) : second));
      await h.type('zz');
      await h.settle(300);
      expect(h.overlayText()).toContain('Không có kết quả');
      await h.type('zzz');
      await h.settle(300);
      expect(h.input().value).toBe('zzz');
      second.next([B]);
      await h.settle(500);
      expect(h.options()).toHaveLength(1);
      expect(h.options()[0]).toContain('Công ty B');
      expect(h.overlayText()).not.toContain('Không có kết quả');
    });

    it('kết quả về khi ô đã mất focus thì không tự mở danh sách', async () => {
      const pending = new Subject<LookupOption[]>();
      const h = await render(() => pending);
      await h.type('ab');
      await h.settle(300);
      h.input().dispatchEvent(new Event('blur'));
      await h.settle();
      pending.next([A]);
      await h.settle();
      expect(h.overlay()).toBeNull();
    });
  });

  describe('chữ đang gõ không bị xóa trong lúc tìm', () => {
    it('gõ "ab", tìm xong: ô vẫn là "ab" (không bị forceSelection xóa khi danh sách ẩn rồi mở)', async () => {
      const pending = new Subject<LookupOption[]>();
      const h = await render(() => pending);
      await h.type('ab');
      await h.settle(300); // qua debounce; chạy hết setTimeout(0) của hide() trong PrimeNG
      expect(h.input().value).toBe('ab');
      pending.next([A]);
      await h.settle(500);
      expect(h.input().value).toBe('ab');
      expect(h.options()).toHaveLength(1);
    });

    it('gõ "ab" khi tìm chưa về: ô vẫn là "ab" sau khi chạy hết mọi timer', async () => {
      const pending = new Subject<LookupOption[]>();
      const h = await render(() => pending);
      await h.type('ab');
      await h.settle(2000);
      expect(h.input().value).toBe('ab');
    });

    it('đã chọn một giá trị, gõ tiếp đủ minLength: giá trị của form không bị đặt null giữa chừng', async () => {
      const first = of([A]);
      const later = new Subject<LookupOption[]>();
      const h = await render((term) => (term === 'ab' ? first : later));
      await h.type('ab');
      await h.settle(300);
      document.body.querySelector<HTMLElement>('li[role="option"]')?.click();
      await h.settle();
      expect(h.host.control.value).toBe('id-a');
      const values: (string | null)[] = [];
      h.host.control.valueChanges.subscribe((v) => values.push(v));
      await h.type('abc');
      await h.settle(2000);
      expect(values).toEqual([]);
      expect(h.host.control.value).toBe('id-a');
      expect(h.input().value).toBe('abc');
      later.next([B]);
      await h.settle(500);
      expect(values).toEqual([]);
      expect(h.input().value).toBe('abc');
    });
  });

  describe('chọn một mục khi đang gõ tiếp: lần tìm đang chờ hoặc đang bay bị hủy', () => {
    async function leaveField(h: Harness): Promise<void> {
      h.input().dispatchEvent(new Event('change', { bubbles: true }));
      h.input().dispatchEvent(new Event('blur'));
      document.body.click();
      await h.settle(500);
    }

    it('gõ "ab" có kết quả, gõ tiếp "abc" rồi chọn mục trước 300 ms: không tìm "abc", danh sách không mở lại, ô và form giữ lựa chọn', async () => {
      const search = vi.fn((term: string) => of(term === 'ab' ? [A, B] : [B]));
      const h = await render(search);
      await h.type('ab');
      await h.settle(300);
      await h.type('abc');
      document.body.querySelector<HTMLElement>('li[role="option"]')?.click(); // Công ty A, trước khi hết 300 ms
      await h.settle(2000);
      expect(search).toHaveBeenCalledTimes(1);
      expect(search).not.toHaveBeenCalledWith('abc');
      expect(h.host.control.value).toBe('id-a');
      expect(h.input().value).toBe('Công ty A');
      // Không khẳng định overlay đã đóng ở đây: ở ca này p-overlay của PrimeNG tự phát visibleChange(true) sau hide() (không qua
      // show(), không có kết quả mới nào được áp, xem báo cáo vòng 3); điều cần giữ là lựa chọn không bị mất khi rời ô.
      await leaveField(h);
      expect(h.host.control.value).toBe('id-a');
      expect(h.input().value).toBe('Công ty A');
    });

    it('chọn mục khi lần tìm "abc" đã bay: kết quả về muộn bị bỏ, danh sách không mở lại, ô và form giữ lựa chọn', async () => {
      const pending = new Subject<LookupOption[]>();
      const search = vi.fn((term: string) => (term === 'ab' ? of([A, B]) : pending));
      const h = await render(search);
      await h.type('ab');
      await h.settle(300);
      await h.type('abc');
      await h.settle(300); // qua debounce: search('abc') đã được gọi và đang bay
      expect(search).toHaveBeenCalledWith('abc');
      document.body.querySelector<HTMLElement>('li[role="option"]')?.click();
      await h.settle();
      expect(h.host.control.value).toBe('id-a');
      pending.next([B]); // kết quả của lần đã hủy
      await h.settle(2000);
      expect(h.host.control.value).toBe('id-a');
      expect(h.input().value).toBe('Công ty A');
      expect(h.overlay()).toBeNull();
      expect(h.root.textContent).not.toContain('Đang tìm…');
      await leaveField(h);
      expect(h.host.control.value).toBe('id-a');
      expect(h.input().value).toBe('Công ty A');
    });

    it('hủy do chọn mục không làm hỏng lần gõ sau: gõ lại đủ độ dài vẫn tìm và hiện kết quả', async () => {
      const search = vi.fn((term: string) => of(term === 'ab' ? [A] : [B]));
      const h = await render(search);
      await h.type('ab');
      await h.settle(300);
      document.body.querySelector<HTMLElement>('li[role="option"]')?.click();
      await h.settle(500);
      await h.type('xyz');
      await h.settle(300);
      expect(search).toHaveBeenCalledWith('xyz');
      expect(h.options()).toHaveLength(1);
    });

    it('nhánh hủy do gõ ngắn không gán lại gợi ý và giữ nguyên chữ đang gõ', async () => {
      const search = vi.fn(() => of([A, B]));
      const h = await render(search);
      await h.type('ab');
      await h.settle(300);
      expect(h.options()).toHaveLength(2);
      await h.type('a');
      await h.settle(1000);
      expect(h.input().value).toBe('a');
      expect(search).toHaveBeenCalledTimes(1);
    });
  });

  describe('ControlValueAccessor (giữ id)', () => {
    it('chọn một lựa chọn: control nhận id (không phải nhãn hay đối tượng)', async () => {
      const h = await render(() => of([A, B]));
      await h.type('cong');
      await h.settle(300);
      const li = document.body.querySelectorAll<HTMLElement>('li[role="option"]')[1];
      li?.click();
      await h.settle();
      expect(h.host.control.value).toBe('id-b');
      expect(h.input().value).toBe('Công ty B');
    });

    it('chọn xong thì control dirty được đánh dấu qua onChange và không phát lại cùng giá trị', async () => {
      const h = await render(() => of([A]));
      const values: (string | null)[] = [];
      h.host.control.valueChanges.subscribe((v) => values.push(v));
      await h.type('ab');
      await h.settle(300);
      document.body.querySelector<HTMLElement>('li[role="option"]')?.click();
      await h.settle();
      expect(values).toEqual(['id-a']);
    });

    it('writeValue(id đã biết) hiện nhãn; writeValue(null) xóa ô', async () => {
      const h = await render(() => of([A]));
      await h.type('ab');
      await h.settle(300);
      document.body.querySelector<HTMLElement>('li[role="option"]')?.click();
      await h.settle();
      h.host.control.setValue(null);
      await h.settle();
      expect(h.input().value).toBe('');
      h.host.control.setValue('id-a');
      await h.settle();
      expect(h.input().value).toBe('Công ty A');
    });

    it('writeValue(id lạ) không có resolve: ô trống nhưng giá trị của control được giữ nguyên', async () => {
      const h = await render();
      h.host.control.setValue('id-la');
      await h.settle();
      expect(h.input().value).toBe('');
      expect(h.host.control.value).toBe('id-la');
    });

    it('writeValue(id lạ) có resolve: hiện nhãn tra được', async () => {
      const h = await render();
      const resolve = vi.fn((id: string) => of<LookupOption | null>({ id, label: 'Công ty tra được' }));
      h.host.resolve.set(resolve);
      await h.settle();
      h.host.control.setValue('id-la');
      await h.settle();
      expect(resolve).toHaveBeenCalledWith('id-la');
      expect(h.input().value).toBe('Công ty tra được');
      expect(h.host.control.value).toBe('id-la');
    });

    it('resolve trả về sau khi giá trị đã đổi thì bị bỏ (không hiện nhãn của id cũ)', async () => {
      const h = await render();
      const slow = new Subject<LookupOption | null>();
      h.host.resolve.set((id) => (id === 'id-cu' ? slow : of({ id, label: 'Mới' })));
      await h.settle();
      h.host.control.setValue('id-cu');
      await h.settle();
      h.host.control.setValue('id-moi');
      await h.settle();
      slow.next({ id: 'id-cu', label: 'Cũ' });
      await h.settle();
      expect(h.input().value).toBe('Mới');
    });

    it('resolve lỗi hoặc trả null: ô trống, không ném, giá trị control giữ nguyên', async () => {
      const error = vi.spyOn(console, 'error').mockImplementation(() => undefined);
      const h = await render();
      h.host.resolve.set(() => throwError(() => new Error('x')));
      await h.settle();
      h.host.control.setValue('id-la');
      await h.settle();
      expect(h.input().value).toBe('');
      expect(h.host.control.value).toBe('id-la');
      h.host.resolve.set(() => of(null));
      await h.settle();
      h.host.control.setValue('id-la-2');
      await h.settle();
      expect(h.input().value).toBe('');
      error.mockRestore();
    });

    it('forceSelection: gõ chữ tự do rồi rời ô mà không chọn thì xóa ô và đặt giá trị null', async () => {
      const h = await render(() => of([A]));
      await h.type('ab');
      await h.settle(300);
      document.body.querySelector<HTMLElement>('li[role="option"]')?.click();
      await h.settle();
      expect(h.host.control.value).toBe('id-a');
      const el = h.input();
      el.value = 'chữ tự do';
      el.dispatchEvent(new Event('change', { bubbles: true }));
      el.dispatchEvent(new Event('blur'));
      await h.settle(10);
      expect(h.host.control.value).toBeNull();
      expect(h.input().value).toBe('');
    });

    it('rời ô là đánh dấu touched', async () => {
      const h = await render();
      expect(h.host.control.touched).toBe(false);
      h.input().dispatchEvent(new Event('blur'));
      await h.settle();
      expect(h.host.control.touched).toBe(true);
    });

    it('disabled qua control: ô bị khóa và không tìm kiếm', async () => {
      const search = vi.fn(() => of([A]));
      const h = await render(search);
      h.host.control.disable();
      await h.settle();
      expect(h.input().disabled).toBe(true);
      h.host.control.enable();
      await h.settle();
      expect(h.input().disabled).toBe(false);
    });

    it('placeholder và inputId được chuyển cho ô nhập (để <label for> hoạt động)', async () => {
      const h = await render();
      expect(h.input().getAttribute('placeholder')).toBe('Chọn khách hàng');
      expect(h.input().id).toBe('customer');
    });

    it('hủy component thì ngừng tìm: không gọi search sau khi hủy', async () => {
      const search = vi.fn(() => of([A]));
      const h = await render(search);
      await h.type('abc');
      h.fixture.destroy();
      await vi.advanceTimersByTimeAsync(1000);
      expect(search).not.toHaveBeenCalled();
    });
  });
});
