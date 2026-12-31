import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { ApiClient } from '@api/api-client';
import type { JournalEntryDetailView } from '@api/generated';
import { relatedData } from '@core/state';
import { workLink } from '@shared/document';
import { MepDate, MepLedgerLines, MepPageHeader, MepRef } from '@ui';
import { LEDGER_SOURCE } from '../common/names';
import { journalEntry, sourceDocument } from './entry.store';

/** Một bút toán của sổ cái và chứng từ sinh ra nó. */
@Component({
  selector: 'mep-entry-page',
  imports: [MepDate, MepLedgerLines, MepPageHeader, MepRef, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Bút toán" backLink="/accounting/entries" backLabel="Sổ cái" />
    @if (loaded.data(); as found) {
      <dl class="mep-facts">
        <div>
          <dt>Chứng từ</dt>
          <dd data-testid="entry-document">
            @if (document(); as link) {
              <a [routerLink]="link.path" [queryParams]="link.query">{{ documentText() }}</a>
            } @else {
              {{ documentText() }}
            }
          </dd>
        </div>
        <div>
          <dt>Ngày hạch toán</dt>
          <dd><mep-date [value]="found.entry.entryDate" /></dd>
        </div>
        <div>
          <dt>Nguồn</dt>
          <dd>{{ sources[found.entry.sourceType] }}</dd>
        </div>
        <div>
          <dt>Đơn vị</dt>
          <dd><mep-ref kind="ORG_UNIT" [id]="found.entry.orgUnitId" /></dd>
        </div>
        <div>
          <dt>Ghi sổ lúc</dt>
          <dd><mep-date [value]="found.entry.createdAt" mode="datetime" /></dd>
        </div>
        @if (found.entry.reversalOfId !== null) {
          <div>
            <dt>Đảo của</dt>
            <dd><a [routerLink]="'/accounting/entries/' + found.entry.reversalOfId">Bút toán gốc</a></dd>
          </div>
        }
        <div>
          <dt>Diễn giải</dt>
          <dd>{{ found.entry.description }}</dd>
        </div>
      </dl>
      <h2>Định khoản</h2>
      <mep-ledger-lines label="Định khoản" [lines]="found.lines" />
    } @else if (loaded.failed()) {
      <p role="alert">
        Không mở được bút toán này.
        <button type="button" class="mep-link-button" (click)="loaded.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
})
export class EntryPage {
  /** Từ đường dẫn `:id`. */
  readonly id = input.required<string>();

  private readonly api = inject(ApiClient);
  protected readonly loaded = relatedData<{ id: string }, JournalEntryDetailView | null>(
    computed(() => ({ id: this.id() })),
    [],
    null,
    ({ id }) => journalEntry(this.api, id),
  );
  protected readonly sources = LEDGER_SOURCE;
  protected readonly documentText = computed(() => {
    const found = this.loaded.data();
    return found === null ? '' : sourceDocument(found.entry);
  });
  protected readonly document = computed(() => {
    const entry = this.loaded.data()?.entry;
    return entry === undefined ? null : workLink({ type: entry.sourceDocType, id: entry.sourceDocId, party: null });
  });
}
