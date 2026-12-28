import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { ApiClient, DownloadedFile } from '@api/api-client';
import { Observable, of, Subject, throwError } from 'rxjs';
import { MepDownloadButton } from './download/mep-download-button';
import { MepFilterBar } from './filter/mep-filter-bar';
import { MepFileDrop } from './input/mep-file-drop';
import { MepPageHeader } from './layout/mep-page-header';
import { MepTabs } from './layout/mep-tabs';
import { MepRef } from './ref/mep-ref';

/** Các thành phần nhỏ của `mep-ui`, mỗi thứ vài hành vi. */
describe('mep-tabs', () => {
  async function render() {
    const fixture = TestBed.createComponent(MepTabs);
    fixture.componentRef.setInput('label', 'Thông tin');
    fixture.componentRef.setInput('active', 'a');
    fixture.componentRef.setInput(
      'tabs',
      ['a', 'b', 'c'].map((key) => ({ key, label: key.toUpperCase() })),
    );
    document.body.append(fixture.nativeElement as HTMLElement);
    await fixture.whenStable();
    const opened: string[] = [];
    fixture.componentInstance.activeChange.subscribe((key) => opened.push(key));
    const buttons = Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('button'));
    return { fixture, opened, buttons };
  }

  afterEach(() => document.body.replaceChildren());

  it('chỉ thẻ đang mở nằm trong thứ tự Tab; mũi tên, Home, End chuyển focus mà không mở', async () => {
    const { buttons, opened } = await render();
    expect(buttons.map((button) => button.tabIndex)).toEqual([0, -1, -1]);
    const press = (key: string) =>
      document.activeElement?.dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true }));
    buttons[0]?.focus();
    for (const [key, index] of [
      ['ArrowRight', 1],
      ['End', 2],
      ['ArrowRight', 0],
      ['ArrowLeft', 2],
      ['Home', 0],
    ] as const) {
      press(key);
      expect(document.activeElement).toBe(buttons[index]);
    }
    expect(opened).toEqual([]);
  });

  it('bấm thì báo màn hình, không tự đổi thẻ; bấm thẻ đang mở thì thôi', async () => {
    const { buttons, opened, fixture } = await render();
    buttons[1]?.click();
    buttons[0]?.click();
    await fixture.whenStable();
    expect(opened).toEqual(['b']);
    expect(buttons[0]?.getAttribute('aria-selected')).toBe('true');
  });
});

describe('mep-filter-bar', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  function render(search: string | null = null) {
    const fixture = TestBed.createComponent(MepFilterBar);
    fixture.componentRef.setInput('search', search);
    fixture.componentRef.setInput('active', true);
    fixture.detectChanges();
    const root = fixture.nativeElement as HTMLElement;
    const sent: (string | null)[] = [];
    fixture.componentInstance.searchChange.subscribe((q) => sent.push(q));
    const type = (text: string) => {
      const input = root.querySelector('input') as HTMLInputElement;
      input.value = text;
      input.dispatchEvent(new Event('input'));
    };
    return { fixture, root, sent, type };
  }

  it('chờ gõ xong mới tìm, một lần', () => {
    const { sent, type } = render();
    type('c');
    vi.advanceTimersByTime(200);
    type('cơ khí ');
    vi.advanceTimersByTime(300);
    expect(sent).toEqual(['cơ khí']);
  });

  it('Enter tìm ngay; không đổi gì thì không phát; xóa hết là null', () => {
    const { root, sent, type } = render('abc');
    root.querySelector('form')?.dispatchEvent(new Event('submit', { cancelable: true }));
    expect(sent).toEqual([]);
    type('');
    root.querySelector('form')?.dispatchEvent(new Event('submit', { cancelable: true }));
    vi.advanceTimersByTime(1000);
    expect(sent).toEqual([null]);
  });

  it('bỏ lọc thì hủy lần tìm đang chờ', () => {
    const { fixture, root, sent, type } = render();
    const cleared = vi.fn();
    fixture.componentInstance.cleared.subscribe(cleared);
    type('x');
    root.querySelector('button')?.click();
    vi.advanceTimersByTime(1000);
    expect(cleared).toHaveBeenCalledOnce();
    expect(sent).toEqual([]);
  });
});

describe('mep-ref', () => {
  async function shown(kind: string, id: string | null): Promise<string> {
    TestBed.configureTestingModule({
      providers: [
        {
          provide: ApiClient,
          useValue: {
            get: () =>
              of([
                { id: 'a', code: 'KH-01', name: 'Cơ khí A', inactive: false },
                { id: 'cu', code: 'KH-02', name: 'Cũ', inactive: true },
              ]),
          },
        },
      ],
    });
    const fixture = TestBed.createComponent(MepRef);
    fixture.componentRef.setInput('kind', kind);
    fixture.componentRef.setInput('id', id);
    await fixture.whenStable();
    await new Promise((resolve) => setTimeout(resolve));
    await fixture.whenStable();
    return (fixture.nativeElement as HTMLElement).textContent.trim();
  }

  it.each([
    ['CUSTOMER', 'a', 'KH-01 · Cơ khí A'],
    ['USER', 'a', 'Cơ khí A'],
    ['CUSTOMER', 'cu', 'KH-02 · Cũ (ngừng dùng)'],
    ['CUSTOMER', 'lạ', 'Không rõ'],
    ['CUSTOMER', null, '—'],
  ])('%s %s hiện "%s"', async (kind, id, text) => expect(await shown(kind, id)).toBe(text));
});

describe('mep-page-header', () => {
  it('có đúng một h1 và đường về', async () => {
    TestBed.configureTestingModule({ providers: [provideRouter([])] });
    const fixture = TestBed.createComponent(MepPageHeader);
    fixture.componentRef.setInput('title', 'KH-01');
    fixture.componentRef.setInput('backLink', '/masterdata/customers');
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    expect(root.querySelectorAll('h1')).toHaveLength(1);
    expect(root.querySelector('a')?.getAttribute('href')).toBe('/masterdata/customers');
  });
});

describe('mep-download-button', () => {
  function render(load: () => Observable<DownloadedFile>) {
    const fixture = TestBed.createComponent(MepDownloadButton);
    fixture.componentRef.setInput('load', load);
    fixture.componentRef.setInput('fallbackName', 'du-phong.xlsx');
    fixture.detectChanges();
    const button = (fixture.nativeElement as HTMLElement).querySelector('button') as HTMLButtonElement;
    return { fixture, button };
  }

  afterEach(() => vi.restoreAllMocks());

  it('khóa nút trong lúc tải, rồi lưu bằng tên của lõi hoặc tên dự phòng', () => {
    const names: string[] = [];
    URL.createObjectURL = vi.fn(() => 'blob:x');
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      names.push(this.download);
    });
    const file = new Subject<DownloadedFile>();
    const { fixture, button } = render(() => file);
    button.click();
    fixture.detectChanges();
    expect(button.disabled).toBe(true);
    file.next({ blob: new Blob(['x']), fileName: null });
    fixture.detectChanges();
    expect(button.disabled).toBe(false);
    expect(names).toEqual(['du-phong.xlsx']);
  });

  it('lỗi thì mở lại nút và báo cho màn hình', () => {
    const { fixture, button } = render(() => throwError(() => new Error('hỏng')));
    const failed = vi.fn();
    fixture.componentInstance.failed.subscribe(failed);
    button.click();
    fixture.detectChanges();
    expect(failed).toHaveBeenCalledOnce();
    expect(button.disabled).toBe(false);
  });
});

describe('mep-file-drop', () => {
  async function render() {
    const fixture = TestBed.createComponent(MepFileDrop);
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    const picked: string[] = [];
    fixture.componentInstance.picked.subscribe((file) => picked.push(file.name));
    const drop = async (...names: string[]) => {
      const event = new Event('drop', { bubbles: true, cancelable: true });
      Object.assign(event, { dataTransfer: { files: names.map((name) => new File(['a'], name)) } });
      root.querySelector('label')?.dispatchEvent(event);
      await fixture.whenStable();
      return event;
    };
    return { fixture, root, picked, drop };
  }

  it('thả một tệp thì phát tệp đó và không để trình duyệt mở tệp', async () => {
    const { picked, drop } = await render();
    expect((await drop('a.csv')).defaultPrevented).toBe(true);
    expect(picked).toEqual(['a.csv']);
  });

  it('thả nhiều tệp thì không nhận tệp nào và nói rõ', async () => {
    const { root, picked, drop } = await render();
    await drop('a.csv', 'b.csv');
    expect(picked).toEqual([]);
    expect(root.querySelector('[role=alert]')?.textContent).toContain('chỉ nạp được một tệp');
  });

  it('đang tải thì không nhận tệp mới', async () => {
    const { fixture, root, picked, drop } = await render();
    fixture.componentRef.setInput('busy', true);
    await fixture.whenStable();
    await drop('a.csv');
    expect(picked).toEqual([]);
    expect(root.querySelector('input')?.disabled).toBe(true);
  });
});
