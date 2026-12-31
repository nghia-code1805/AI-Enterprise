import { ChangeDetectionStrategy, Component, computed, effect, inject } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { RouterLink } from '@angular/router';
import type { BankStatementRequestView } from '@api/generated';
import { showFormErrors } from '@core/forms';
import { SessionStore } from '@core/session';
import { allRows, RowCommands } from '@core/state';
import { dayBefore, monthStart, vietnamToday } from '@shared/dates';
import { Notifier } from '@shared/notify/notifier';
import { MepDate, MepDateInput, MepField, MepPageHeader, MepProblemNote, MepSelect, MepTag } from '@ui';
import { CashAccounts } from '../common/cash-accounts';
import { FETCH_STATUS } from '../common/names';
import { BankStatements } from './bank-statement.store';

/** Lấy sao kê thẳng từ ngân hàng: gửi yêu cầu, ngân hàng trả lời sau, xong thì sao kê hiện ở danh sách. */
@Component({
  selector: 'mep-statement-requests-page',
  imports: [
    MepDate,
    MepDateInput,
    MepField,
    MepPageHeader,
    MepProblemNote,
    MepSelect,
    MepTag,
    ReactiveFormsModule,
    RouterLink,
  ],
  providers: [CashAccounts, RowCommands],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Lấy sao kê từ ngân hàng" backLink="/finance/bank-statements" backLabel="Sao kê ngân hàng" />
    @if (canCreate()) {
      <form [formGroup]="form" novalidate (ngSubmit)="send()">
        <div class="mep-form-grid">
          <mep-field
            label="Tài khoản ngân hàng"
            required
            [control]="form.controls.cashAccountId"
            hint="Quỹ phải khai số tài khoản"
          >
            <mep-select [formControl]="form.controls.cashAccountId" [options]="banks()" />
          </mep-field>
          <mep-field label="Từ ngày" required [control]="form.controls.periodFrom">
            <mep-date-input [formControl]="form.controls.periodFrom" />
          </mep-field>
          <mep-field
            label="Đến ngày"
            required
            [control]="form.controls.periodTo"
            hint="Tới hết hôm qua, mỗi lần tối đa 31 ngày"
          >
            <mep-date-input [formControl]="form.controls.periodTo" />
          </mep-field>
        </div>
        <mep-problem-note [error]="commands.error()" [shownFields]="shownFields" />
        <div class="mep-form-actions">
          <button type="submit" class="mep-button" [disabled]="commands.busy()">Lấy sao kê</button>
        </div>
      </form>
    }
    <h2>Các lần lấy</h2>
    @if (requests.error(); as error) {
      <p class="mep-note" role="alert">
        Chưa tải được danh sách. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="requests.load()">Thử lại</button>
      </p>
    }
    <ul class="mep-row-list" aria-label="Các lần lấy sao kê">
      @for (request of requests.items(); track request.id) {
        <li>
          <span>
            {{ accounts.nameOf(request.cashAccountId) }}, <mep-date [value]="request.periodFrom" /> –
            <mep-date [value]="request.periodTo" />
          </span>
          <mep-tag [label]="statuses[request.status].label" [tone]="statuses[request.status].tone" />
          @if (request.statementId !== null) {
            <a [routerLink]="'/finance/bank-statements/' + request.statementId">Mở sao kê</a>
          } @else if (request.status === 'DONE') {
            <span class="mep-form-hint">Không có giao dịch nào trong khoảng ngày này.</span>
          }
          @if (request.error !== null) {
            <span class="mep-form-hint">{{ request.error }}</span>
          }
        </li>
      } @empty {
        @if (!requests.loading() && requests.error() === null) {
          <li>Chưa lấy sao kê lần nào.</li>
        }
      }
    </ul>
  `,
})
export class StatementRequestsPage {
  protected readonly accounts = inject(CashAccounts);
  protected readonly commands = inject(RowCommands);
  private readonly api = inject(BankStatements);
  /** Mới nhất trước; mỗi tháng chỉ có vài lần nên tải hết. */
  protected readonly requests = allRows<BankStatementRequestView>({
    topic: 'fin.bank_statement_request',
    load: (page) => this.api.requests(page),
  });
  private readonly notifier = inject(Notifier);
  private readonly session = inject(SessionStore);

  protected readonly statuses = FETCH_STATUS;
  protected readonly banks = computed(() => this.accounts.options('BANK'));
  protected readonly canCreate = computed(() => this.session.can('finance.bank-statement:create'));
  protected readonly shownFields = ['cashAccountId', 'periodFrom', 'periodTo'];
  protected readonly form = new FormGroup({
    cashAccountId: new FormControl<string | null>(null, Validators.required),
    periodFrom: new FormControl<string | null>(null, Validators.required),
    periodTo: new FormControl<string | null>(null, Validators.required),
  });

  constructor() {
    const yesterday = dayBefore(vietnamToday());
    this.form.patchValue({ periodFrom: monthStart(yesterday), periodTo: yesterday });
    this.requests.load();
    effect(() => {
      const error = this.commands.error();
      if (error !== null) {
        showFormErrors(this.form, error, {});
      }
    });
  }

  protected send(): void {
    this.form.markAllAsTouched();
    const { cashAccountId, periodFrom, periodTo } = this.form.getRawValue();
    if (cashAccountId === null || periodFrom === null || periodTo === null) {
      return;
    }
    this.commands.add(
      (key) => this.api.fetchFromBank({ cashAccountId, periodFrom, periodTo }, key),
      () => {
        this.notifier.info({ title: 'Đã gửi yêu cầu', detail: 'Ngân hàng trả lời xong thì sao kê hiện ở đây.' });
        this.requests.load();
      },
      ['MEP-API-VALIDATION', 'MEP-FIN-REFERENCE-INVALID'],
    );
  }
}
