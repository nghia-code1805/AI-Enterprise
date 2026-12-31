import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { CashAccountCreateRequest, CashAccountUpdateRequest, CashAccountView, CashKind } from '@api/generated';
import { UnsavedChanges } from '@core/forms';
import { MasterRecordMeta, MasterRecordPage } from '@core/records';
import { textOrNull, trimmedLength } from '@shared/forms';
import { Lookups } from '@shared/lookups';
import { CODE_HINT, CODE_PATTERN, optionsOf } from '@shared/records';
import { MepField, MepLookup, MepRecordFrame, MepRef, MepSelect, MepTab, MepTabs, MepTextInput } from '@ui';
import { CASH_KIND } from '../common/names';
import { CashAccountStore } from './cash-account.store';
import { CashLedger } from './cash-ledger';
import { StatementLayoutTab } from './statement-layout-tab';
import { TransferLayoutTab } from './transfer-layout-tab';

const LEDGER: Readonly<Record<CashKind, string>> = { CASH: '111', BANK: '112' };

/** Lập mới và chi tiết một quỹ: thông tin, sổ quỹ, và hai mẫu tệp của tài khoản ngân hàng. */
@Component({
  selector: 'mep-cash-account-page',
  imports: [
    ReactiveFormsModule,
    CashLedger,
    MepField,
    MepLookup,
    MepRecordFrame,
    MepRef,
    MepSelect,
    MepTabs,
    MepTextInput,
    StatementLayoutTab,
    TransferLayoutTab,
  ],
  providers: [CashAccountStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-record-frame [page]="this" [editable]="active() === 'info'">
      @if (!creating()) {
        <mep-tabs nav label="Quỹ" [tabs]="tabs()" [active]="active()" (activeChange)="openTab($event)" />
      }
      @if (formOpen()) {
        <div fields class="mep-form-grid">
          @if (creating()) {
            <mep-field label="Loại" required [control]="form.controls.kind" hint="Không đổi được sau khi lưu.">
              <mep-select [formControl]="form.controls.kind" [options]="kinds" />
            </mep-field>
            <mep-field label="Mã quỹ" required [control]="form.controls.code" [hint]="codeHint">
              <mep-text-input [formControl]="form.controls.code" [maxLength]="30" />
            </mep-field>
            <mep-field
              label="Tài khoản sổ cái"
              required
              [control]="form.controls.ledgerAccountCode"
              hint="Mỗi quỹ nên có một tài khoản chi tiết riêng để thấy đúng số dư. Không đổi được sau khi lưu."
            >
              <mep-lookup
                [formControl]="form.controls.ledgerAccountCode"
                placeholder="Gõ số hiệu hoặc tên"
                [minLength]="1"
                [search]="ledgerAccounts()"
                [resolve]="lookups.resolveAccount"
              />
            </mep-field>
            <mep-field
              label="Đơn vị giữ quỹ"
              required
              [control]="form.controls.orgUnitId"
              hint="Phiếu thu, phiếu chi của quỹ ghi cho đơn vị này. Không đổi được sau khi lưu."
            >
              <mep-lookup
                [formControl]="form.controls.orgUnitId"
                placeholder="Gõ mã hoặc tên đơn vị"
                [search]="lookups.orgUnits"
                [resolve]="resolveOrgUnit"
              />
            </mep-field>
          }
          <mep-field label="Tên" required [control]="form.controls.name">
            <mep-text-input [formControl]="form.controls.name" [maxLength]="200" />
          </mep-field>
          @if (bank()) {
            <mep-field label="Ngân hàng" [control]="form.controls.bankName">
              <mep-text-input [formControl]="form.controls.bankName" [maxLength]="200" />
            </mep-field>
            <mep-field label="Số tài khoản" [control]="form.controls.bankAccountNo">
              <mep-text-input [formControl]="form.controls.bankAccountNo" [maxLength]="50" />
            </mep-field>
          }
        </div>
      }
      @if (store.doc(); as account) {
        @switch (active()) {
          @case ('ledger') {
            <mep-cash-ledger [accountId]="account.id" />
          }
          @case ('statement') {
            <mep-statement-layout-tab [accountId]="account.id" [canUpdate]="canUpdate()" />
          }
          @case ('transfer') {
            <mep-transfer-layout-tab [accountId]="account.id" [canUpdate]="canUpdate()" />
          }
          @default {
            <dl class="mep-facts">
              <div>
                <dt>Loại</dt>
                <dd>{{ kindNames[account.kind] }}</dd>
              </div>
              <div>
                <dt>Đơn vị giữ quỹ</dt>
                <dd><mep-ref kind="ORG_UNIT" [id]="account.orgUnitId" /></dd>
              </div>
              <div>
                <dt>Tài khoản sổ cái</dt>
                <dd>{{ account.ledgerAccountCode }}</dd>
              </div>
              @if (account.kind === 'BANK') {
                <div>
                  <dt>Ngân hàng</dt>
                  <dd>{{ account.bankName ?? 'Chưa khai' }}</dd>
                </div>
                <div>
                  <dt>Số tài khoản</dt>
                  <dd>{{ account.bankAccountNo ?? 'Chưa khai' }}</dd>
                </div>
              }
            </dl>
          }
        }
      }
    </mep-record-frame>
  `,
})
export class CashAccountPage extends MasterRecordPage<
  CashAccountView,
  CashAccountCreateRequest,
  CashAccountUpdateRequest
> {
  /** Từ `?tab=`. */
  readonly tab = input<string>();
  readonly store = inject(CashAccountStore);
  readonly meta = signal<MasterRecordMeta>({
    noun: 'quỹ',
    list: '/finance/cash-accounts',
    listLabel: 'Quỹ',
    path: '/finance/cash-accounts',
    permission: 'finance.cash-account',
    afterCreate: 'detail',
    deactivateMessage: 'Không lập được phiếu thu, phiếu chi mới cho quỹ này. Số đã ghi sổ giữ nguyên.',
  });
  protected readonly lookups = inject(Lookups);
  protected readonly resolveOrgUnit = this.lookups.resolve('ORG_UNIT');
  protected readonly codeHint = CODE_HINT;
  protected readonly kinds = optionsOf(CASH_KIND);
  protected readonly kindNames = CASH_KIND;

  readonly form = new FormGroup({
    kind: new FormControl<CashKind | null>('CASH', Validators.required),
    code: new FormControl<string | null>(null, [trimmedLength(1, 30), Validators.pattern(CODE_PATTERN)]),
    ledgerAccountCode: new FormControl<string | null>(null, Validators.required),
    orgUnitId: new FormControl<string | null>(null, Validators.required),
    name: new FormControl<string | null>(null, trimmedLength(1, 200)),
    bankName: new FormControl<string | null>(null, trimmedLength(0, 200)),
    bankAccountNo: new FormControl<string | null>(null, trimmedLength(0, 50)),
  });
  private readonly kind = toSignal(this.form.controls.kind.valueChanges, { initialValue: 'CASH' as CashKind });
  protected readonly bank = computed(() => this.kind() === 'BANK');
  protected readonly ledgerAccounts = computed(() => this.lookups.accounts(LEDGER[this.kind() ?? 'CASH']));

  protected readonly tabs = computed<MepTab[]>(() => [
    { key: 'info', label: 'Thông tin' },
    { key: 'ledger', label: 'Sổ quỹ' },
    ...(this.store.doc()?.kind === 'BANK'
      ? [
          { key: 'statement', label: 'Mẫu tệp sao kê' },
          { key: 'transfer', label: 'Mẫu tệp chuyển tiền' },
        ]
      : []),
  ]);
  protected readonly active = computed(() =>
    this.creating() ? 'info' : (this.tabs().find(({ key }) => key === this.tab())?.key ?? 'info'),
  );

  constructor() {
    super();
    const { kind, ledgerAccountCode } = this.form.controls;
    kind.valueChanges.pipe(takeUntilDestroyed()).subscribe((value) => {
      if (value !== null && ledgerAccountCode.value?.startsWith(LEDGER[value]) === false) {
        ledgerAccountCode.setValue(null);
      }
    });
  }

  protected fill({ kind, code, ledgerAccountCode, orgUnitId, name, bankName, bankAccountNo }: CashAccountView): void {
    this.form.reset({ kind, code, ledgerAccountCode, orgUnitId, name, bankName, bankAccountNo });
  }

  protected toCreate(): CashAccountCreateRequest {
    const { kind, code, ledgerAccountCode, orgUnitId } = this.form.getRawValue();
    return {
      kind: kind ?? 'CASH',
      code: code?.trim() ?? '',
      ledgerAccountCode: ledgerAccountCode ?? '',
      orgUnitId: orgUnitId ?? '',
      ...this.toUpdate(),
    };
  }

  protected toUpdate(): Omit<CashAccountUpdateRequest, 'status'> {
    const { name, bankName, bankAccountNo } = this.form.getRawValue();
    return {
      name: name?.trim() ?? '',
      bankName: this.bank() ? textOrNull(bankName) : null,
      bankAccountNo: this.bank() ? textOrNull(bankAccountNo) : null,
    };
  }

  protected unchanged({ name, bankName, bankAccountNo }: CashAccountView): Omit<CashAccountUpdateRequest, 'status'> {
    return { name, bankName, bankAccountNo };
  }
}
