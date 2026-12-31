import { HttpRequest, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting, TestRequest } from '@angular/common/http/testing';
import { computed, EnvironmentProviders, Provider, signal, WritableSignal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Routes, withComponentInputBinding } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { API_BASE_URL } from '@api/api-base-url';
import type { GrantResponse } from '@api/generated';
import { Notifier, Question, QuestionAnswer } from '@shared/notify/notifier';
import { PERMISSIONS } from '@shared/permissions';
import { NEVER, Observable, of } from 'rxjs';
import { AuthService } from '../auth/auth.service';
import { APP_MODULES } from '../layout/app-module';
import { SessionStore } from '../session/session.store';
import { UpdatesService } from '../updates/updates.service';

const BASE = 'http://core.test';

/** Đứng tên người dùng của mọi test màn hình. */
export const ME = '00000000-0000-7000-8000-00000000000a';

/** `Notifier` ghi lại những gì màn hình báo và hỏi; câu trả lời đặt ở `answer`. */
export class FakeNotifier extends Notifier {
  readonly infos: string[] = [];
  readonly errors: string[] = [];
  readonly questions: Question[] = [];
  /** `null` là bấm "Quay lại". */
  answer: QuestionAnswer | null = { comment: null };
  /** Chạy trong lúc hộp thoại còn mở. */
  whileAsking: () => void = () => undefined;

  error(notice: { title: string }): void {
    this.errors.push(notice.title);
  }
  info(notice: { title: string }): void {
    this.infos.push(notice.title);
  }
  confirmConflict(): Observable<never> {
    return NEVER;
  }
  ask(question: Question): Observable<QuestionAnswer | null> {
    this.questions.push(question);
    this.whileAsking();
    return of(this.answer);
  }
}

/**
 * Chạy một màn hình thật (route, kho, form, `mep-ui`) trên HTTP giả. Chỉ phiên đăng nhập, thông báo và change feed là giả. `providers`
 * thường là `provideMepUi()`.
 */
export class Screen {
  readonly notifier = new FakeNotifier();
  readonly permissions: WritableSignal<readonly string[]>;
  readonly grants = signal<readonly GrantResponse[]>([]);
  /** Các quyền cần xác thực hai lớp mà người dùng chưa xác thực; trống là không quyền nào cần. */
  readonly mfaPermissions = signal<readonly string[]>([]);
  /** Giả một thay đổi tới từ change feed. */
  readonly change: (topic: string, ids: readonly string[]) => void;
  private readonly stubs: [object, string][] = [];
  harness!: RouterTestingHarness;
  http!: HttpTestingController;

  constructor(routes: Routes, permissions: readonly string[], providers: (Provider | EnvironmentProviders)[]) {
    this.permissions = signal(permissions);
    this.stubBrowser();
    const listeners = new Map<string, Set<(ids: readonly string[]) => void>>();
    const anyone = new Set<() => void>();
    this.change = (topic, ids) => {
      listeners.get(topic)?.forEach((listener) => listener(ids));
      anyone.forEach((listener) => listener());
    };
    TestBed.configureTestingModule({
      providers: [
        provideRouter([...routes, { path: '**', children: [] }], withComponentInputBinding()),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: API_BASE_URL, useValue: BASE },
        { provide: AuthService, useValue: { isAuthenticated: signal(true) } },
        { provide: APP_MODULES, useValue: [] },
        { provide: PERMISSIONS, useValue: computed(() => new Set(this.permissions())) },
        {
          provide: UpdatesService,
          useValue: {
            watch: (topic: string, { changed }: { changed: (ids: readonly string[]) => void }) => {
              const own = listeners.get(topic) ?? new Set();
              listeners.set(topic, own.add(changed));
              return () => own.delete(changed);
            },
            watchAny: (listener: () => void) => {
              anyone.add(listener);
              return () => anyone.delete(listener);
            },
          },
        },
        {
          provide: SessionStore,
          useValue: {
            status: signal('ready'),
            me: () => ({
              userId: ME,
              mfa:
                this.mfaPermissions().length === 0
                  ? null
                  : { permissions: this.mfaPermissions(), validUntil: null, acrValues: 'mep-mfa' },
              grants: this.grants(),
            }),
            permissions: () => new Set(this.permissions()),
            can: (code: string) => this.permissions().includes(code),
            canEverywhere: (code: string) =>
              this.grants().some((grant) => grant.permission === code && grant.orgUnitId === null),
            canAnyInModule: () => true,
            ensureLoaded: () => Promise.resolve(),
          },
        },
        ...providers,
        { provide: Notifier, useValue: this.notifier },
      ],
    });
  }

  async open(url: string): Promise<void> {
    this.http = TestBed.inject(HttpTestingController);
    this.harness = await RouterTestingHarness.create();
    await this.go(url);
  }

  async go(url: string): Promise<void> {
    await this.harness.navigateByUrl(url);
    await this.settle();
  }

  async settle(): Promise<void> {
    await this.harness.fixture.whenStable();
    await new Promise((resolve) => setTimeout(resolve));
    await this.harness.fixture.whenStable();
  }

  root(): HTMLElement {
    return this.harness.fixture.nativeElement as HTMLElement;
  }

  text(selector?: string): string {
    const found = selector === undefined ? this.root() : this.root().querySelector(selector);
    return found?.textContent.replace(/\s+/g, ' ').trim() ?? '';
  }

  buttons(): string[] {
    return Array.from(this.root().querySelectorAll('button')).map((button) => button.textContent.trim());
  }

  async click(label: string): Promise<void> {
    const found = Array.from(this.root().querySelectorAll('button')).find((b) => b.textContent.trim() === label);
    if (found === undefined) {
      throw new Error(`Không thấy nút "${label}", chỉ có: ${this.buttons().join(', ')}`);
    }
    found.click();
    await this.settle();
  }

  /** Ô nhập theo nhãn. */
  field(label: string): HTMLInputElement {
    const found = Array.from(this.root().querySelectorAll('label')).find((l) => l.textContent.trim().startsWith(label));
    const input = this.root().querySelector<HTMLInputElement>(`#${found?.htmlFor ?? 'khong-co'}`);
    if (input === null) {
      throw new Error(`Không thấy ô "${label}"`);
    }
    return input;
  }

  async type(input: HTMLInputElement, value: string): Promise<void> {
    input.value = value;
    input.dispatchEvent(new Event('input', { bubbles: true }));
    await this.settle();
  }

  /** Request đang chờ của đúng phương thức và đường dẫn. */
  request(method: string, path: string): TestRequest {
    const found = this.live((r) => r.method === method && r.url === `${BASE}${path}`);
    const [only] = found;
    if (only === undefined || found.length > 1) {
      throw new Error(`Chờ đúng một ${method} ${path}, có ${String(found.length)}.`);
    }
    return only;
  }

  pending(path: string): TestRequest[] {
    return this.live((r) => r.url === `${BASE}${path}`);
  }

  async reply(target: TestRequest, body: object | null, version = 1, status = 200): Promise<void> {
    target.flush(body, { status, statusText: 'x', headers: { ETag: `"${String(version)}"` } });
    await this.settle();
  }

  async problem(target: TestRequest, status: number, code: string, errors: object[] = []): Promise<void> {
    target.flush(
      { status, code, title: 'Lỗi', detail: 'Chi tiết lỗi', traceId: 'a'.repeat(32), errors },
      { status, statusText: 'x' },
    );
    await this.settle();
  }

  /** Dọn sau mỗi test. */
  dispose(): void {
    TestBed.resetTestingModule();
    document.body.replaceChildren();
    for (const [target, name] of this.stubs) {
      Reflect.deleteProperty(target, name);
    }
  }

  /** Các request còn chờ, bỏ những request màn hình đã tự hủy. */
  private live(match: (request: HttpRequest<unknown>) => boolean): TestRequest[] {
    return this.http.match(match).filter((request) => !request.cancelled);
  }

  /** Hai thứ jsdom thiếu mà danh sách gợi ý của ô tra cứu cần. */
  private stubBrowser(): void {
    const matchMedia = (): object => ({
      matches: false,
      addEventListener: () => undefined,
      removeEventListener: () => undefined,
    });
    for (const [target, name, value] of [
      [window, 'matchMedia', matchMedia],
      [Element.prototype, 'scrollIntoView', () => undefined],
    ] as const) {
      if (Reflect.get(target, name) === undefined) {
        Object.defineProperty(target, name, { configurable: true, value });
        this.stubs.push([target, name]);
      }
    }
  }

  /** Trả lời mọi lần tra tên đang chờ: tên là chính id. */
  async nameLabels(): Promise<void> {
    for (const wanted of this.live((r) => r.url.startsWith(`${BASE}/api/labels/`))) {
      const ids = wanted.request.params.getAll('ids') ?? [];
      wanted.flush(ids.map((id) => ({ id, code: null, name: `tên-${id}`, inactive: false })));
    }
    await this.settle();
  }
}
