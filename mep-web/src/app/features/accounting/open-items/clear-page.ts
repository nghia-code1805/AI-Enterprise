import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { FormControl, FormsModule, ReactiveFormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { ApiClient } from '@api/api-client';
import type { OpenItemView, PageResultOpenItemView, PartnerType } from '@api/generated';
import { isUuid } from '@core/documents';
import { relatedData, RowCommands } from '@core/state';
import { compare, subtract } from '@shared/decimal/decimal';
import { formatVnd } from '@shared/format';
import { textOrNull, trimmedLength } from '@shared/forms';
import { optionsOf } from '@shared/records';
import { Notifier } from '@shared/notify/notifier';
import { MepField, MepPageHeader, MepProblemNote, MepSelect, MepTextInput } from '@ui';
import { PARTNER_NAME } from '../common/names';
import { choicePair, openItemsOf } from '../common/open-item-choice';
import { OpenItemTable } from '../common/open-item-table';
import { isPartnerType, OpenItems } from './open-item.store';
import { PartnerFilter } from './partner-filter';

/** Lõi nhận tối đa chừng này khoản trong một lần khớp. */
const MAX_ITEMS = 100;

/** Khớp tay: tích các khoản bên Nợ và bên Có của cùng một đối tác, hai bên phải bằng nhau. */
@Component({
  selector: 'mep-clear-page',
  imports: [
    FormsModule,
    MepField,
    MepPageHeader,
    MepProblemNote,
    MepSelect,
    MepTextInput,
    OpenItemTable,
    PartnerFilter,
    ReactiveFormsModule,
  ],
  providers: [RowCommands],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Khớp công nợ" backLink="/accounting/open-items" backLabel="Công nợ">
      <p>
        Dùng khi phiếu thu, phiếu chi chưa nêu đích danh hóa đơn, hoặc tiền trả trước nay có hóa đơn. Khớp không ghi sổ
        gì, chỉ nối khoản này với khoản kia.
      </p>
      <mep-problem-note [error]="commands.error()" />
    </mep-page-header>
    <div class="mep-clear-filter" role="search" aria-label="Đối tác">
      <mep-select ariaLabel="Công nợ của" [options]="types" [ngModel]="type()" (ngModelChange)="go($event, null)" />
      <mep-partner-filter [partnerType]="type()" [partnerId]="partner()" (chosen)="go(type(), $event)" />
      @if (accounts().length > 1) {
        <mep-select
          ariaLabel="Tài khoản"
          [options]="accountOptions()"
          [ngModel]="account()"
          (ngModelChange)="chosenAccount.set($event)"
        />
      }
    </div>
    @if (partner() === null) {
      <p class="mep-form-hint">Chọn đối tác để thấy các khoản còn mở.</p>
    } @else if (loaded.failed()) {
      <p class="mep-note" role="alert">
        Chưa tải được các khoản còn mở.
        <button type="button" class="mep-link-button" (click)="loaded.reload()">Thử lại</button>
      </p>
    } @else if (loaded.data() === null) {
      <p role="status">Đang tải…</p>
    } @else {
      @if (cut()) {
        <p class="mep-note">Chỉ hiện 200 khoản cũ nhất. Khớp xong các khoản này thì thấy các khoản còn lại.</p>
      }
      <div class="mep-clear-sides">
        <mep-open-item-table
          [heading]="type() === 'CUSTOMER' ? 'Bên Nợ: khách còn phải trả' : 'Bên Nợ: đã trả trước, được giảm'"
          emptyText="Không có khoản nào bên Nợ."
          [choice]="debit"
        />
        <mep-open-item-table
          [heading]="type() === 'CUSTOMER' ? 'Bên Có: khách đã trả, được giảm' : 'Bên Có: còn phải trả'"
          emptyText="Không có khoản nào bên Có."
          [choice]="credit"
        />
      </div>
      <mep-field label="Ghi chú" [control]="note">
        <mep-text-input [formControl]="note" [maxLength]="500" />
      </mep-field>
      @if (problem(); as text) {
        <p class="mep-form-hint" role="status" data-testid="clear-problem">{{ text }}</p>
      }
      <div class="mep-form-actions">
        <button type="button" class="mep-button" [disabled]="commands.busy() || problem() !== null" (click)="submit()">
          {{ commands.busy() ? 'Đang khớp…' : 'Khớp' }}
        </button>
      </div>
    }
  `,
  styles: `
    .mep-clear-filter {
      display: flex;
      flex-wrap: wrap;
      gap: 0.5rem 0.75rem;
      margin-bottom: 0.75rem;
    }
    .mep-clear-sides {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(min(100%, 38rem), 1fr));
      align-items: start;
      gap: 1.5rem;
    }
  `,
})
export class ClearPage {
  /** Từ `?partnerType=`, `?partnerId=`. */
  readonly partnerType = input<string>();
  readonly partnerId = input<string>();

  protected readonly commands = inject(RowCommands);
  private readonly client = inject(ApiClient);
  private readonly api = inject(OpenItems);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);

  protected readonly types = optionsOf(PARTNER_NAME);
  protected readonly type = computed<PartnerType>(() => {
    const type = this.partnerType();
    return isPartnerType(type) ? type : 'CUSTOMER';
  });
  protected readonly partner = computed(() => {
    const id = this.partnerId();
    return isUuid(id) ? id : null;
  });

  private readonly pair = choicePair();
  protected readonly debit = this.pair[0];
  protected readonly credit = this.pair[1];
  protected readonly note = new FormControl<string | null>(null, trimmedLength(0, 500));

  // Không nghe change feed: danh sách tải lại sẽ bỏ những khoản đang tích. Lõi kiểm lại số còn mở lúc khớp.
  protected readonly loaded = relatedData<{ id: string; type: PartnerType }, PageResultOpenItemView | null>(
    computed(() => {
      const id = this.partner();
      return id === null ? null : { id, type: this.type() };
    }),
    [],
    null,
    ({ id, type }) => openItemsOf(this.client, type, id),
  );
  private readonly items = computed<readonly OpenItemView[]>(() => this.loaded.data()?.items ?? []);
  protected readonly cut = computed(() => (this.loaded.data()?.totalItems ?? 0) > this.items().length);

  /** Chỉ khớp được các khoản cùng tài khoản. */
  protected readonly accounts = computed(() => [...new Set(this.items().map(({ accountCode }) => accountCode))].sort());
  protected readonly accountOptions = computed(() =>
    this.accounts().map((code) => ({ value: code, label: `Tài khoản ${code}` })),
  );
  protected readonly chosenAccount = signal<string | null>(null);
  protected readonly account = computed(() => {
    const accounts = this.accounts();
    const chosen = this.chosenAccount();
    return chosen !== null && accounts.includes(chosen) ? chosen : (accounts[0] ?? null);
  });

  protected readonly problem = computed(() => {
    const debit = this.debit.picked();
    const credit = this.credit.picked();
    if (compare(debit, '0') === 0 && compare(credit, '0') === 0) {
      return 'Tích ít nhất một khoản ở mỗi bên.';
    }
    const order = compare(debit, credit);
    return order === 0
      ? null
      : order > 0
        ? `Bên Nợ nhiều hơn ${formatVnd(subtract(debit, credit))} đồng: hai bên phải bằng nhau.`
        : `Bên Có nhiều hơn ${formatVnd(subtract(credit, debit))} đồng: hai bên phải bằng nhau.`;
  });

  constructor() {
    effect(() => {
      const items = this.items();
      const account = this.account();
      untracked(() => {
        const own = items.filter(({ accountCode }) => accountCode === account);
        this.debit.show(own.filter(({ side }) => side === 'DEBIT'));
        this.credit.show(own.filter(({ side }) => side === 'CREDIT'));
      });
    });
  }

  protected go(partnerType: PartnerType, partnerId: string | null): void {
    if (partnerId !== this.partner() || partnerType !== this.type()) {
      void this.router.navigate([], { queryParams: { partnerType, partnerId }, replaceUrl: true });
    }
  }

  protected submit(): void {
    if (this.debit.array.invalid || this.credit.array.invalid || this.note.invalid) {
      this.debit.array.markAllAsTouched();
      this.credit.array.markAllAsTouched();
      return;
    }
    const debits = this.debit.toRequest();
    const items = [...debits, ...this.credit.toRequest(debits.length)];
    if (items.length > MAX_ITEMS) {
      this.notifier.error({
        title: `Mỗi lần khớp tối đa ${String(MAX_ITEMS)} khoản`,
        detail: 'Hãy khớp làm nhiều lần.',
      });
      return;
    }
    this.commands.add(
      (key) => this.api.clear({ items, note: textOrNull(this.note.value) }, key),
      ({ clearing }) => {
        this.notifier.info({ title: 'Đã khớp công nợ', detail: `${formatVnd(clearing.amount)} đồng` });
        this.note.reset();
        this.loaded.reload();
      },
    );
  }
}
