import { ChangeDetectionStrategy, Component, computed, input, output, Signal } from '@angular/core';
import type { DocumentApproval, DocumentHistoryEntry, JournalEntryDetailView } from '@api/generated';
import type { DocumentStatus } from '@shared/document';
import { MepApprovalHistory } from '../approval-history/mep-approval-history';
import { MepApprovalNote } from '../approval-note/mep-approval-note';
import { MepDocumentStatus } from '../document-status/mep-document-status';
import { MepPageHeader } from '../layout/mep-page-header';
import { MepDocumentEntries } from '../ledger/mep-document-entries';
import { MepLifecycleAction, MepLifecycleActions, MepLifecycleCan } from '../lifecycle/mep-lifecycle-actions';

/** Phần của kho `withDocument` mà khung dùng. */
export interface MepDocumentFrameStore {
  doc: Signal<{ docNo: string | null; status: DocumentStatus } | null>;
  error: Signal<{ detail: string } | null>;
  reload(): void;
}

/** Phần của `DocumentDesk` mà khung dùng. */
export interface MepDocumentFrameDesk {
  ready: Signal<boolean>;
  failed: Signal<boolean>;
  approval: Signal<DocumentApproval | null>;
  history: Signal<readonly DocumentHistoryEntry[]>;
  /** Bút toán của chứng từ đã ghi sổ; `null` khi không có gì để hiện. */
  entries: Signal<readonly JournalEntryDetailView[] | 'failed' | null>;
  reload(): void;
  reloadEntries(): void;
  submit(): void;
  approve(): unknown;
  approveByException(): unknown;
  returnToDraft(): void;
  remove(): void;
}

/**
 * Khung trang của một chứng từ: tiêu đề có số, trạng thái, các nút theo vòng đời, câu "đang chờ ai", lời mời thử lại khi tải lỗi, và lịch sử.
 * Trang chỉ còn phần riêng của loại chứng từ:
 *
 * ```html
 * <mep-document-frame noun="Đơn mua" listLink="/purchasing/orders" [store]="store" [desk]="desk" [can]="can()" [editing]="editing()"
 *   (edit)="startEditing()">
 *   <ng-container actions> <button …>Đóng đơn</button> </ng-container>
 *   @if (store.doc(); as order) { … }
 * </mep-document-frame>
 * ```
 */
@Component({
  selector: 'mep-document-frame',
  imports: [
    MepApprovalHistory,
    MepApprovalNote,
    MepDocumentEntries,
    MepDocumentStatus,
    MepLifecycleActions,
    MepPageHeader,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let doc = store().doc();
    <mep-page-header [backLink]="listLink()" [backLabel]="listLabel() ?? noun()" [title]="title()">
      <!-- Mỗi khối một phần tử gốc: khối @if nhiều gốc không vào được chỗ riêng của đầu trang. -->
      @if (doc !== null) {
        <mep-document-status status [status]="doc.status" />
      }
      <ng-container actions>
        @if (doc !== null && !editing()) {
          <mep-lifecycle-actions
            [status]="doc.status"
            [can]="can()"
            [busy]="!desk().ready() || busy()"
            [labels]="labels()"
            (edit)="edit.emit()"
            (submitForApproval)="desk().submit()"
            (approve)="desk().approve()"
            (approveByException)="desk().approveByException()"
            (returnToDraft)="desk().returnToDraft()"
            (delete)="desk().remove()"
          />
          <ng-content select="[actions]" />
        }
      </ng-container>
      <mep-approval-note [approval]="doc === null ? null : desk().approval()" />
    </mep-page-header>
    @if (doc !== null) {
      @if (desk().failed()) {
        <p class="mep-note" role="alert">
          Chưa tải được trạng thái duyệt và lịch sử của chứng từ.
          <button type="button" class="mep-link-button" (click)="desk().reload()">Thử lại</button>
        </p>
      }
      <ng-content />
      @if (!editing()) {
        <mep-document-entries [entries]="desk().entries()" (retry)="desk().reloadEntries()" />
        <h2>Lịch sử</h2>
        <mep-approval-history [entries]="desk().history()" />
      }
    } @else if (store().error(); as error) {
      <p role="alert">
        Không mở được {{ noun().toLowerCase() }}. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="store().reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
})
export class MepDocumentFrame {
  /** Tên loại, viết hoa chữ đầu: "Đơn mua". */
  readonly noun = input.required<string>();
  readonly listLink = input.required<string>();
  /** Tên của danh sách khi khác tên loại. */
  readonly listLabel = input<string>();
  readonly store = input.required<MepDocumentFrameStore>();
  readonly desk = input.required<MepDocumentFrameDesk>();
  readonly can = input.required<MepLifecycleCan>();
  readonly editing = input(false);
  /** Trang đang chuẩn bị một việc: khóa các nút. */
  readonly busy = input(false);
  readonly labels = input<Partial<Record<MepLifecycleAction, string>>>({});

  readonly edit = output();

  protected readonly title = computed(() => {
    const doc = this.store().doc();
    return doc === null ? this.noun() : `${this.noun()} ${doc.docNo ?? 'chưa có số'}`;
  });
}
