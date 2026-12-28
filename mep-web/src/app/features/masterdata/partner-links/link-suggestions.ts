import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  effect,
  ElementRef,
  inject,
  Injector,
  output,
  signal,
} from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { CustomerSupplierLinkSuggestionView } from '@api/generated';
import { focusFirstError, showFormErrors, UnsavedChanges } from '@core/forms';
import { vietnamToday } from '@shared/dates';
import { textOrNull, trimmedLength } from '@shared/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepDateInput, MepField, MepTextInput } from '@ui';
import { RowCommands } from '../common/row-commands';
import { LinkSuggestionStore, PartnerLinkRequests } from './partner-link.store';

/**
 * Các cặp khách hàng – nhà cung cấp cùng mã số thuế mà chưa liên kết, và form đề nghị cho cặp đang chọn. Không có chỗ chọn tay hai bên:
 * lõi chỉ nhận cặp cùng mã số thuế và danh sách này đã đủ mọi cặp như vậy (TK-237).
 */
@Component({
  selector: 'mep-link-suggestions',
  imports: [ReactiveFormsModule, MepDateInput, MepField, MepTextInput],
  providers: [LinkSuggestionStore, RowCommands],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2>Cặp cùng mã số thuế, chưa liên kết</h2>
    @if (store.error(); as error) {
      <p role="alert">
        Không tải được danh sách gợi ý. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="store.reload()">Thử lại</button>
      </p>
    }
    <ul class="mep-row-list" aria-label="Cặp được gợi ý">
      @for (pair of store.items(); track pair.customerId + pair.supplierId) {
        <li>
          <span>
            MST {{ pair.taxCode }}<br />
            Khách hàng <strong>{{ pair.customerCode }}</strong> · {{ pair.customerName }}<br />
            Nhà cung cấp <strong>{{ pair.supplierCode }}</strong> · {{ pair.supplierName }}
          </span>
          <button
            type="button"
            class="mep-link-button"
            [attr.aria-label]="'Đề nghị liên kết ' + pair.customerCode + ' với ' + pair.supplierCode"
            [disabled]="chosen() !== null"
            (click)="choose(pair)"
          >
            Đề nghị liên kết
          </button>
        </li>
      } @empty {
        @if (store.loading()) {
          <li role="status">Đang tải…</li>
        } @else if (store.error() === null) {
          <li>Không còn cặp nào. Cặp mới tự hiện ở đây khi khách hàng và nhà cung cấp đã duyệt có cùng mã số thuế.</li>
        }
      }
    </ul>
    @if (store.totalItems() > store.items().length) {
      <p>
        Đang hiện {{ store.items().length }} trên {{ store.totalItems() }} cặp. Đề nghị bớt thì cặp tiếp theo hiện ra.
      </p>
    }
    @if (chosen(); as pair) {
      <h3>Đề nghị liên kết {{ pair.customerCode }} với {{ pair.supplierCode }}</h3>
      <form [formGroup]="form" novalidate (ngSubmit)="submit()">
        <div class="mep-form-grid">
          <mep-field
            label="Bù trừ được từ ngày"
            required
            [control]="form.controls.effectiveFrom"
            hint="Chứng từ bù trừ trước ngày này không lập được."
          >
            <mep-date-input formControlName="effectiveFrom" />
          </mep-field>
          <mep-field
            class="mep-form-wide"
            label="Ghi chú"
            [control]="form.controls.note"
            hint="Ví dụ số biên bản thỏa thuận bù trừ."
          >
            <mep-text-input formControlName="note" [maxLength]="500" [rows]="2" />
          </mep-field>
        </div>
        <div class="mep-form-actions">
          <button type="submit" class="mep-button" [disabled]="commands.busy()">
            {{ commands.busy() ? 'Đang gửi…' : 'Gửi đề nghị' }}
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
    }
  `,
})
export class LinkSuggestions {
  /** Vừa gửi một đề nghị: danh sách liên kết bên dưới cần tải lại. */
  readonly proposed = output();

  protected readonly store = inject(LinkSuggestionStore);
  protected readonly commands = inject(RowCommands);
  private readonly requests = inject(PartnerLinkRequests);
  private readonly unsaved = inject(UnsavedChanges);
  private readonly notifier = inject(Notifier);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly injector = inject(Injector);

  protected readonly chosen = signal<CustomerSupplierLinkSuggestionView | null>(null);
  protected readonly form = new FormGroup({
    effectiveFrom: new FormControl<string | null>(null, Validators.required),
    note: new FormControl<string | null>(null, trimmedLength(0, 500)),
  });

  constructor() {
    this.unsaved.track(() => this.form.dirty, inject(DestroyRef));
    this.store.load();
    effect(() => {
      const error = this.commands.error();
      if (error !== null) {
        showFormErrors(this.form, error, {});
        focusFirstError(this.host, this.injector);
      }
    });
  }

  protected choose(pair: CustomerSupplierLinkSuggestionView): void {
    this.form.reset({ effectiveFrom: vietnamToday(), note: null });
    this.chosen.set(pair);
  }

  protected submit(): void {
    this.form.markAllAsTouched();
    const { effectiveFrom, note } = this.form.getRawValue();
    const pair = this.chosen();
    if (this.commands.busy() || pair === null) {
      return;
    }
    if (this.form.invalid || effectiveFrom === null) {
      focusFirstError(this.host, this.injector);
      return;
    }
    const { customerId, supplierId } = pair;
    this.commands.add(
      (key) => this.requests.propose({ customerId, supplierId, effectiveFrom, note: textOrNull(note) }, key),
      () => {
        this.close();
        this.notifier.info({ title: 'Đã gửi đề nghị liên kết', detail: 'Bù trừ được khi một người khác duyệt.' });
        this.store.reload();
        this.proposed.emit();
      },
    );
  }

  protected async discard(): Promise<void> {
    if (await this.unsaved.confirmDiscard()) {
      this.close();
    }
  }

  private close(): void {
    this.form.reset();
    this.chosen.set(null);
  }
}
