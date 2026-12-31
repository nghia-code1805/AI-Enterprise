import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { AssetDisposalInvoiceView, AssetDisposalView, DisposalInvoiceType } from '@api/generated';
import { RowCommands } from '@core/state';
import { compare, subtract } from '@shared/decimal/decimal';
import { trimmedLength } from '@shared/forms';
import { askThen } from '@shared/notify/ask-then';
import { Notifier } from '@shared/notify/notifier';
import { MepDocumentLink, MepField, MepMoney, MepProblemNote, MepSelect, MepTextInput } from '@ui';
import { DisposalStore } from './disposal.store';

const TYPES: readonly { value: DisposalInvoiceType; label: string }[] = [
  { value: 'SALES_INVOICE', label: 'Hóa đơn bán tài sản' },
  { value: 'SUPPLIER_INVOICE', label: 'Hóa đơn chi phí thanh lý' },
];
const REFUSED = ['MEP-ACC-DISPOSAL-INVOICE-INVALID', 'MEP-ACC-PERIOD-NOT-OPEN'];

/** Hóa đơn bán và hóa đơn chi phí của lần ghi giảm, cùng lãi lỗ tính từ chúng. Báo cáo tài chính dựa vào các liên kết này. */
@Component({
  selector: 'mep-disposal-invoices',
  imports: [MepDocumentLink, MepField, MepMoney, MepProblemNote, MepSelect, MepTextInput, ReactiveFormsModule],
  providers: [RowCommands],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2>Hóa đơn và lãi lỗ</h2>
    @if (missingSale()) {
      <p class="mep-note" data-testid="missing-invoice">
        Chưa gắn hóa đơn bán. Gắn trước khi khóa kỳ để báo cáo tài chính tính đúng lãi, lỗ của lần nhượng bán này.
      </p>
    }
    @if (disposal().result; as result) {
      <dl class="mep-facts" data-testid="disposal-result">
        <div>
          <dt>Tiền bán, chưa thuế</dt>
          <dd><mep-money [value]="result.income" /></dd>
        </div>
        <div>
          <dt>Giá trị còn lại</dt>
          <dd><mep-money [value]="result.writtenOff" /></dd>
        </div>
        <div>
          <dt>Chi phí thanh lý</dt>
          <dd><mep-money [value]="result.cost" /></dd>
        </div>
        <div>
          <dt>{{ loss() ? 'Lỗ' : 'Lãi' }}</dt>
          <dd><mep-money [value]="loss() ? minus(result.profit) : result.profit" /></dd>
        </div>
      </dl>
    }
    @if (disposal().invoices.length > 0) {
      <ul class="mep-row-list" aria-label="Hóa đơn đã gắn">
        @for (invoice of disposal().invoices; track invoice.linkId) {
          <li>
            <mep-document-link [type]="invoice.docType" [id]="invoice.currentDocId" />
            <mep-money [value]="invoice.amount" />
            @if (invoice.reversed) {
              <span class="mep-form-hint">đã bị đảo, không còn tính</span>
            }
            @if (canAttach()) {
              <button type="button" class="mep-link-button" [disabled]="commands.busy()" (click)="remove(invoice)">
                Gỡ {{ invoice.docNo }}
              </button>
            }
          </li>
        }
      </ul>
    }
    @if (canAttach()) {
      <form class="mep-form-grid" [formGroup]="form" novalidate (ngSubmit)="attach()">
        <mep-field label="Loại hóa đơn" required [control]="form.controls.docType">
          <mep-select formControlName="docType" [options]="types" />
        </mep-field>
        <mep-field
          label="Số chứng từ"
          required
          hint="Số trong hệ thống, dạng HDB-2026-000001 hoặc HDMV-2026-000001. Hóa đơn phải đã ghi sổ."
          [control]="form.controls.docNo"
        >
          <mep-text-input formControlName="docNo" [maxLength]="50" />
        </mep-field>
        <div class="mep-form-wide">
          <button type="submit" class="mep-button mep-button-secondary" [disabled]="commands.busy()">
            Gắn hóa đơn
          </button>
        </div>
      </form>
      <mep-problem-note [error]="commands.error()" />
    }
  `,
})
export class DisposalInvoices {
  readonly disposal = input.required<AssetDisposalView>();
  readonly canAttach = input(false);

  protected readonly commands = inject(RowCommands);
  private readonly store = inject(DisposalStore);
  private readonly notifier = inject(Notifier);
  protected readonly types = TYPES;
  protected readonly minus = (amount: string): string => subtract('0', amount);
  protected readonly form = new FormGroup({
    docType: new FormControl<DisposalInvoiceType>('SALES_INVOICE', { nonNullable: true }),
    docNo: new FormControl<string | null>(null, [Validators.required, trimmedLength(1, 50)]),
  });

  protected readonly loss = computed(() => compare(this.disposal().result?.profit ?? '0', '0') < 0);
  protected readonly missingSale = computed(() => {
    const { kind, invoices } = this.disposal();
    return kind === 'SALE' && !invoices.some(({ docType, reversed }) => docType === 'SALES_INVOICE' && !reversed);
  });

  protected attach(): void {
    this.form.markAllAsTouched();
    const { docType, docNo } = this.form.getRawValue();
    if (this.form.invalid || docNo === null) {
      return;
    }
    const { id } = this.disposal();
    this.commands.add(
      (key) => this.store.attachInvoice(id, { docType, docNo: docNo.trim() }, key),
      () => {
        this.form.reset({ docType });
        this.notifier.info({ title: 'Đã gắn hóa đơn' });
        this.store.reload();
      },
      REFUSED,
    );
  }

  protected remove({ linkId, docNo }: AssetDisposalInvoiceView): void {
    const { id } = this.disposal();
    askThen(
      this.notifier,
      {
        title: `Gỡ hóa đơn ${docNo}?`,
        message: 'Hóa đơn giữ nguyên; lãi, lỗ của lần ghi giảm và báo cáo tài chính tính lại không có hóa đơn này.',
        acceptLabel: 'Gỡ hóa đơn',
        comment: { label: 'Lý do', required: true, minLength: 10 },
      },
      this.disposal,
      () => !this.commands.busy(),
      ({ comment }) =>
        this.commands.add(
          (key) => this.store.detachInvoice(id, linkId, comment ?? '', key),
          () => {
            this.notifier.info({ title: 'Đã gỡ hóa đơn' });
            this.store.reload();
          },
          REFUSED,
        ),
    );
  }
}
