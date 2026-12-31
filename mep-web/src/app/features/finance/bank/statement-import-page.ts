import { ChangeDetectionStrategy, Component, computed, inject, signal, viewChild } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { BankStatementFileLine, BankStatementFilePreview } from '@api/generated';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { RowCommands } from '@core/state';
import { refuseSheet, UNREADABLE_FILE } from '@shared/files';
import { Notifier } from '@shared/notify/notifier';
import {
  MepColumn,
  MepDataTable,
  MepField,
  MepFileDrop,
  MepMoney,
  MepPageHeader,
  MepProblemNote,
  MepSelect,
} from '@ui';
import { CashAccounts } from '../common/cash-accounts';
import { BankStatements, FileHeader, StatementFile } from './bank-statement.store';
import { StatementHeaderForm } from './statement-header-form';
import { signedAmount } from './transaction';

/** Bằng giới hạn thân của một `POST` ở lõi. */
const MAX_FILE_MIB = 1;

type Row = BankStatementFileLine & { id: string; signed: string };

/** Nạp sao kê: chọn tài khoản, chọn tệp, xem lõi đọc ra gì, rồi mới nạp thật. */
@Component({
  selector: 'mep-statement-import-page',
  imports: [
    MepDataTable,
    MepField,
    MepFileDrop,
    MepMoney,
    MepPageHeader,
    MepProblemNote,
    MepSelect,
    ReactiveFormsModule,
    RouterLink,
    StatementHeaderForm,
  ],
  providers: [CashAccounts, RowCommands, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Nạp sao kê từ tệp" backLink="/finance/bank-statements" backLabel="Sao kê ngân hàng" />
    <h2>1. Chọn tài khoản</h2>
    <div class="mep-form-grid">
      <mep-field label="Tài khoản ngân hàng" required [control]="account">
        <mep-select [formControl]="account" [options]="banks()" />
      </mep-field>
    </div>
    @if (bank(); as bank) {
      <h2>2. Chọn tệp</h2>
      <p>
        Tệp tải từ trang của ngân hàng. Các cột đọc theo
        <a [routerLink]="'/finance/cash-accounts/' + bank.id" [queryParams]="{ tab: 'statement' }"
          >mẫu của tài khoản này</a
        >.
      </p>
      <mep-file-drop
        accept=".xlsx,.csv"
        hint="Tệp .xlsx hoặc .csv, tối đa 1 MB"
        busyLabel="Đang đọc tệp…"
        [busy]="commands.busy()"
        (picked)="read($event)"
      />
      @if (unreadable(); as text) {
        <p class="mep-note" role="alert">{{ text }}</p>
      }
      <mep-problem-note [error]="commands.error()" [shownFields]="shownFields" />
      @if (preview(); as read) {
        <h2>3. Kiểm tra và nạp</h2>
        <p data-testid="preview-summary">
          Tệp {{ file()?.name }}: {{ read.transactionCount }} giao dịch, tiền vào <mep-money [value]="read.totalIn" />,
          tiền ra <mep-money [value]="read.totalOut" />.
          @if (read.openingBalance !== null && read.closingBalance !== null) {
            Số dư đầu <mep-money [value]="read.openingBalance" />, cuối <mep-money [value]="read.closingBalance" />.
          }
          @if (read.skippedRows > 0) {
            Bỏ {{ read.skippedRows }} dòng không phải giao dịch.
          }
        </p>
        @if (read.errors.length > 0) {
          <div class="mep-note" role="alert">
            Tệp chưa nạp được. Sửa tệp, hoặc sửa mẫu cột, rồi chọn lại:
            <ul>
              @for (problem of read.errors; track $index) {
                <li>{{ problem.message }}</li>
              }
            </ul>
          </div>
        } @else if (read.transactionCount === 0) {
          <p class="mep-note" role="alert">Tệp không có giao dịch nào.</p>
        } @else {
          <mep-statement-header-form
            [preview]="read"
            [accountCode]="bank.code"
            [busy]="commands.busy()"
            [error]="commands.error()"
            (submitted)="save($event)"
            (cancelled)="leave()"
          />
        }
        @if (rows().length > 0) {
          <h3>Các giao dịch đầu tệp</h3>
          <mep-data-table label="Các giao dịch đầu tệp" emptyText="" [columns]="columns" [rows]="rows()" />
        }
      }
    }
  `,
})
export class StatementImportPage implements TracksUnsavedChanges {
  readonly unsaved = inject(UnsavedChanges);
  protected readonly accounts = inject(CashAccounts);
  protected readonly commands = inject(RowCommands);
  private readonly api = inject(BankStatements);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);
  private readonly header = viewChild(StatementHeaderForm);

  protected readonly account = new FormControl<string | null>(null);
  protected readonly banks = computed(() => this.accounts.options('BANK'));
  private readonly accountId = toSignal(this.account.valueChanges, { initialValue: null });
  protected readonly bank = computed(() => this.accounts.find(this.accountId()));
  protected readonly file = signal<StatementFile | null>(null);
  protected readonly preview = signal<BankStatementFilePreview | null>(null);
  protected readonly unreadable = signal<string | null>(null);
  protected readonly shownFields = ['statementNo', 'periodFrom', 'periodTo', 'openingBalance', 'closingBalance'];
  protected readonly rows = computed<readonly Row[]>(() =>
    (this.preview()?.lines ?? []).map((line) => ({ ...line, id: String(line.row), signed: signedAmount(line) })),
  );
  protected readonly columns: readonly MepColumn<Row>[] = [
    { field: 'txDate', header: 'Ngày', type: 'date' },
    { field: 'signed', header: 'Số tiền' },
    { field: 'description', header: 'Nội dung' },
    { field: 'bankRef', header: 'Số tham chiếu' },
    { field: 'balance', header: 'Số dư', type: 'money' },
  ];

  constructor() {
    // Mẫu cột là của từng tài khoản: đổi tài khoản thì kết quả đọc cũ không còn đúng.
    this.account.valueChanges.subscribe(() => this.forget());
  }

  protected async read(picked: File): Promise<void> {
    this.forget();
    const refusal = refuseSheet(picked, MAX_FILE_MIB);
    this.unreadable.set(refusal);
    const accountId = this.accountId();
    if (refusal !== null || accountId === null) {
      return;
    }
    let content: ArrayBuffer;
    try {
      content = await picked.arrayBuffer();
    } catch {
      this.unreadable.set(UNREADABLE_FILE);
      return;
    }
    const file = { name: picked.name, content };
    this.commands.add(
      (key) => this.api.preview(accountId, file, key),
      (result) => {
        this.file.set(file);
        this.preview.set(result);
      },
    );
  }

  protected save(header: FileHeader): void {
    const file = this.file();
    const accountId = this.accountId();
    if (file !== null && accountId !== null) {
      this.commands.add(
        (key) => this.api.importFile(accountId, header, file, key),
        ({ id, lineCount }) => {
          this.header()?.markSaved();
          this.notifier.info({ title: 'Đã nạp sao kê', detail: `${String(lineCount)} giao dịch chờ đối chiếu.` });
          void this.router.navigate(['/finance/bank-statements', id], { replaceUrl: true });
        },
      );
    }
  }

  protected leave(): void {
    void this.router.navigate(['/finance/bank-statements']);
  }

  private forget(): void {
    this.file.set(null);
    this.preview.set(null);
    this.unreadable.set(null);
    this.commands.error.set(null);
  }
}
