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
import type { ItemByCodeView, ItemView } from '@api/generated';
import { DecimalMark, parsePastedDecimal } from '@shared/decimal/decimal';
import { formatFactor } from '@shared/format';
import { ItemUnitsStore, Lookups } from '@shared/lookups';
import { catchError, debounceTime, map, Observable, of, Subject, switchMap } from 'rxjs';
import { CheckedRow, checkRows, codesOf, findMark, MepPasteColumn, MepPastedLine, readRows } from './pasted-rows';

/** Chờ người dùng dán hoặc sửa xong rồi mới tra mã (milli giây). */
const DEBOUNCE_MS = 300;

/** Mua, bán, nhập, xuất qua kho thì không nhận dịch vụ, như ô tra cứu mặt hàng của các form đó. */
const stockedOnly = ({ itemType }: ItemView): string | null =>
  itemType === 'SERVICE' ? 'Đây là dịch vụ, không có tồn kho.' : null;

/**
 * Nút "Dán từ Excel" của bảng dòng hàng, đặt ngay trên `mep-line-grid`:
 * `<mep-paste-lines [columns]="pasteColumns" [max]="200" (added)="paste($event)" />`.
 *
 * Hai cột đầu của vùng dán là mã hàng và đơn vị tính (trống là đơn vị cơ sở), rồi tới các cột số của `columns`. Dán xong hiện bản xem trước;
 * chỉ dòng dùng được mới thêm vào phiếu, dòng lỗi nằm lại trong ô để sửa. Số có thể đọc hai cách (`1.250`) thì hỏi, không đoán. Component của
 * form phải cấp `ItemUnitsStore`: đơn vị tính tra được ở đây được ghi luôn vào đó.
 */
@Component({
  selector: 'mep-paste-lines',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (!open()) {
      <button #opener type="button" class="mep-link-button" (click)="show()">
        <i class="pi pi-file-import" aria-hidden="true"></i> Dán từ Excel
      </button>
      @if (done(); as text) {
        <span class="mep-paste-done" role="status">{{ text }}</span>
      }
    } @else {
      <section class="mep-paste" aria-label="Dán từ Excel">
        <label for="mep-paste-text">Dán vùng đã chép từ Excel, theo thứ tự cột: {{ order() }}</label>
        <textarea
          #area
          id="mep-paste-text"
          class="mep-input"
          rows="5"
          spellcheck="false"
          aria-describedby="mep-paste-hint"
          [value]="text()"
          (input)="onInput($event)"
        ></textarea>
        <p id="mep-paste-hint" class="mep-form-hint">
          Đơn vị tính để trống thì lấy đơn vị cơ sở. Chỉ đọc {{ columns().length + 2 }} cột đầu, tối đa
          {{ max() }} dòng.
        </p>
        @if (done(); as text) {
          <p role="status">{{ text }}</p>
        }
        @if (tooMany()) {
          <p class="mep-form-error" role="alert">
            Đang dán {{ rows().length }} dòng, nhiều hơn {{ max() }} dòng mà một chứng từ nhận được.
          </p>
        } @else if (rows().length > 0) {
          @if (choices(); as options) {
            <fieldset class="mep-paste-mark">
              <legend>Số “{{ asked() }}” là số nào?</legend>
              @for (option of options; track option.mark) {
                <label>
                  <input
                    type="radio"
                    name="mep-paste-mark"
                    [checked]="chosen() === option.mark"
                    (change)="chosen.set(option.mark)"
                  />
                  {{ option.label }}
                </label>
              }
            </fieldset>
          }
          @if (failed()) {
            <p class="mep-form-error" role="alert">
              Chưa tra được mã hàng.
              <button type="button" class="mep-link-button" (click)="search.next()">Thử lại</button>
            </p>
          } @else if (found() === null) {
            <p role="status">Đang tra mã hàng…</p>
          } @else if (mark() === null) {
            <p role="status">Chọn cách đọc số ở trên để xem trước.</p>
          } @else {
            <p role="status" data-testid="paste-summary">
              {{ good().length }} dòng dùng được{{ bad() === 0 ? '.' : ', ' + bad() + ' dòng cần sửa.' }}
            </p>
            <div class="mep-paste-preview" tabindex="0" role="region" aria-label="Xem trước">
              <table>
                <thead>
                  <tr>
                    <th>Dòng</th>
                    <th>Mã hàng</th>
                    <th>Tên hàng</th>
                    <th>ĐVT</th>
                    @for (column of columns(); track column.field) {
                      <th class="mep-paste-number">{{ column.header }}</th>
                    }
                    <th>Cần sửa</th>
                  </tr>
                </thead>
                <tbody>
                  @for (row of checked(); track row.raw.no) {
                    <tr [class.mep-paste-bad]="row.problem !== null">
                      <td>{{ row.raw.no }}</td>
                      <td>{{ row.raw.code }}</td>
                      <td>{{ row.name ?? '—' }}</td>
                      <td>{{ row.unitName }}</td>
                      @for (column of columns(); track column.field; let at = $index) {
                        <td class="mep-paste-number">{{ shown(row, at) }}</td>
                      }
                      <td>{{ row.problem ?? '' }}</td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          }
        }
        <div class="mep-form-actions">
          <button type="button" class="mep-button" [disabled]="good().length === 0" (click)="add()">
            Thêm {{ good().length }} dòng
          </button>
          <button type="button" class="mep-button mep-button-secondary" (click)="close()">Đóng</button>
        </div>
      </section>
    }
  `,
  styles: `
    :host {
      display: block;
      margin-bottom: 0.5rem;
    }
    .mep-paste {
      display: grid;
      gap: 0.5rem;
      padding: 0.75rem;
      border: 1px solid var(--p-content-border-color, #e2e8f0);
      border-radius: var(--p-content-border-radius, 6px);
    }
    p {
      margin: 0;
    }
    textarea {
      width: 100%;
      font-family: ui-monospace, monospace;
      white-space: pre;
    }
    .mep-paste-done {
      margin-left: 0.75rem;
      color: var(--p-text-muted-color, #64748b);
    }
    .mep-paste-mark {
      display: flex;
      flex-wrap: wrap;
      gap: 0.25rem 1.5rem;
      border: 1px solid var(--p-content-border-color, #e2e8f0);
    }
    .mep-paste-preview {
      max-height: 20rem;
      overflow: auto;
    }
    table {
      width: 100%;
      border-collapse: collapse;
    }
    th,
    td {
      padding: 0.25rem 0.5rem;
      border-bottom: 1px solid var(--p-content-border-color, #e2e8f0);
      text-align: left;
    }
    th {
      white-space: nowrap;
    }
    .mep-paste-number {
      text-align: right;
      font-variant-numeric: tabular-nums;
    }
    .mep-paste-bad td {
      color: var(--p-red-600, #dc2626);
    }
  `,
})
export class MepPasteLines {
  /** Các cột số, theo thứ tự sau mã hàng và đơn vị tính. */
  readonly columns = input.required<readonly MepPasteColumn[]>();
  /** Số dòng tối đa của một chứng từ. */
  readonly max = input(200);
  /** Lý do màn hình không nhận một mặt hàng; `null` là nhận. */
  readonly refuse = input<(item: ItemView) => string | null>(stockedOnly);
  readonly added = output<readonly MepPastedLine[]>();

  private readonly lookups = inject(Lookups);
  private readonly units = inject(ItemUnitsStore);
  private readonly injector = inject(Injector);
  private readonly area = viewChild<ElementRef<HTMLTextAreaElement>>('area');
  private readonly opener = viewChild<ElementRef<HTMLButtonElement>>('opener');

  protected readonly open = signal(false);
  protected readonly text = signal('');
  /** Kết quả của lần thêm gần nhất. */
  protected readonly done = signal<string | null>(null);
  /** Cách đọc số người dùng đã chọn. */
  protected readonly chosen = signal<DecimalMark | null>(null);
  /** Mặt hàng tra được; `null` khi chưa tra xong. */
  protected readonly found = signal<readonly ItemByCodeView[] | null>(null);
  protected readonly failed = signal(false);
  protected readonly search = new Subject<void>();

  protected readonly order = computed(() =>
    ['mã hàng', 'đơn vị tính', ...this.columns().map(({ header }) => header.toLowerCase())].join(', '),
  );
  protected readonly rows = computed(() => readRows(this.text(), this.columns()));
  protected readonly tooMany = computed(() => this.rows().length > this.max());
  private readonly markFound = computed(() => findMark(this.rows()));
  protected readonly asked = computed(() => {
    const found = this.markFound();
    return 'ask' in found ? found.ask : null;
  });
  protected readonly choices = computed(() => {
    const asked = this.asked();
    return asked === null
      ? null
      : ([',', '.'] as const).map((mark) => ({
          mark,
          label: `${formatFactor(parsePastedDecimal(asked, mark) ?? '0')} (dấu ${mark === ',' ? 'phẩy' : 'chấm'} là dấu thập phân)`,
        }));
  });
  protected readonly mark = computed(() => {
    const found = this.markFound();
    return 'mark' in found ? found.mark : this.chosen();
  });
  protected readonly checked = computed<readonly CheckedRow[]>(() => {
    const found = this.found();
    const mark = this.mark();
    return found === null || mark === null || this.tooMany()
      ? []
      : checkRows(this.rows(), found, this.columns(), mark, this.refuse());
  });
  protected readonly good = computed(() => this.checked().flatMap(({ line }) => line ?? []));
  protected readonly bad = computed(() => this.checked().length - this.good().length);

  constructor() {
    this.search
      .pipe(
        debounceTime(DEBOUNCE_MS),
        switchMap(() => this.lookUp()),
        takeUntilDestroyed(inject(DestroyRef)),
      )
      .subscribe((found) => {
        this.failed.set(found === null);
        this.found.set(found);
      });
  }

  protected show(): void {
    this.done.set(null);
    this.open.set(true);
    afterNextRender(() => this.area()?.nativeElement.focus(), { injector: this.injector });
  }

  protected close(): void {
    this.done.set(null);
    this.collapse();
  }

  private collapse(): void {
    this.open.set(false);
    this.setText('');
    afterNextRender(() => this.opener()?.nativeElement.focus(), { injector: this.injector });
  }

  protected onInput(event: Event): void {
    this.done.set(null);
    this.chosen.set(null);
    this.setText((event.target as HTMLTextAreaElement).value);
  }

  /** Thêm các dòng dùng được. Còn dòng lỗi thì để lại đúng chúng trong ô. */
  protected add(): void {
    const lines = this.good();
    const left = this.checked().filter(({ line }) => line === null);
    this.units.learn(this.found() ?? []);
    this.added.emit(lines);
    this.done.set(`Đã thêm ${String(lines.length)} dòng.${left.length === 0 ? '' : ' Sửa các dòng còn lại dưới đây.'}`);
    if (left.length === 0) {
      this.collapse();
      return;
    }
    // Giữ cách đọc số đã chọn: các dòng còn lại vẫn từ bảng tính đó.
    this.chosen.set(this.mark());
    this.text.set(left.map(({ raw }) => raw.text).join('\n'));
  }

  protected shown({ raw, numbers }: CheckedRow, at: number): string {
    const value = numbers[at] ?? null;
    return value === null ? (raw.numbers[at] ?? '') : formatFactor(value);
  }

  private setText(text: string): void {
    this.text.set(text);
    this.failed.set(false);
    this.found.set(null);
    this.search.next();
  }

  private lookUp(): Observable<readonly ItemByCodeView[] | null> {
    const codes = this.tooMany() ? [] : codesOf(this.rows());
    this.failed.set(false);
    return codes.length === 0
      ? of([])
      : this.lookups.itemsByCodes(codes).pipe(
          map((found): readonly ItemByCodeView[] | null => found),
          catchError(() => of(null)),
        );
  }
}
