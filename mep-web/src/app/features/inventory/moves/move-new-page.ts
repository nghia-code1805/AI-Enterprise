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
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import type { DocumentStatus, StockMoveSourceDraftView } from '@api/generated';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { SessionStore } from '@core/session';
import { toStoreError } from '@core/state';
import { documentStatusLabel, workTypeLabel } from '@shared/document';
import { Notifier } from '@shared/notify/notifier';
import { MepDocumentLink, MepPageHeader, MepRef } from '@ui';
import { catchError, map, Observable, of, startWith, switchMap } from 'rxjs';
import { MoveForm, MoveFormValue } from './move-form';
import {
  isEditableType,
  isMoveType,
  KINDS,
  ManualMoveType,
  MOVE_TYPES,
  PARTNERS,
  sourcePermission,
} from './move-types';
import { MoveStore } from './move.store';

interface Loaded {
  draft: StockMoveSourceDraftView | null;
  problem: string | null;
}

const NOTHING: Loaded = { draft: null, problem: null };

/**
 * Lập phiếu kho. Có `sourceDocType`, `sourceDocId` trên địa chỉ thì lập từ phần còn lại của chứng từ đó; không có thì là phiếu chuyển
 * kho, hoặc phiếu xuất dùng chung khi `moveType=OVERHEAD`. Lưu xong là bản nháp; gửi thủ kho xác nhận ở trang của phiếu.
 */
@Component({
  selector: 'mep-move-new-page',
  imports: [RouterLink, MepDocumentLink, MepPageHeader, MepRef, MoveForm],
  providers: [MoveStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header backLink="/inventory/moves" backLabel="Phiếu kho" [title]="title()" />
    @if (!fromSource()) {
      <mep-move-form
        [manualType]="manualType()"
        [busy]="store.saving()"
        [error]="store.error()"
        (submitted)="save($event)"
        (cancelled)="leave()"
      />
    } @else if (loaded().problem; as problem) {
      <p role="alert">
        Chưa lập được phiếu kho. {{ problem }}
        <button type="button" class="mep-link-button" (click)="retry()">Thử lại</button>
      </p>
    } @else if (loaded().draft; as draft) {
      <dl class="mep-facts">
        <div>
          <dt>Theo chứng từ</dt>
          <dd>
            <mep-document-link
              [type]="draft.sourceDocType"
              [id]="draft.sourceDocId"
              [canOpen]="canOpen(draft.sourceDocType)"
            />
          </dd>
        </div>
        @if (draft.partnerType; as partner) {
          <div>
            <dt>{{ partners[partner] }}</dt>
            <dd><mep-ref [kind]="partner" [id]="draft.partnerId" /></dd>
          </div>
        }
        <div>
          <dt>{{ kinds[draft.direction].warehouse }}</dt>
          <dd><mep-ref kind="WAREHOUSE" [id]="draft.warehouseId" /></dd>
        </div>
      </dl>
      @if (!supported(draft)) {
        <p class="mep-note">Loại phiếu này chưa lập được ở đây.</p>
      } @else if (draft.lines.length === 0) {
        <p class="mep-note">Chứng từ này đã làm đủ phiếu kho, không còn gì để lập.</p>
      } @else if (draft.unfinished.length > 0 && !confirmed()) {
        <div class="mep-note" data-testid="move-unfinished">
          Chứng từ này đang có phiếu kho làm dở. Lập thêm thì phiếu xác nhận sau có thể bị từ chối vì vượt phần còn lại.
          <ul>
            @for (move of draft.unfinished; track move.id) {
              <li>
                <a [routerLink]="['/inventory/moves', move.id]">Mở phiếu</a> của
                <mep-ref kind="USER" [id]="move.createdBy" />, {{ statusOf(move.status) }}
              </li>
            }
          </ul>
          <button type="button" class="mep-button mep-button-secondary" (click)="confirmed.set(true)">
            Vẫn lập phiếu mới
          </button>
        </div>
      } @else {
        <mep-move-form
          [draft]="draft"
          [busy]="store.saving()"
          [error]="store.error()"
          (submitted)="save($event)"
          (cancelled)="leave()"
        />
      }
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
  styles: `
    ul {
      margin: 0.25rem 0 0.75rem;
    }
  `,
})
export class MoveNewPage implements TracksUnsavedChanges {
  /** Ba giá trị từ địa chỉ trang. */
  readonly sourceDocType = input<string>();
  readonly sourceDocId = input<string>();
  readonly moveType = input<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(MoveStore);
  private readonly form = viewChild(MoveForm);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);
  private readonly session = inject(SessionStore);

  protected readonly kinds = KINDS;
  protected readonly partners = PARTNERS;
  protected readonly confirmed = signal(false);
  private readonly attempt = signal(0);
  protected readonly fromSource = computed(
    () => this.sourceDocType() !== undefined && this.sourceDocId() !== undefined,
  );

  protected readonly manualType = computed<ManualMoveType>(() =>
    this.moveType() === 'OVERHEAD' ? 'OVERHEAD' : 'TRANSFER',
  );

  protected readonly loaded = toSignal(
    toObservable(
      computed(() => ({
        attempt: this.attempt(),
        type: this.sourceDocType(),
        id: this.sourceDocId(),
        moveType: this.moveType(),
      })),
    ).pipe(switchMap(({ type, id, moveType }) => this.read(type, id, moveType))),
    { initialValue: NOTHING },
  );
  protected readonly title = computed(() => {
    const draft = this.loaded().draft;
    if (!this.fromSource()) {
      return this.manualType() === 'OVERHEAD' ? 'Lập phiếu xuất dùng chung' : 'Lập phiếu chuyển kho';
    }
    return draft === null
      ? 'Lập phiếu kho'
      : `Lập ${KINDS[draft.direction].noun}: ${MOVE_TYPES[draft.moveType].toLowerCase()}`;
  });

  constructor() {
    effect(() => {
      this.loaded();
      untracked(() => this.confirmed.set(false));
    });
  }

  protected canOpen(type: string): boolean {
    const permission = sourcePermission(type);
    return permission !== null && this.session.can(permission);
  }

  protected supported({ moveType }: StockMoveSourceDraftView): boolean {
    return isEditableType(moveType);
  }

  protected statusOf(status: DocumentStatus): string {
    return documentStatusLabel(status).toLowerCase();
  }

  protected retry(): void {
    this.attempt.update((value) => value + 1);
  }

  protected save({ docDate, note, warehouseId, toWarehouseId, lines }: MoveFormValue): void {
    const draft = this.loaded().draft;
    this.store.create(
      draft === null
        ? {
            manual: {
              moveType: this.manualType(),
              docDate,
              note,
              warehouseId: warehouseId ?? '',
              toWarehouseId,
              lines,
            },
          }
        : {
            source: {
              sourceDocType: draft.sourceDocType,
              sourceDocId: draft.sourceDocId,
              moveType: draft.moveType,
              docDate,
              note,
              lines,
            },
          },
      ({ body }) => {
        this.form()?.markSaved();
        this.notifier.info({ title: 'Đã lưu nháp', detail: 'Xem lại rồi gửi thủ kho xác nhận.' });
        // Thay địa chỉ: bấm Lùi từ trang của phiếu thì về nơi vừa bấm lập phiếu, không về form trống.
        void this.router.navigate(['/inventory/moves', body.id], { replaceUrl: true });
      },
    );
  }

  protected leave(): void {
    void this.router.navigate(['/inventory/moves']);
  }

  private read(type: string | undefined, id: string | undefined, moveType: string | undefined): Observable<Loaded> {
    if (type === undefined || id === undefined) {
      return of(NOTHING);
    }
    return this.store.sourceDraft(type, id, isMoveType(moveType) ? moveType : null).pipe(
      map((draft): Loaded => ({ draft, problem: null })),
      catchError((error: unknown) =>
        of<Loaded>({ draft: null, problem: `${workTypeLabel(type)}: ${toStoreError(error).detail}` }),
      ),
      startWith(NOTHING),
    );
  }
}
