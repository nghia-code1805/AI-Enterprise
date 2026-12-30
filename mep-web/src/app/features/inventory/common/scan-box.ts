import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  ElementRef,
  inject,
  Injector,
  input,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ApiClient, OperationData } from '@api/api-client';
import type { ScanMatch } from '@api/generated';
import { SessionStore } from '@core/session';
import { formatViDate } from '@shared/format';
import { catchError, concatMap, isObservable, Observable, of, Subject, switchMap, take } from 'rxjs';
import { beep } from './beep';

/** Màn hình đã làm gì với mã vừa quét. */
export interface ScanAnswer {
  ok: boolean;
  text: string;
}

export const accepted = (text: string): ScanAnswer => ({ ok: true, text });
export const refused = (text: string): ScanAnswer => ({ ok: false, text });

/** "SUA · Sữa tươi", "SUA · Sữa tươi, lô L1", "Ô A-01, kho K1". */
export function scanName({ kind, itemCode, itemName, lotNo, locationCode, warehouseCode }: ScanMatch): string {
  return kind === 'LOCATION'
    ? `Ô ${locationCode ?? ''}, kho ${warehouseCode ?? ''}`
    : `${itemCode ?? ''} · ${itemName ?? ''}${lotNo === null ? '' : `, lô ${lotNo}`}`;
}

/** Chữ có dấu: máy quét gõ như bàn phím nên bộ gõ tiếng Việt đang bật thì `AA` thành `Â`. */
const ACCENTED = /[^\x20-\x7e]/;

/**
 * Ô quét mã dùng chung của kho: `<mep-scan-box [take]="take" />`. Máy quét gõ như bàn phím rồi bấm Enter; `take` nhận chỗ khớp và trả lời đã
 * làm gì. Quét nhanh hơn mạng thì các mã xếp hàng, không mất mã nào. Một mã khớp nhiều nơi thì hỏi; `fits` cho màn hình bỏ trước những nơi
 * chắc chắn không phải. Không khớp hoặc màn hình từ chối thì báo bằng chữ và tiếng bíp.
 */
@Component({
  selector: 'mep-scan-box',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (allowed) {
      <div class="mep-scan">
        <label for="mep-scan-code">Quét mã</label>
        <input
          #code
          id="mep-scan-code"
          type="text"
          class="mep-input"
          autocomplete="off"
          autocapitalize="off"
          spellcheck="false"
          placeholder="Bấm vào đây rồi quét"
          aria-describedby="mep-scan-hint"
          [disabled]="choices().length > 0"
          (keydown.enter)="onEnter($event)"
        />
        <span id="mep-scan-hint" class="mep-scan-hint">{{ hint() }}</span>
        @if (place(); as place) {
          <span class="mep-scan-place" data-testid="scan-place">
            {{ place }}
            <button type="button" class="mep-link-button" (click)="placeCleared.emit()">Bỏ ô này</button>
          </span>
        }
      </div>
      <p class="mep-scan-answer" role="status">{{ answer()?.ok === true ? answer()?.text : '' }}</p>
      @if (answer()?.ok === false) {
        <p class="mep-form-error mep-scan-answer" role="alert">{{ answer()?.text }}</p>
      }
      @if (choices().length > 0) {
        <div #choice class="mep-note" role="group" tabindex="-1" aria-label="Mã khớp nhiều nơi">
          Mã “{{ asked() }}” khớp nhiều nơi. Chọn đúng thứ vừa quét:
          <ul>
            @for (match of choices(); track $index) {
              <li>
                <button type="button" class="mep-link-button" (click)="picked.next(match)">
                  {{ describe(match) }}
                </button>
              </li>
            }
          </ul>
          <button type="button" class="mep-link-button" (click)="picked.next(null)">Bỏ qua mã này</button>
        </div>
      }
    }
  `,
  styles: `
    :host {
      display: block;
    }
    .mep-scan {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.5rem 0.75rem;
    }
    .mep-scan label {
      font-weight: 600;
    }
    .mep-scan input {
      flex: 0 1 20rem;
      width: auto;
    }
    .mep-scan-hint {
      color: var(--p-text-muted-color, #64748b);
      font-size: 0.875rem;
    }
    .mep-scan-place {
      font-weight: 600;
    }
    .mep-scan-answer {
      min-height: 1.25rem;
      margin: 0.25rem 0 0.75rem;
    }
    .mep-scan-answer[role='status']:empty:has(+ [role='alert']) {
      display: none;
    }
    ul {
      margin: 0.25rem 0;
    }
  `,
})
export class ScanBox {
  readonly take = input.required<(match: ScanMatch) => ScanAnswer | Observable<ScanAnswer>>();
  readonly fits = input<(match: ScanMatch) => boolean>(() => true);
  readonly hint = input('Quét tem hàng, tem lô, tem ô hoặc mã vạch.');
  /** Ô mà các lần quét sau đi vào, dạng chữ; `null` là chưa quét tem ô nào. */
  readonly place = input<string | null>(null);
  readonly placeCleared = output();

  private readonly api = inject(ApiClient);
  private readonly injector = inject(Injector);
  /** Lõi đòi quyền này để tra mã. */
  protected readonly allowed = inject(SessionStore).can('inventory.stock-balance:read');
  private readonly code = viewChild<ElementRef<HTMLInputElement>>('code');
  private readonly choice = viewChild<ElementRef<HTMLElement>>('choice');

  private readonly codes = new Subject<string>();
  protected readonly picked = new Subject<ScanMatch | null>();
  protected readonly asked = signal('');
  protected readonly choices = signal<readonly ScanMatch[]>([]);
  protected readonly answer = signal<ScanAnswer | null>(null);
  private readonly choosing = computed(() => this.choices().length > 0);

  constructor() {
    this.codes
      .pipe(
        concatMap((code) => this.handle(code)),
        takeUntilDestroyed(inject(DestroyRef)),
      )
      .subscribe((answer) => {
        this.answer.set(answer);
        if (!answer.ok) {
          beep();
        }
      });
  }

  protected onEnter(event: Event): void {
    // Ô quét nằm trong form của phiếu: Enter của máy quét không được lưu phiếu.
    event.preventDefault();
    const field = event.target as HTMLInputElement;
    const code = field.value.trim();
    field.value = '';
    if (code !== '' && !this.choosing()) {
      this.codes.next(code);
    }
  }

  protected describe(match: ScanMatch): string {
    const expiry = match.expiryDate === null ? '' : `, HSD ${formatViDate(match.expiryDate)}`;
    return `${match.kind === 'LOT' ? 'Lô: ' : match.kind === 'ITEM' ? 'Mặt hàng: ' : ''}${scanName(match)}${expiry}`;
  }

  private handle(code: string): Observable<ScanAnswer> {
    return this.api.get<OperationData, { 200: ScanMatch[] }>({ url: '/api/scan', query: { code } }).pipe(
      switchMap((matches) => {
        const fitting = matches.filter(this.fits());
        const usable = fitting.length > 0 ? fitting : matches;
        const [only] = usable;
        if (only === undefined) {
          return of(refused(unknown(code)));
        }
        return usable.length === 1 ? this.give(only) : this.choose(code, usable);
      }),
      // Một mã lỗi không được làm chết hàng đợi của các mã sau.
      catchError(() => of(refused(`Chưa tra được mã ${code}. Quét lại.`))),
    );
  }

  private give(match: ScanMatch): Observable<ScanAnswer> {
    const answer = this.take()(match);
    return isObservable(answer) ? answer.pipe(take(1)) : of(answer);
  }

  /** Ô quét khóa trong lúc hỏi: con trỏ ở khung chọn, nên Enter của lần quét kế không tự bấm một lựa chọn. */
  private choose(code: string, matches: readonly ScanMatch[]): Observable<ScanAnswer> {
    beep();
    this.answer.set(null);
    this.asked.set(code);
    this.choices.set(matches);
    afterNextRender(() => this.choice()?.nativeElement.focus(), { injector: this.injector });
    return this.picked.pipe(
      take(1),
      switchMap((match) => {
        this.choices.set([]);
        afterNextRender(() => this.code()?.nativeElement.focus(), { injector: this.injector });
        return match === null ? of(accepted(`Đã bỏ qua mã ${code}.`)) : this.give(match);
      }),
    );
  }
}

const unknown = (code: string): string =>
  ACCENTED.test(code)
    ? `Không có gì khớp “${code}”. Mã có chữ có dấu: tắt bộ gõ tiếng Việt rồi quét lại.`
    : `Không có gì khớp “${code}”.`;
