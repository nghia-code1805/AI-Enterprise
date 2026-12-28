import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  inject,
  input,
  signal,
  untracked,
} from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { MasterStatus } from '@api/generated';
import { applyFieldErrors } from '@core/errors';
import { UnsavedChanges } from '@core/forms';
import { MfaGate, SessionStore } from '@core/session';
import { trimmedLength } from '@shared/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepField, MepSelect, MepTag, MepTextInput } from '@ui';
import { MASTER_STATUS, MASTER_STATUS_OPTIONS } from '../common/master-status';
import { BankAccountListStore, BankAccountOwner, BankAccountStore, BankAccountView } from './bank.store';
import { PARTNER, PartnerView } from './partner';

/**
 * Thẻ tài khoản ngân hàng của đối tác (nơi nhận tiền của phiếu chi). Thêm và sửa cần xác thực hai lớp nên hỏi **trước** khi mở
 * form (`MfaGate`): hỏi sau thì người dùng mất những gì vừa nhập vì trang phải chuyển sang nơi đăng nhập.
 */
@Component({
  selector: 'mep-partner-bank-tab',
  imports: [ReactiveFormsModule, MepField, MepSelect, MepTag, MepTextInput],
  providers: [BankAccountOwner, BankAccountListStore, BankAccountStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (list.error(); as error) {
      <p role="alert">
        Không tải được tài khoản ngân hàng. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="list.reload()">Thử lại</button>
      </p>
    }
    <ul class="mep-row-list">
      @for (account of list.items(); track account.id) {
        <li>
          <span>
            <strong>{{ account.accountNo }}</strong> · {{ account.bankName }}<br />
            {{ account.accountHolder }}
          </span>
          <mep-tag [label]="statuses[account.status].label" [tone]="statuses[account.status].tone" />
          @if (canUpdate()) {
            <button
              type="button"
              class="mep-link-button"
              [attr.aria-label]="'Sửa tài khoản ' + account.accountNo"
              [disabled]="editing() !== null"
              (click)="edit(account)"
            >
              Sửa
            </button>
          }
        </li>
      } @empty {
        @if (!list.loading() && list.error() === null) {
          <li>Chưa có tài khoản nào.</li>
        }
      }
    </ul>
    @if (editing(); as mode) {
      <h2>{{ mode === 'new' ? 'Thêm tài khoản' : 'Sửa tài khoản' }}</h2>
      <p class="mep-note">
        Thêm tài khoản, hoặc đổi ngân hàng, số hay chủ tài khoản, thì phiếu chi vào tài khoản đó gửi duyệt trong 7 ngày
        tới cần thêm một cấp duyệt.
      </p>
      <form [formGroup]="form" novalidate (ngSubmit)="submit()">
        <div class="mep-form-grid">
          <mep-field label="Ngân hàng" required [control]="form.controls.bankName">
            <mep-text-input formControlName="bankName" [maxLength]="200" />
          </mep-field>
          <mep-field label="Số tài khoản" required [control]="form.controls.accountNo">
            <mep-text-input formControlName="accountNo" [maxLength]="50" />
          </mep-field>
          <mep-field label="Chủ tài khoản" required [control]="form.controls.accountHolder">
            <mep-text-input formControlName="accountHolder" [maxLength]="200" />
          </mep-field>
          @if (mode !== 'new') {
            <mep-field label="Trạng thái" required [control]="form.controls.status">
              <mep-select formControlName="status" [options]="statusOptions" />
            </mep-field>
          }
        </div>
        <div class="mep-form-actions">
          <button type="submit" class="mep-button" [disabled]="!ready()">
            {{ store.saving() ? 'Đang lưu…' : 'Lưu' }}
          </button>
          <button type="button" class="mep-button mep-button-secondary" [disabled]="store.saving()" (click)="discard()">
            Hủy bỏ
          </button>
        </div>
      </form>
    } @else if (canUpdate() && partner().status !== 'CANCELLED' && partner().status !== 'INACTIVE') {
      <button type="button" class="mep-button" (click)="add()">Thêm tài khoản</button>
    }
  `,
})
export class PartnerBankTab {
  readonly partner = input.required<PartnerView>();

  protected readonly list = inject(BankAccountListStore);
  protected readonly store = inject(BankAccountStore);
  private readonly update = `${inject(PARTNER).bankPermission}:update`;
  private readonly owner = inject(BankAccountOwner);
  private readonly session = inject(SessionStore);
  private readonly gate = inject(MfaGate);
  private readonly notifier = inject(Notifier);
  private readonly unsaved = inject(UnsavedChanges);

  protected readonly statuses = MASTER_STATUS;
  protected readonly statusOptions = MASTER_STATUS_OPTIONS;
  /** `new` khi thêm, id khi sửa, `null` khi form đóng. */
  protected readonly editing = signal<string | null>(null);
  protected readonly canUpdate = computed(() => this.session.can(this.update));
  protected readonly ready = computed(() => (this.editing() === 'new' ? !this.store.saving() : this.store.idle()));

  protected readonly form = new FormGroup({
    bankName: new FormControl<string | null>(null, trimmedLength(1, 200)),
    accountNo: new FormControl<string | null>(null, trimmedLength(1, 50)),
    accountHolder: new FormControl<string | null>(null, trimmedLength(1, 200)),
    status: new FormControl<MasterStatus | null>('ACTIVE', Validators.required),
  });

  constructor() {
    this.unsaved.track(() => this.editing() !== null && this.form.dirty, inject(DestroyRef));
    const partnerId = computed(() => this.partner().id);
    effect(() => {
      this.owner.partnerId = partnerId();
      untracked(() => this.list.load());
    });
    // Bản đọc lại từ lõi (kèm ETag) mới là bản để sửa, không phải dòng trong danh sách.
    effect(() => {
      const account = this.store.doc();
      if (account !== null) {
        const { bankName, accountNo, accountHolder, status } = account;
        untracked(() => this.form.reset({ bankName, accountNo, accountHolder, status }));
      }
    });
    effect(() => {
      const error = this.store.error();
      if (error !== null) {
        untracked(() => applyFieldErrors(this.form, error));
      }
    });
  }

  protected async add(): Promise<void> {
    if (await this.gate.ensure(this.update)) {
      this.form.reset({ bankName: null, accountNo: null, accountHolder: this.partner().name, status: 'ACTIVE' });
      this.editing.set('new');
    }
  }

  protected async edit(account: BankAccountView): Promise<void> {
    if (await this.gate.ensure(this.update)) {
      this.form.reset();
      this.store.load(account.id);
      this.store.beginEdit();
      this.editing.set(account.id);
    }
  }

  protected submit(): void {
    this.form.markAllAsTouched();
    if (this.form.invalid || !this.ready()) {
      return;
    }
    const { bankName, accountNo, accountHolder, status } = this.form.getRawValue();
    const details = {
      bankName: bankName?.trim() ?? '',
      accountNo: accountNo?.trim() ?? '',
      accountHolder: accountHolder?.trim() ?? '',
    };
    const saved = (): void => {
      this.close();
      this.notifier.info({ title: 'Đã lưu tài khoản ngân hàng' });
      this.list.reload();
    };
    if (this.editing() === 'new') {
      this.store.create(details, saved);
    } else {
      this.store.save({ ...details, status: status ?? 'ACTIVE' }, saved);
    }
  }

  protected async discard(): Promise<void> {
    if (await this.unsaved.confirmDiscard()) {
      this.close();
    }
  }

  private close(): void {
    this.form.reset();
    this.store.endEdit();
    this.editing.set(null);
  }
}
