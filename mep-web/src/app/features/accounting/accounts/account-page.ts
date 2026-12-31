import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { toObservable } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { AccountCreateRequest, AccountReportTag, AccountUpdateRequest, AccountView } from '@api/generated';
import { UnsavedChanges } from '@core/forms';
import { MasterRecordMeta, MasterRecordPage } from '@core/records';
import { trimmedLength } from '@shared/forms';
import type { LookupChoice } from '@shared/lookups';
import { optionsOf } from '@shared/records';
import { matchesText } from '@shared/text';
import { MepField, MepLookup, MepRecordFrame, MepSelect, MepTextInput } from '@ui';
import { filter, map, Observable, take } from 'rxjs';
import { AccountNode, accountNodes } from './account-nodes';
import { AccountStore, AccountTree, REPORT_TAG } from './account.store';

/** Số gợi ý của ô chọn tài khoản cấp trên. */
const SUGGESTIONS = 20;

/** Mở và xem một tài khoản chi tiết. */
@Component({
  selector: 'mep-account-page',
  imports: [ReactiveFormsModule, MepField, MepLookup, MepRecordFrame, MepSelect, MepTextInput],
  providers: [AccountStore, AccountTree, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-record-frame [page]="this">
      @if (formOpen()) {
        <div fields class="mep-form-grid">
          @if (creating()) {
            <mep-field
              label="Mở dưới tài khoản"
              required
              [control]="form.controls.under"
              hint="Tài khoản cấp cuối của danh mục, hoặc một tài khoản chi tiết đã mở. Tài khoản đã có bút toán thì không mở thêm cấp dưới được."
            >
              <mep-lookup
                [formControl]="form.controls.under"
                placeholder="Gõ số hiệu hoặc tên"
                [minLength]="1"
                [search]="parents"
                [resolve]="resolveParent"
              />
            </mep-field>
            <mep-field
              label="Số hiệu"
              required
              [control]="form.controls.code"
              hint="Bắt đầu bằng số hiệu của tài khoản cấp trên, ví dụ 1121-VCB. Không đổi được sau khi lưu."
            >
              <mep-text-input [formControl]="form.controls.code" [maxLength]="20" />
            </mep-field>
          }
          <mep-field label="Tên" required [control]="form.controls.name">
            <mep-text-input [formControl]="form.controls.name" [maxLength]="200" />
          </mep-field>
          <mep-field
            label="Lên báo cáo tài chính ở"
            [control]="form.controls.reportTag"
            hint="Để trống thì theo mặc định của tài khoản cấp trên (ngắn hạn). Chọn Dài hạn cho khoản có kỳ hạn trên 12 tháng."
          >
            <mep-select [formControl]="form.controls.reportTag" [options]="tags" emptyLabel="Theo mặc định" />
          </mep-field>
        </div>
      }
      @if (store.doc(); as account) {
        <dl class="mep-facts">
          <div>
            <dt>Thuộc tài khoản</dt>
            <dd>{{ account.catalogCode }}</dd>
          </div>
          <div>
            <dt>Lên báo cáo tài chính ở</dt>
            <dd>{{ account.reportTag === null ? 'Theo mặc định' : tagNames[account.reportTag] }}</dd>
          </div>
        </dl>
      }
    </mep-record-frame>
  `,
})
export class AccountPage extends MasterRecordPage<AccountView, AccountCreateRequest, AccountUpdateRequest> {
  /** Từ `?under=`: số hiệu của tài khoản cấp trên. */
  readonly under = input<string>();
  readonly store = inject(AccountStore);
  private readonly tree = inject(AccountTree);
  readonly meta = signal<MasterRecordMeta>({
    noun: 'tài khoản',
    list: '/accounting/accounts',
    listLabel: 'Hệ thống tài khoản',
    path: '/accounting/accounts',
    permission: 'accounting.account',
    afterCreate: 'list',
    deactivateMessage: 'Không hạch toán được vào tài khoản này nữa. Số đã ghi sổ giữ nguyên.',
  });

  protected readonly tags = optionsOf(REPORT_TAG);
  protected readonly tagNames = REPORT_TAG;

  readonly form = new FormGroup({
    under: new FormControl<string | null>(null, Validators.required),
    code: new FormControl<string | null>(null, [
      trimmedLength(1, 20),
      Validators.pattern(/^\s*[0-9][0-9A-Za-z._-]*\s*$/),
    ]),
    name: new FormControl<string | null>(null, trimmedLength(1, 200)),
    reportTag: new FormControl<AccountReportTag | null>(null),
  });

  private readonly nodes = computed(() => accountNodes(this.tree.catalog.data(), this.tree.details.items()));
  private readonly loaded = computed(() => this.tree.catalog.data().length > 0 && !this.tree.details.loading());
  private readonly ready$ = toObservable(this.loaded).pipe(filter(Boolean), take(1));
  protected readonly parents = (q: string): Observable<LookupChoice[]> =>
    this.ready$.pipe(
      map(() =>
        this.nodes()
          .filter(({ opensDetail, code, name }) => opensDetail && matchesText(`${code} ${name}`, q))
          .sort((a, b) => a.code.localeCompare(b.code))
          .slice(0, SUGGESTIONS)
          .map(choiceOf),
      ),
    );
  protected readonly resolveParent = (code: string): Observable<LookupChoice | null> =>
    this.ready$.pipe(
      map(() => {
        const found = this.nodes().find((node) => node.code === code);
        return found === undefined ? null : choiceOf(found);
      }),
    );

  constructor() {
    super();
    // Cây tài khoản chỉ cần khi mở tài khoản mới.
    effect(() => {
      const under = this.under();
      if (this.creating()) {
        untracked(() => {
          this.tree.load();
          this.form.reset({ under: under ?? null, code: under ?? null });
        });
      }
    });
  }

  protected fill({ code, name, reportTag }: AccountView): void {
    this.form.reset({ under: code, code, name, reportTag });
  }

  protected toCreate(): AccountCreateRequest {
    const { under, code } = this.form.getRawValue();
    const parent = this.nodes().find((node) => node.code === under)?.detail ?? null;
    return {
      ...this.toUpdate(),
      code: code?.trim() ?? '',
      catalogCode: parent?.catalogCode ?? under ?? '',
      parentId: parent?.id ?? null,
    };
  }

  protected toUpdate(): Omit<AccountUpdateRequest, 'status'> {
    const { name, reportTag } = this.form.getRawValue();
    return { name: name?.trim() ?? '', reportTag };
  }

  protected unchanged({ name, reportTag }: AccountView): Omit<AccountUpdateRequest, 'status'> {
    return { name, reportTag };
  }
}

const choiceOf = ({ code, name }: AccountNode): LookupChoice => ({ id: code, label: `${code} · ${name}` });
