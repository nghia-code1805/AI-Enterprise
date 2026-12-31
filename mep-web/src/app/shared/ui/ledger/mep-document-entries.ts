import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { JournalEntryDetailView } from '@api/generated';
import { MepDate } from '../date/mep-date';
import { MepLedgerLines } from './mep-ledger-lines';

/** Khối "Bút toán" của một chứng từ đã ghi sổ (TK-298). `null` là không hiện gì. */
@Component({
  selector: 'mep-document-entries',
  imports: [MepDate, MepLedgerLines, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (entries() === 'failed') {
      <h2>Bút toán</h2>
      <p class="mep-note" role="alert">
        Chưa tải được bút toán của chứng từ này.
        <button type="button" class="mep-link-button" (click)="retry.emit()">Thử lại</button>
      </p>
    } @else if (list(); as list) {
      <h2>Bút toán</h2>
      @for (item of list; track item.entry.id) {
        <section data-testid="entry">
          <p>
            <a [routerLink]="'/accounting/entries/' + item.entry.id"
              >Bút toán ngày <mep-date [value]="item.entry.entryDate"
            /></a>
            @if (item.entry.reversalOfId !== null) {
              (đảo)
            }
          </p>
          <mep-ledger-lines label="Bút toán" [lines]="item.lines" />
        </section>
      } @empty {
        <p class="mep-form-hint" data-testid="no-entry">Chứng từ này không có bút toán trong sổ cái.</p>
      }
    }
  `,
})
export class MepDocumentEntries {
  readonly entries = input.required<readonly JournalEntryDetailView[] | 'failed' | null>();
  readonly retry = output();

  protected readonly list = computed(() => {
    const entries = this.entries();
    return entries === 'failed' ? null : entries;
  });
}
