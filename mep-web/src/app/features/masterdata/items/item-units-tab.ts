import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  inject,
  Injector,
  input,
  signal,
  untracked,
} from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { ItemView, UomConversionView } from '@api/generated';
import { focusFirstError, showFormErrors, UnsavedChanges } from '@core/forms';
import { SessionStore } from '@core/session';
import { compare } from '@shared/decimal/decimal';
import { formatFactor } from '@shared/format';
import { decimalRange } from '@shared/forms';
import { Lookups } from '@shared/lookups/lookups';
import { Notifier } from '@shared/notify/notifier';
import { MepDecimalInput, MepField, MepLookup, MepRef, MepTag } from '@ui';
import { MASTER_STATUS } from '../common/master-status';
import { RowCommands } from '../common/row-commands';
import { ItemConversions } from './item-rows';

/**
 * Thẻ "Đơn vị quy đổi": mỗi dòng đọc thành câu "1 Thùng = 24 Cái". Hệ số không sửa được ở lõi, vì chứng từ cũ đã tính theo nó; nên "Đổi
 * hệ số" là ngừng dòng cũ rồi thêm dòng mới (ADR 0028), màn hình làm hai bước đó và nói rõ.
 */
@Component({
  selector: 'mep-item-units-tab',
  imports: [ReactiveFormsModule, MepDecimalInput, MepField, MepLookup, MepRef, MepTag],
  providers: [ItemConversions, RowCommands],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (conversions.rows.error(); as error) {
      <p role="alert">
        Không tải được đơn vị quy đổi. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="conversions.rows.load()">Thử lại</button>
      </p>
    }
    <ul class="mep-row-list" aria-label="Đơn vị quy đổi">
      @for (row of conversions.rows.items(); track row.id) {
        <li>
          <span [class.mep-muted]="row.status === 'INACTIVE'">
            1 <mep-ref kind="UOM" show="name" [id]="row.uomId" /> = {{ factorOf(row) }}
            <mep-ref kind="UOM" show="name" [id]="item().baseUomId" />
          </span>
          <mep-tag [label]="statuses[row.status].label" [tone]="statuses[row.status].tone" />
          @if (canUpdate()) {
            @if (row.status === 'ACTIVE') {
              @if (canCreate()) {
                <button type="button" class="mep-link-button" [disabled]="!free()" (click)="startChange(row)">
                  Đổi hệ số
                </button>
              }
              <button type="button" class="mep-link-button" [disabled]="!free()" (click)="stop(row)">Ngừng dùng</button>
            } @else {
              <button type="button" class="mep-link-button" [disabled]="!free()" (click)="resume(row)">Dùng lại</button>
            }
          }
        </li>
      } @empty {
        @if (!conversions.rows.loading() && conversions.rows.error() === null) {
          <li>Chưa có đơn vị quy đổi nào. Mặt hàng chỉ mua, bán, xuất, nhập theo đơn vị cơ sở.</li>
        }
      }
    </ul>
    @if (mode(); as mode) {
      <h2>{{ mode === 'new' ? 'Thêm đơn vị quy đổi' : 'Đổi hệ số' }}</h2>
      @if (mode === 'new') {
        @if (stoppedOld() && commands.error() !== null) {
          <p class="mep-note" role="alert">Dòng cũ đã ngừng dùng nhưng hệ số mới chưa lưu được. Hãy sửa rồi lưu lại.</p>
        }
      } @else {
        <p class="mep-note">
          Lưu thì dòng cũ ngừng dùng và một dòng mới được thêm với hệ số mới. Chứng từ đã lập giữ số đã quy đổi trước
          đó.
        </p>
      }
      <form [formGroup]="form" novalidate (ngSubmit)="submit()">
        <div class="mep-form-grid">
          @if (mode === 'new') {
            <mep-field label="Đơn vị tính" required [control]="form.controls.uomId">
              <mep-lookup
                formControlName="uomId"
                placeholder="Gõ mã hoặc tên đơn vị tính"
                [minLength]="1"
                [search]="lookups.uoms"
                [resolve]="resolveUom"
              />
            </mep-field>
          }
          <mep-field
            label="Hệ số"
            required
            [control]="form.controls.factor"
            hint="Một đơn vị này bằng bao nhiêu đơn vị cơ sở."
          >
            <mep-decimal-input formControlName="factor" kind="factor" />
          </mep-field>
        </div>
        @if (sentence(); as units) {
          <p>
            1 <mep-ref kind="UOM" show="name" [id]="units.uomId" /> = {{ units.factor }}
            <mep-ref kind="UOM" show="name" [id]="item().baseUomId" />
          </p>
        }
        <div class="mep-form-actions">
          <button type="submit" class="mep-button" [disabled]="commands.busy()">
            {{ commands.busy() ? 'Đang lưu…' : 'Lưu' }}
          </button>
          <button
            type="button"
            class="mep-button mep-button-secondary"
            [disabled]="commands.busy()"
            (click)="discard()"
          >
            Hủy bỏ
          </button>
        </div>
      </form>
    } @else if (canCreate() && item().status === 'ACTIVE') {
      <button type="button" class="mep-button" [disabled]="commands.busy()" (click)="startNew()">
        Thêm đơn vị quy đổi
      </button>
    }
  `,
})
export class ItemUnitsTab {
  readonly item = input.required<ItemView>();

  protected readonly conversions = inject(ItemConversions);
  protected readonly commands = inject(RowCommands);
  protected readonly lookups = inject(Lookups);
  protected readonly resolveUom = this.lookups.resolve('UOM');
  private readonly session = inject(SessionStore);
  private readonly notifier = inject(Notifier);
  private readonly unsaved = inject(UnsavedChanges);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly injector = inject(Injector);

  protected readonly statuses = MASTER_STATUS;
  protected readonly factorOf = (row: UomConversionView): string => formatFactor(row.factor);
  protected readonly canCreate = computed(() => this.session.can('masterdata.uom-conversion:create'));
  protected readonly canUpdate = computed(() => this.session.can('masterdata.uom-conversion:update'));

  /** `null`: form đóng; `new`: thêm; còn lại là dòng đang đổi hệ số. */
  protected readonly mode = signal<'new' | UomConversionView | null>(null);
  /** Đổi hệ số mới xong nửa đầu: dòng cũ đã ngừng, dòng mới chưa có. */
  protected readonly stoppedOld = signal(false);
  protected readonly free = computed(() => this.mode() === null && !this.commands.busy());

  protected readonly form = new FormGroup({
    uomId: new FormControl<string | null>(null, Validators.required),
    factor: new FormControl<string | null>(null, [
      Validators.required,
      decimalRange('0.000001', '9999999999999.999999'),
    ]),
  });
  private readonly typed = signal<{ uomId: string | null; factor: string | null }>({ uomId: null, factor: null });
  protected readonly sentence = computed(() => {
    const { uomId, factor } = this.typed();
    return uomId === null || factor === null ? null : { uomId, factor: formatFactor(factor) };
  });

  constructor() {
    this.unsaved.track(() => this.mode() !== null && this.form.dirty, inject(DestroyRef));
    const changes = this.form.valueChanges.subscribe(() => this.typed.set(this.form.getRawValue()));
    inject(DestroyRef).onDestroy(() => changes.unsubscribe());
    const itemId = computed(() => this.item().id);
    effect(() => {
      this.conversions.itemId = itemId();
      untracked(() => this.conversions.rows.load());
    });
    effect(() => {
      const error = this.commands.error();
      if (error !== null && untracked(this.mode) !== null) {
        showFormErrors(this.form, error, {
          'MEP-MD-CODE-TAKEN': 'uomId',
          'MEP-MD-CONVERSION-INVALID': 'factor',
          'MEP-MD-REFERENCE-INACTIVE': 'uomId',
        });
        focusFirstError(this.host, this.injector);
      }
    });
  }

  protected startNew(): void {
    this.open('new', { uomId: null, factor: null });
  }

  protected startChange(row: UomConversionView): void {
    this.open(row, { uomId: row.uomId, factor: row.factor });
  }

  protected submit(): void {
    const mode = this.mode();
    const { uomId, factor } = this.form.getRawValue();
    this.form.markAllAsTouched();
    if (this.commands.busy() || mode === null) {
      return;
    }
    if (mode !== 'new' && factor !== null && compare(factor, mode.factor) === 0) {
      this.form.controls.factor.setErrors({ server: 'Hệ số chưa đổi.' });
    }
    if (this.form.invalid || uomId === null || factor === null) {
      focusFirstError(this.host, this.injector);
      return;
    }
    if (mode === 'new') {
      this.add(uomId, factor);
      return;
    }
    this.commands.change(
      () => this.conversions.setStatus(mode.id, 'INACTIVE'),
      () => {
        this.mode.set('new');
        this.stoppedOld.set(true);
        this.conversions.rows.load();
        this.add(uomId, factor);
      },
    );
  }

  protected stop(row: UomConversionView): void {
    this.notifier
      .ask({
        title: 'Ngừng dùng đơn vị quy đổi?',
        message: 'Chứng từ mới không chọn được đơn vị này cho mặt hàng nữa. Chứng từ đã có giữ nguyên.',
        acceptLabel: 'Ngừng dùng',
      })
      .subscribe((answer) => {
        if (answer !== null && this.free()) {
          this.setStatus(row, 'INACTIVE');
        }
      });
  }

  protected resume(row: UomConversionView): void {
    this.setStatus(row, 'ACTIVE');
  }

  protected async discard(): Promise<void> {
    if (await this.unsaved.confirmDiscard()) {
      this.close();
    }
  }

  private add(uomId: string, factor: string): void {
    this.commands.add(
      (key) => this.conversions.add(uomId, factor, key),
      () => {
        this.close();
        this.notifier.info({ title: 'Đã lưu đơn vị quy đổi' });
        this.conversions.rows.load();
      },
    );
  }

  private setStatus(row: UomConversionView, status: UomConversionView['status']): void {
    this.commands.change(
      () => this.conversions.setStatus(row.id, status),
      () => {
        this.notifier.info({ title: status === 'ACTIVE' ? 'Đã dùng lại' : 'Đã ngừng dùng' });
        this.conversions.rows.load();
      },
    );
  }

  private open(mode: 'new' | UomConversionView, value: { uomId: string | null; factor: string | null }): void {
    this.commands.error.set(null);
    this.stoppedOld.set(false);
    this.form.reset(value);
    this.mode.set(mode);
  }

  private close(): void {
    this.form.reset();
    this.stoppedOld.set(false);
    this.mode.set(null);
  }
}
