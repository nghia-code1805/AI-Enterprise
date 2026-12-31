import { ChangeDetectionStrategy, Component, computed, inject, viewChild } from '@angular/core';
import type { AssetDisposalRequest, AssetDisposalView } from '@api/generated';
import { askReversal, DocumentDesk, DocumentPage } from '@core/approvals';
import { UnsavedChanges } from '@core/forms';
import { MepDate, MepDocumentFrame, MepDocumentLink, MepLifecycleCan, MepMoney, MepProblemNote, MepRef } from '@ui';
import { DISPOSAL_CREATE, DISPOSAL_PATH } from '../cards/card';
import { DisposalForm } from './disposal-form';
import { DisposalInvoices } from './disposal-invoices';
import { DISPOSAL_KIND, DisposalStore } from './disposal.store';

const STALE = 'MEP-ACC-ASSET-DISPOSAL-STALE';

/** Trang của một chứng từ ghi giảm: số hệ thống tính, tính lại khi thẻ đã đổi, hóa đơn gắn vào và lãi lỗ. */
@Component({
  selector: 'mep-disposal-page',
  imports: [
    DisposalForm,
    DisposalInvoices,
    MepDate,
    MepDocumentFrame,
    MepDocumentLink,
    MepMoney,
    MepProblemNote,
    MepRef,
  ],
  providers: [DisposalStore, DocumentDesk, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-document-frame
      noun="Chứng từ ghi giảm"
      listLabel="Ghi giảm"
      [listLink]="path"
      [store]="store"
      [desk]="desk"
      [can]="can()"
      [editing]="editing()"
      (edit)="startEditing()"
    >
      <ng-container actions>
        @if (canRecalculate()) {
          <button
            type="button"
            class="mep-button mep-button-secondary"
            [disabled]="!desk.ready()"
            (click)="recalculate()"
          >
            Tính lại
          </button>
        }
        @if (canReverse()) {
          <button type="button" class="mep-button mep-button-secondary" [disabled]="!desk.ready()" (click)="reverse()">
            Lập phiếu đảo
          </button>
        }
      </ng-container>
      @if (store.doc(); as disposal) {
        @if (editing()) {
          <mep-disposal-form
            [disposal]="disposal"
            [busy]="store.saving()"
            [error]="store.error()"
            (submitted)="save($event)"
            (cancelled)="stopEditing()"
          />
        } @else {
          @if (stale()) {
            <p class="mep-note" role="alert" data-testid="disposal-stale">
              Thẻ đã đổi sau khi lập chứng từ (vừa chạy khấu hao, phân bổ hoặc sửa thẻ).
              @if (canRecalculate()) {
                Bấm "Tính lại", xem số mới rồi gửi duyệt.
              } @else {
                Trả chứng từ về để người lập tính lại.
              }
            </p>
          } @else {
            <mep-problem-note [error]="store.error()" />
          }
          <dl class="mep-facts">
            <div>
              <dt>Hình thức</dt>
              <dd>{{ kinds[disposal.kind] }}</dd>
            </div>
            <div>
              <dt>Ngày ghi giảm</dt>
              <dd><mep-date [value]="disposal.docDate" /></dd>
            </div>
            <div>
              <dt>Biên bản</dt>
              <dd>{{ disposal.minutesNo }}, ngày <mep-date [value]="disposal.minutesDate" /></dd>
            </div>
            <div>
              <dt>Đơn vị</dt>
              <dd><mep-ref kind="ORG_UNIT" [id]="disposal.orgUnitId" /></dd>
            </div>
            <div>
              <dt>Giá trị ban đầu</dt>
              <dd><mep-money [value]="disposal.totalInitial" /></dd>
            </div>
            <div>
              <dt>Khấu hao còn thiếu</dt>
              <dd><mep-money [value]="disposal.totalDepreciation" /></dd>
            </div>
            <div>
              <dt>Giá trị còn lại</dt>
              <dd data-testid="written-off"><mep-money [value]="disposal.totalWrittenOff" /></dd>
            </div>
            @if (disposal.reversalOfId !== null) {
              <div>
                <dt>Đảo của</dt>
                <dd><mep-document-link type="ASSET_DISPOSAL" [id]="disposal.reversalOfId" /></dd>
              </div>
            }
            @if (disposal.reversedById !== null) {
              <div>
                <dt>Phiếu đảo</dt>
                <dd><mep-document-link type="ASSET_DISPOSAL" [id]="disposal.reversedById" /></dd>
              </div>
            }
            <div>
              <dt>Lý do</dt>
              <dd>{{ disposal.reason }}</dd>
            </div>
          </dl>
          <h2>Thẻ ghi giảm</h2>
          <div class="mep-disposal-lines">
            <table aria-label="Thẻ ghi giảm">
              <thead>
                <tr>
                  <th scope="col">Thẻ</th>
                  <th scope="col">Bộ phận</th>
                  <th scope="col" class="mep-number">Giá trị ban đầu</th>
                  <th scope="col" class="mep-number">Đã tính chi phí</th>
                  <th scope="col" class="mep-number">Khấu hao còn thiếu</th>
                  <th scope="col" class="mep-number">Giá trị còn lại</th>
                  <th scope="col">Ghi vào</th>
                </tr>
              </thead>
              <tbody>
                @for (line of disposal.lines; track line.lineNo) {
                  <tr>
                    <td>
                      @if (line.fixedAssetId !== null) {
                        <mep-ref kind="FIXED_ASSET" [id]="line.fixedAssetId" />
                      } @else if (line.deferredExpenseId !== null) {
                        <mep-ref kind="DEFERRED_EXPENSE" [id]="line.deferredExpenseId" />
                      }
                    </td>
                    <td><mep-ref kind="ORG_UNIT" [id]="line.orgUnitId" /></td>
                    <td class="mep-number"><mep-money [value]="line.initialAmount" /></td>
                    <td class="mep-number"><mep-money [value]="line.accumulatedBefore" /></td>
                    <td class="mep-number"><mep-money [value]="line.depreciationAmount" /></td>
                    <td class="mep-number"><mep-money [value]="line.writtenOffAmount" /></td>
                    <td>{{ line.writeOffAccount }}</td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
          @if (disposal.status === 'POSTED' && disposal.reversalOfId === null && disposal.reversedById === null) {
            <mep-disposal-invoices [disposal]="disposal" [canAttach]="canWrite()" />
          }
        }
      }
    </mep-document-frame>
  `,
  styles: `
    .mep-disposal-lines {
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
    .mep-number {
      text-align: right;
      white-space: nowrap;
    }
  `,
})
export class DisposalPage extends DocumentPage<AssetDisposalView, AssetDisposalRequest, 'reverse' | 'recalculate'> {
  protected readonly store = inject(DisposalStore);
  protected readonly form = viewChild(DisposalForm);

  protected readonly path = DISPOSAL_PATH;
  protected readonly kinds = DISPOSAL_KIND;
  protected readonly stale = computed(() => this.store.error()?.code === STALE);
  protected readonly canWrite = computed(() => this.session.can(DISPOSAL_CREATE));
  protected readonly can = computed<MepLifecycleCan>(() => ({
    ...this.approvalCan(),
    edit: this.canWrite() && this.store.doc()?.reversalOfId === null,
    submit: this.canWrite(),
    delete: this.canWrite(),
  }));
  protected readonly canRecalculate = computed(() => {
    const disposal = this.store.doc();
    return this.canWrite() && disposal?.status === 'DRAFT' && disposal.reversalOfId === null;
  });
  protected readonly canReverse = computed(() => {
    const disposal = this.store.doc();
    return (
      this.canWrite() &&
      disposal?.status === 'POSTED' &&
      disposal.reversalOfId === null &&
      disposal.reversedById === null
    );
  });

  constructor() {
    super();
    this.openDesk({
      type: 'ASSET_DISPOSAL',
      noun: 'chứng từ ghi giảm',
      list: DISPOSAL_PATH,
      history: (id) => this.store.history(id),
      approveQuestion: () => ({
        message:
          this.store.doc()?.reversalOfId === null
            ? 'Duyệt xong thì ghi sổ và các thẻ thôi tính chi phí ngay; muốn bỏ thì lập phiếu đảo.'
            : 'Duyệt xong thì ghi ngược bút toán và các thẻ dùng lại như trước.',
      }),
    });
  }

  protected recalculate(): void {
    this.store.transition('recalculate', {}, () =>
      this.notifier.info({ title: 'Đã tính lại', detail: 'Xem số mới rồi gửi duyệt.' }),
    );
  }

  protected reverse(): void {
    askReversal({
      notifier: this.notifier,
      router: this.router,
      store: this.store,
      ready: () => this.desk.ready(),
      noun: 'chứng từ ghi giảm',
      path: DISPOSAL_PATH,
      effect: 'Phiếu đảo ghi ngược bút toán và đưa các thẻ về đúng số cũ. Còn hóa đơn đang gắn thì phải gỡ trước.',
    });
  }
}
