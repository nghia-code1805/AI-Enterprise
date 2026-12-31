import { ChangeDetectionStrategy, Component, effect, inject, input, untracked } from '@angular/core';
import { MepDataTable } from '@ui';
import { OpeningLineStore, OpeningPart, SectionInfo } from './opening.store';

/** Các dòng của một phần số dư đầu kỳ. Đổi phần là dựng lại thành phần này. */
@Component({
  selector: 'mep-opening-lines',
  imports: [MepDataTable],
  providers: [OpeningPart, OpeningLineStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-data-table
      emptyText="Chưa nhập dòng nào cho phần này."
      [label]="section().label"
      [columns]="section().columns"
      [rows]="store.items()"
      [totalItems]="store.totalItems()"
      [page]="store.page()"
      [size]="store.size()"
      [sort]="store.sort()"
      [loading]="store.loading()"
      [error]="store.error()?.detail ?? null"
      (pageChange)="store.setPage($event.page, $event.size)"
      (retry)="store.reload()"
    />
  `,
})
export class OpeningLines {
  readonly documentId = input.required<string>();
  readonly section = input.required<SectionInfo>();

  protected readonly store = inject(OpeningLineStore);
  private readonly part = inject(OpeningPart);

  constructor() {
    effect(() => {
      this.part.documentId.set(this.documentId());
      this.part.section.set(this.section().key);
      untracked(() => this.store.load());
    });
  }
}
