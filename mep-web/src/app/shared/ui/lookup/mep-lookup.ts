import {
  afterRenderEffect,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  forwardRef,
  inject,
  input,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ControlValueAccessor, FormsModule, NG_VALUE_ACCESSOR } from '@angular/forms';
import { AutoComplete } from 'primeng/autocomplete';
import { FIELD_CONTEXT } from '../input/field-context';
import {
  EMPTY,
  Observable,
  Subject,
  catchError,
  debounce,
  defaultIfEmpty,
  defer,
  filter,
  ignoreElements,
  map,
  merge,
  of,
  switchMap,
  take,
  tap,
  timer,
} from 'rxjs';

/** Một lựa chọn của ô tra cứu: `id` là giá trị của form, `label` là chữ hiện ra. */
export interface LookupOption {
  id: string;
  label: string;
  /** Dòng phụ nhỏ dưới nhãn trong danh sách gợi ý (mã số thuế, địa chỉ…). */
  description?: string;
}

/** Chờ người dùng gõ xong rồi mới tìm (milli giây). */
const DEBOUNCE_MS = 300;

function isOption(value: unknown): value is LookupOption {
  return (
    typeof value === 'object' &&
    value !== null &&
    typeof (value as { id?: unknown }).id === 'string' &&
    typeof (value as { label?: unknown }).label === 'string'
  );
}

/**
 * Ô tra cứu từ xa: `<mep-lookup [formControl]="form.controls.customerId" [search]="searchCustomers" />`. Là
 * `ControlValueAccessor` giữ **`id`** của lựa chọn (chuỗi) chứ không giữ nhãn hay đối tượng; giá trị rỗng là `null`.
 *
 * - `search(term)` trả `Observable<LookupOption[]>` phát **một lần** rồi hoàn tất (như `HttpClient`); phát nhiều lần thì
 *   chỉ lấy lần đầu, hoàn tất mà không phát gì thì coi như rỗng. Lỗi (kể cả ném đồng bộ) cho kết quả rỗng và thông điệp
 *   "Không tải được kết quả", ghi một dòng log không chép nội dung lỗi; luồng không chết nên lần gõ sau vẫn tìm được.
 * - Chờ 300 ms sau lần gõ cuối (`debounce` của rxjs); chuỗi (đã cắt khoảng trắng) ngắn hơn `minLength` (mặc định 2)
 *   không gọi `search` và hủy lần tìm đang bay. Mỗi lần tìm mới hủy lần trước (`switchMap`) nên kết quả cũ về muộn không
 *   đè kết quả mới.
 * - `forceSelection` luôn bật: gõ chữ tự do rồi rời ô mà không chọn thì ô bị xóa và giá trị thành `null`.
 * - **Hiển thị id đã có sẵn** (form nạp lại bản ghi, `writeValue(id)`): ô chỉ biết nhãn của các lựa chọn đã thấy trong
 *   phiên tìm hiện tại. Với `id` lạ, ô để trống (giá trị của form vẫn giữ nguyên, không bị đặt lại) trừ khi màn hình
 *   truyền `resolve(id)` (tra một bản ghi theo id) để lấy nhãn; `resolve` lỗi hoặc trả `null` cũng để trống.
 * - Nhãn và mô tả hiện bằng nội suy (văn bản thuần).
 *
 * **Phụ thuộc vào hành vi bên trong của PrimeNG** (đã kiểm với primeng 22.1.6, ghim chính xác). `search()` của nó bật cờ
 * `loading` rồi phát `completeMethod`; một `effect` trong constructor chạy `handleSuggestionsChange()` (đọc `loading()`
 * nên bị theo dõi): thấy cờ bật thì mở hoặc **đóng** danh sách rồi tắt cờ. Đóng danh sách khi ô đang có chữ làm
 * `updateInputWithForceSelection()` xóa ô và đặt giá trị `null` (`forceSelection`). Vì vậy `onComplete` tắt cờ ngay
 * (effect không có gì để làm, chữ đang gõ và gợi ý cũ được giữ tới khi có kết quả mới), và chỉ khi kết quả về mà ô còn
 * focus thì bật lại cờ ngay trước khi đổi gợi ý để PrimeNG tự mở danh sách hoặc thông điệp rỗng. Nhánh hủy và nhánh
 * "ngắn sau khi cắt" cũng chỉ tắt cờ, không gán gợi ý mới. **Khi nâng PrimeNG phải kiểm lại** `search()`, effect trong
 * constructor, `handleSuggestionsChange()` và `updateInputWithForceSelection()`: các spec "tìm xong thì mở", "mất
 * focus" và "chữ đang gõ không bị xóa" sẽ đỏ nếu hành vi đổi.
 *
 * Gợi ý cũ (kể cả thông điệp "Không có kết quả" cũ) còn hiện trong lúc đang tìm mới; dòng "Đang tìm…" báo trạng thái. Chọn
 * một mục hủy lần tìm đang chờ debounce hoặc đang bay (`cancelled`), nên kết quả của chuỗi cũ không mở lại danh sách đè
 * lên lựa chọn.
 */
@Component({
  selector: 'mep-lookup',
  imports: [AutoComplete, FormsModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [{ provide: NG_VALUE_ACCESSOR, useExisting: forwardRef(() => MepLookup), multi: true }],
  template: `
    <div class="mep-lookup" (input)="onNativeInput($event)">
      <p-autocomplete
        [ngModel]="selected()"
        [ngModelOptions]="{ standalone: true }"
        (ngModelChange)="onModelChange($event)"
        [suggestions]="suggestions()"
        optionLabel="label"
        [forceSelection]="true"
        [delay]="0"
        [minQueryLength]="minLength()"
        [disabled]="disabled()"
        [invalid]="invalid()"
        [placeholder]="placeholder()"
        [inputId]="id()"
        [ariaLabel]="ariaLabel()"
        [emptyMessage]="emptyMessage()"
        [fluid]="true"
        [appendTo]="appendToBody() ? 'body' : undefined"
        (completeMethod)="onComplete($event.query)"
        (onBlur)="touch()"
      >
        <ng-template #item let-option>
          <span class="mep-lookup-option">
            <span>{{ option.label }}</span>
            @if (option.description) {
              <small class="mep-lookup-description">{{ option.description }}</small>
            }
          </span>
        </ng-template>
      </p-autocomplete>
      <span class="mep-lookup-status" [class.mep-lookup-compact]="compact()" role="status" aria-live="polite">{{
        searching() ? 'Đang tìm…' : ''
      }}</span>
    </div>
  `,
  styles: `
    :host {
      display: block;
    }
    .mep-lookup-option {
      display: flex;
      flex-direction: column;
    }
    .mep-lookup-description,
    .mep-lookup-status {
      color: var(--p-text-muted-color, #64748b);
    }
    .mep-lookup-status.mep-lookup-compact {
      min-height: 0;
    }
    .mep-lookup-status {
      display: block;
      min-height: 1.25rem;
      font-size: 0.875rem;
    }
  `,
})
export class MepLookup implements ControlValueAccessor {
  /** Tìm theo chuỗi người dùng gõ; xem mô tả lớp về hợp đồng. */
  readonly search = input.required<(term: string) => Observable<LookupOption[]>>();
  /** Tra một lựa chọn theo `id` để hiện nhãn cho giá trị có sẵn (tùy chọn). */
  readonly resolve = input<(id: string) => Observable<LookupOption | null>>();
  /** Số ký tự tối thiểu (sau khi cắt khoảng trắng) mới tìm. */
  readonly minLength = input(2);
  readonly placeholder = input<string>();
  /** `id` của ô nhập, để `<label for>` trỏ vào được; nằm trong `mep-field` thì tự có. */
  readonly inputId = input<string>();
  /** Danh sách gợi ý vẽ ở cuối trang thay vì trong ô: cần khi ô nằm trong khung cuộn (bảng dòng hàng), nếu không sẽ bị cắt. */
  readonly appendToBody = input(false);
  /** Không chừa sẵn chỗ cho dòng "Đang tìm…" (ô trong bảng). */
  readonly compact = input(false);
  /** Nhãn cho trình đọc màn hình khi không có `<label>` (ô trong bảng). */
  readonly ariaLabel = input<string>();

  private readonly field = inject(FIELD_CONTEXT, { optional: true });
  protected readonly id = computed(() => this.inputId() ?? this.field?.inputId);
  protected readonly invalid = computed(() => this.field?.invalid() ?? false);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;

  protected readonly selected = signal<LookupOption | null>(null);
  protected readonly suggestions = signal<LookupOption[]>([]);
  protected readonly searching = signal(false);
  protected readonly failed = signal(false);
  protected readonly disabled = signal(false);

  private readonly auto = viewChild(AutoComplete);

  private value: string | null = null;
  private known = new Map<string, LookupOption>();
  private onChange: (value: string | null) => void = () => undefined;
  private onTouched: () => void = () => undefined;

  /** Chuỗi người gõ (PrimeNG chỉ phát khi đủ độ dài). */
  private readonly queries = new Subject<string>();
  /** Người dùng đã gõ ngắn hơn `minLength`: hủy lần tìm đang chờ hoặc đang bay. */
  private readonly cancelled = new Subject<void>();
  private readonly resolveRequests = new Subject<string | null>();

  protected emptyMessage(): string {
    return this.failed() ? 'Không tải được kết quả, hãy thử lại' : 'Không có kết quả';
  }

  constructor() {
    const destroyRef = inject(DestroyRef);

    // PrimeNG chỉ tô viền đỏ, không đặt `aria-*` lên ô gõ. Thiếu chúng thì trình đọc màn hình không báo lỗi và `focusFirstError`
    // không tìm thấy ô. Pha `write` chạy trước các việc hẹn sau khi vẽ xong, trong đó có `focusFirstError`.
    afterRenderEffect({
      write: () => {
        const states = {
          'aria-invalid': this.invalid() ? 'true' : null,
          'aria-required': this.field?.required() ? 'true' : null,
          'aria-describedby': this.field?.describedBy() ?? null,
        };
        const input = this.host.querySelector('input');
        for (const [name, value] of Object.entries(states)) {
          if (value === null) {
            input?.removeAttribute(name);
          } else {
            input?.setAttribute(name, value);
          }
        }
      },
    });

    merge(this.queries.pipe(map((query) => query.trim())), this.cancelled.pipe(map((): null => null)))
      .pipe(
        // Hủy (null) có hiệu lực ngay; chuỗi thật chờ 300 ms im lặng, và chuỗi mới thay chuỗi đang chờ.
        debounce((item) => (item === null ? of(0) : timer(DEBOUNCE_MS))),
        switchMap((item) => this.run(item)),
        takeUntilDestroyed(destroyRef),
      )
      .subscribe();

    this.resolveRequests
      .pipe(
        switchMap((id) => this.resolveLabel(id)),
        takeUntilDestroyed(destroyRef),
      )
      .subscribe((option) => {
        this.known.set(option.id, option);
        this.selected.set(option);
      });

    // `resolve` đến muộn hơn giá trị đầu tiên: tra lại giá trị chưa có nhãn.
    effect(() => {
      const resolve = this.resolve();
      untracked(() => {
        if (resolve && this.value !== null && this.selected() === null) {
          this.resolveRequests.next(this.value);
        }
      });
    });
  }

  writeValue(id: string | null | undefined): void {
    this.value = id === null || id === undefined || id === '' ? null : id;
    if (this.value === null) {
      this.selected.set(null);
      this.resolveRequests.next(null);
      return;
    }
    const known = this.known.get(this.value);
    if (known) {
      this.selected.set(known);
      this.resolveRequests.next(null);
      return;
    }
    this.selected.set(null);
    this.resolveRequests.next(this.value);
  }

  registerOnChange(fn: (value: string | null) => void): void {
    this.onChange = fn;
  }

  registerOnTouched(fn: () => void): void {
    this.onTouched = fn;
  }

  setDisabledState(isDisabled: boolean): void {
    this.disabled.set(isDisabled);
  }

  protected touch(): void {
    this.onTouched();
  }

  protected onComplete(query: string): void {
    // PrimeNG vừa bật cờ tải: tắt ngay để effect của nó không đi vào nhánh đóng danh sách (sẽ xóa chữ đang gõ).
    this.auto()?.loading.set(false);
    this.queries.next(query);
  }

  /** Gõ ngắn hơn `minLength`: PrimeNG không phát gì, nên tự hủy lần tìm cũ ở đây. */
  protected onNativeInput(event: Event): void {
    const target = event.target;
    if (target instanceof HTMLInputElement && target.value.trim().length < this.minLength()) {
      this.cancelled.next();
    }
  }

  /** PrimeNG báo lựa chọn đổi: đối tượng là đã chọn, `null` là đã xóa (kể cả `forceSelection` xóa khi rời ô). */
  protected onModelChange(model: unknown): void {
    if (isOption(model)) {
      // Đã chọn: hủy lần tìm đang chờ debounce hoặc đang bay, kẻo kết quả về muộn mở lại danh sách đè lên lựa chọn.
      this.cancelled.next();
      this.known.set(model.id, model);
      this.selected.set(model);
      this.emit(model.id);
    } else {
      this.selected.set(null);
      this.emit(null);
    }
  }

  private emit(next: string | null): void {
    if (next !== this.value) {
      this.value = next;
      this.onChange(next);
    }
  }

  /** Một lần tìm; luôn kết thúc và không bao giờ ném lỗi ra luồng chính. */
  private run(term: string | null): Observable<never> {
    if (term === null) {
      this.searching.set(false);
      this.auto()?.loading.set(false);
      return EMPTY;
    }
    if (term.length < this.minLength()) {
      // Ngắn sau khi cắt ("a " qua được kiểm độ dài chưa cắt của PrimeNG): chỉ tắt cờ, không gán gợi ý (sẽ mở danh sách).
      this.searching.set(false);
      this.auto()?.loading.set(false);
      return EMPTY;
    }
    this.searching.set(true);
    this.failed.set(false);
    return defer(() => this.search()(term)).pipe(
      take(1),
      defaultIfEmpty<LookupOption[], LookupOption[]>([]),
      map((result) => (Array.isArray(result) ? result.filter(isOption) : [])),
      catchError(() => {
        console.error('mep-lookup: tìm kiếm thất bại, hiện kết quả rỗng.');
        this.failed.set(true);
        return of<LookupOption[]>([]);
      }),
      tap((result) => {
        const retained = this.selected();
        this.known = new Map(result.map((option) => [option.id, option]));
        if (retained) {
          this.known.set(retained.id, retained);
        }
        // Mảng mới mỗi lần: PrimeNG chỉ xử lý khi đầu vào đổi tham chiếu.
        this.suggestions.set([...result]);
        // PrimeNG chỉ mở/đóng danh sách theo gợi ý khi cờ "đang tải" đang bật; ô đã mất focus thì không tự mở lại.
        const auto = this.auto();
        if (auto?.focused()) {
          auto.loading.set(true);
        }
        this.searching.set(false);
      }),
      ignoreElements(),
    );
  }

  private resolveLabel(id: string | null): Observable<LookupOption> {
    const resolve = this.resolve();
    if (id === null || !resolve) {
      return EMPTY;
    }
    return defer(() => resolve(id)).pipe(
      take(1),
      catchError(() => {
        console.error('mep-lookup: không tra được nhãn của giá trị hiện có, để trống.');
        return EMPTY;
      }),
      // Bỏ kết quả của id cũ nếu giá trị đã đổi trong lúc chờ.
      filter((option): option is LookupOption => isOption(option) && option.id === id && this.value === id),
    );
  }
}
