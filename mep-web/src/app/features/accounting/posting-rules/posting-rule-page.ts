import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  input,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import type { PostingRuleCreateRequest } from '@api/generated';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { MfaGate, SessionStore } from '@core/session';
import { askThen } from '@shared/notify/ask-then';
import { Notifier } from '@shared/notify/notifier';
import { MepDate, MepPageHeader, MepProblemNote, MepTag } from '@ui';
import { eventName } from '../common/names';
import { PostingRuleForm } from './posting-rule-form';
import { PostingRuleStore, RULE_STATUS } from './posting-rule.store';
import { detailsOf } from './rule-lines';

const UPDATE = 'accounting.posting-rule:update';

/** Một quy tắc hạch toán. */
@Component({
  selector: 'mep-posting-rule-page',
  imports: [MepDate, MepPageHeader, MepProblemNote, MepTag, PostingRuleForm, RouterLink],
  providers: [PostingRuleStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let rule = store.doc();
    <mep-page-header
      backLink="/accounting/posting-rules"
      backLabel="Quy tắc hạch toán"
      [title]="rule === null ? 'Quy tắc hạch toán' : nameOf(rule.eventCode)"
    >
      @if (rule !== null) {
        <mep-tag status [label]="statuses[rule.status].label" [tone]="statuses[rule.status].tone" />
      }
      <ng-container actions>
        @if (rule !== null && !editing()) {
          @if (canCreate()) {
            <a
              class="mep-button mep-button-secondary"
              routerLink="/accounting/posting-rules/new"
              [queryParams]="{ from: rule.id }"
              >Chép thành quy tắc từ ngày khác</a
            >
          }
          @if (canUpdate()) {
            <button type="button" class="mep-button mep-button-secondary" [disabled]="!store.idle()" (click)="toggle()">
              {{ rule.status === 'ACTIVE' ? 'Ngừng dùng' : 'Dùng lại' }}
            </button>
            <button type="button" class="mep-button" [disabled]="!store.idle()" (click)="startEditing()">Sửa</button>
          }
        }
      </ng-container>
      @if (!editing()) {
        <mep-problem-note [error]="store.error()" />
      }
    </mep-page-header>
    @if (rule !== null) {
      <dl class="mep-facts">
        <div>
          <dt>Mã</dt>
          <dd>{{ rule.eventCode }}</dd>
        </div>
        <div>
          <dt>Hiệu lực từ</dt>
          <dd><mep-date [value]="rule.effectiveFrom" /></dd>
        </div>
        @if (!editing()) {
          <div>
            <dt>Diễn giải</dt>
            <dd>{{ rule.description }}</dd>
          </div>
        }
      </dl>
      @if (editing()) {
        <p class="mep-note">
          Sửa ở đây áp cho mọi chứng từ dùng quy tắc này mà chưa ghi sổ, kể cả ngày cũ. Muốn đổi từ một ngày về sau thì
          chép thành quy tắc mới.
        </p>
        <mep-posting-rule-form
          [rule]="rule"
          [busy]="store.saving()"
          [error]="store.error()"
          (submitted)="save($event)"
          (cancelled)="stopEditing()"
        />
      } @else {
        <h2>Các dòng</h2>
        <div class="mep-rule-lines">
          <table aria-label="Các dòng của quy tắc">
            <thead>
              <tr>
                <th scope="col">Bên</th>
                <th scope="col">Tài khoản</th>
                <th scope="col">Số tiền lấy từ</th>
                <th scope="col">Chi tiết</th>
              </tr>
            </thead>
            <tbody>
              @for (line of rule.lines; track line.lineNo) {
                <tr>
                  <td>{{ line.side === 'DEBIT' ? 'Nợ' : 'Có' }}</td>
                  <td>{{ line.accountCode ?? 'lấy từ ' + line.accountField }}</td>
                  <td>{{ line.amountField }}</td>
                  <td>{{ details(line) }}</td>
                </tr>
              }
            </tbody>
          </table>
        </div>
      }
    } @else if (store.error() !== null) {
      <p>
        Không mở được quy tắc này.
        <button type="button" class="mep-link-button" (click)="store.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
  styles: `
    .mep-rule-lines {
      overflow-x: auto;
    }
    table {
      width: 100%;
      border-collapse: collapse;
    }
    th,
    td {
      padding: 0.375rem 0.75rem;
      border-bottom: 1px solid var(--p-content-border-color, #e2e8f0);
      text-align: left;
      vertical-align: top;
    }
  `,
})
export class PostingRulePage implements TracksUnsavedChanges {
  /** Từ đường dẫn `:id`. */
  readonly id = input.required<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(PostingRuleStore);
  private readonly session = inject(SessionStore);
  private readonly mfa = inject(MfaGate);
  private readonly notifier = inject(Notifier);
  private readonly form = viewChild(PostingRuleForm);

  protected readonly statuses = RULE_STATUS;
  protected readonly nameOf = eventName;
  protected readonly details = detailsOf;
  protected readonly editing = signal(false);
  protected readonly canCreate = computed(() => this.session.can('accounting.posting-rule:create'));
  protected readonly canUpdate = computed(() => this.session.can(UPDATE));

  constructor() {
    effect(() => {
      const id = this.id();
      untracked(() => {
        this.editing.set(false);
        this.store.load(id);
      });
    });
  }

  protected async startEditing(): Promise<void> {
    if (await this.mfa.ensure(UPDATE)) {
      this.store.beginEdit();
      this.editing.set(true);
    }
  }

  protected async stopEditing(): Promise<void> {
    if (await this.unsaved.confirmDiscard()) {
      this.close();
    }
  }

  protected save({ description, lines }: PostingRuleCreateRequest): void {
    this.store.save({ description, lines }, () => {
      this.form()?.markSaved();
      this.close();
      this.notifier.info({ title: 'Đã lưu', detail: 'Chứng từ đang lỗi thì chạy lại ở trang Hạch toán lỗi.' });
    });
  }

  protected async toggle(): Promise<void> {
    const active = this.store.doc()?.status === 'ACTIVE';
    if (!(await this.mfa.ensure(UPDATE))) {
      return;
    }
    askThen(
      this.notifier,
      active
        ? {
            title: 'Ngừng dùng quy tắc này?',
            message:
              'Chứng từ sau đó dùng quy tắc cũ hơn của cùng loại; không còn quy tắc nào thì chứng từ nằm ở Hạch toán lỗi.',
            acceptLabel: 'Ngừng dùng',
          }
        : { title: 'Dùng lại quy tắc này?', acceptLabel: 'Dùng lại' },
      this.store.doc,
      () => this.store.idle() && !this.editing(),
      () =>
        this.store.transition(active ? 'deactivate' : 'reactivate', {}, () =>
          this.notifier.info({ title: active ? 'Đã ngừng dùng' : 'Đã dùng lại' }),
        ),
    );
  }

  private close(): void {
    this.editing.set(false);
    this.store.endEdit();
  }
}
