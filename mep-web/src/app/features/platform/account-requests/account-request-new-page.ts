import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  effect,
  ElementRef,
  inject,
  Injector,
  signal,
} from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { RouterLink } from '@angular/router';
import type { ImportSummary, LineOutcome } from '@api/generated';
import { focusFirstError, showFormErrors, TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { MfaGate } from '@core/session';
import { RowCommands } from '@core/state';
import { trimmedLength } from '@shared/forms';
import { Notifier } from '@shared/notify/notifier';
import { MepField, MepFileDrop, MepPageHeader, MepProblemNote, MepTabs, MepTextInput } from '@ui';
import { AccountRequests } from './account-request.store';

const PERMISSION = 'platform.account-request:create';
/** Như `AccountRequestService` của lõi. */
const USERNAME = /^\s*[A-Za-z0-9._@-]{3,100}\s*$/;
const EMAIL = /^\s*[^@\s,;]+@[^@\s,;]+\.[^@\s,;]+\s*$/;
const TEMPLATE = '\uFEFFusername,email,display_name\r\nabc.an.nguyen,an@cong-ty.vn,Nguyễn Văn An\r\n';

const OUTCOME: Readonly<Record<LineOutcome, string>> = {
  CREATED: 'Đã nhận',
  INVALID: 'Dữ liệu chưa hợp lệ',
  DUPLICATE: 'Đã có yêu cầu cho tên này',
  LIMIT: 'Quá số yêu cầu được chờ cùng lúc',
};

/**
 * Thêm người dùng: gửi yêu cầu tạo tài khoản cho một người, hoặc cho nhiều người từ tệp CSV. Với tệp, dòng đúng được nhận ngay còn
 * dòng sai được liệt kê, vì mỗi người là một yêu cầu riêng.
 */
@Component({
  selector: 'mep-account-request-new-page',
  imports: [
    ReactiveFormsModule,
    MepField,
    MepFileDrop,
    MepPageHeader,
    MepProblemNote,
    MepTabs,
    MepTextInput,
    RouterLink,
  ],
  providers: [RowCommands, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Thêm người dùng" backLink="/platform/account-requests" backLabel="Yêu cầu tài khoản">
      <p class="mep-note">
        Đây là yêu cầu gửi đội vận hành MEP. Tài khoản được tạo trong ngày; sau đó người này hiện ở “Người dùng” và bạn
        giao vai trò.
      </p>
    </mep-page-header>
    <mep-tabs label="Cách thêm" [tabs]="tabs" [active]="active()" (activeChange)="open($event)" />
    <section role="tabpanel" [id]="'panel-' + active()" [attr.aria-labelledby]="'tab-' + active()">
      @if (active() === 'one') {
        <form [formGroup]="form" novalidate (ngSubmit)="submit()">
          <div class="mep-form-grid">
            <mep-field label="Họ và tên" required [control]="form.controls.displayName">
              <mep-text-input formControlName="displayName" [maxLength]="200" />
            </mep-field>
            <mep-field
              label="Tên đăng nhập"
              required
              [control]="form.controls.username"
              hint="Chữ không dấu, số, dấu chấm, gạch. Nên bắt đầu bằng tên doanh nghiệp, ví dụ abc.an.nguyen: tên không được trùng với bất kỳ doanh nghiệp nào khác."
            >
              <mep-text-input formControlName="username" [maxLength]="100" />
            </mep-field>
            <mep-field
              label="Email"
              required
              [control]="form.controls.email"
              hint="Nơi nhận hướng dẫn đăng nhập lần đầu."
            >
              <mep-text-input formControlName="email" [maxLength]="254" />
            </mep-field>
          </div>
          <div class="mep-form-actions">
            <button type="submit" class="mep-button" [disabled]="commands.busy()">
              {{ commands.busy() ? 'Đang gửi…' : 'Gửi yêu cầu' }}
            </button>
          </div>
        </form>
      } @else {
        <p>
          Tệp CSV, dòng đầu là <code>username,email,display_name</code>, mỗi dòng sau là một người.
          <a class="mep-link-button" [href]="templateHref" download="mau-nguoi-dung.csv">Tải tệp mẫu</a>
        </p>
        <mep-file-drop
          accept=".csv"
          hint="Tệp .csv, tối đa 500 người"
          busyLabel="Đang gửi và kiểm tra từng dòng…"
          [busy]="commands.busy()"
          (picked)="send($event)"
        />
        @if (notCsv()) {
          <p class="mep-note" role="alert">Chỉ nhận tệp .csv. Trong Excel, chọn “Lưu thành” rồi chọn CSV UTF-8.</p>
        }
        <mep-problem-note [error]="commands.error()" />
        @if (result(); as summary) {
          <h2>Kết quả</h2>
          <p role="status">
            Đã nhận {{ summary.created }} người{{
              summary.rejected === 0 ? '.' : ', ' + summary.rejected + ' dòng chưa nhận.'
            }}
            <a class="mep-link-button" routerLink="/platform/account-requests">Xem các yêu cầu</a>
          </p>
          @if (summary.rejected > 0) {
            <p>Sửa các dòng dưới đây rồi nạp lại riêng chúng; những người đã nhận không cần gửi lại.</p>
            <ul class="mep-row-list" aria-label="Các dòng chưa nhận">
              @for (line of refused(summary); track line.line) {
                <li>
                  <span>
                    <strong>Dòng {{ line.line }}</strong>
                    @if (line.username !== null) {
                      · {{ line.username }}
                    }
                    <br />
                    {{ outcomes[line.outcome] }}{{ line.problem === null ? '' : ': ' + line.problem }}
                  </span>
                </li>
              }
            </ul>
          }
        }
      }
    </section>
  `,
})
export class AccountRequestNewPage implements TracksUnsavedChanges {
  readonly unsaved = inject(UnsavedChanges);
  protected readonly commands = inject(RowCommands);
  private readonly requests = inject(AccountRequests);
  private readonly mfa = inject(MfaGate);
  private readonly notifier = inject(Notifier);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly injector = inject(Injector);

  protected readonly tabs = [
    { key: 'one', label: 'Một người' },
    { key: 'many', label: 'Nhiều người từ tệp' },
  ];
  protected readonly outcomes = OUTCOME;
  protected readonly templateHref = `data:text/csv;charset=utf-8,${encodeURIComponent(TEMPLATE)}`;
  protected readonly active = signal('one');
  protected readonly notCsv = signal(false);
  protected readonly result = signal<ImportSummary | null>(null);
  protected readonly form = new FormGroup({
    displayName: new FormControl<string | null>(null, trimmedLength(1, 200)),
    username: new FormControl<string | null>(null, [Validators.required, Validators.pattern(USERNAME)]),
    email: new FormControl<string | null>(null, [Validators.required, Validators.pattern(EMAIL)]),
  });

  constructor() {
    this.unsaved.track(() => this.form.dirty, inject(DestroyRef));
    // Hỏi hai lớp ngay khi mở: xác thực thì rời trang, những gì đã nhập sẽ mất.
    void this.mfa.ensure(PERMISSION);
    effect(() => {
      const error = this.commands.error();
      if (error !== null && this.active() === 'one') {
        showFormErrors(this.form, error, { 'MEP-PLT-ACCOUNT-REQUEST-DUPLICATE': 'username' });
        focusFirstError(this.host, this.injector);
      }
    });
  }

  protected async open(tab: string): Promise<void> {
    if (await this.unsaved.confirmDiscard()) {
      this.form.reset();
      this.commands.error.set(null);
      this.active.set(tab);
    }
  }

  protected submit(): void {
    this.form.markAllAsTouched();
    if (this.commands.busy()) {
      return;
    }
    if (this.form.invalid) {
      focusFirstError(this.host, this.injector);
      return;
    }
    const { displayName, username, email } = this.form.getRawValue();
    const body = {
      displayName: displayName?.trim() ?? '',
      username: username?.trim() ?? '',
      email: email?.trim() ?? '',
    };
    this.commands.add(
      (key) => this.requests.create(body, key),
      () => {
        this.form.reset();
        this.notifier.info({
          title: `Đã gửi yêu cầu cho ${body.displayName}`,
          detail: 'Nhập tiếp người khác nếu cần.',
        });
        this.host.querySelector('input')?.focus();
      },
    );
  }

  protected async send(file: File): Promise<void> {
    const wrongType = !file.name.toLowerCase().endsWith('.csv');
    this.notCsv.set(wrongType);
    this.result.set(null);
    if (wrongType || !(await this.mfa.ensure(PERMISSION))) {
      return;
    }
    this.commands.add(
      (key) => this.requests.importCsv(file, key),
      (summary) => {
        this.result.set(summary);
      },
    );
  }

  protected refused({ lines }: ImportSummary) {
    return lines.filter(({ outcome }) => outcome !== 'CREATED');
  }
}
