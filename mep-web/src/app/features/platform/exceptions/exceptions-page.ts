import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { Router } from '@angular/router';
import { MepPageHeader, MepTab, MepTabs } from '@ui';
import { DocumentExceptions } from './document-exceptions';
import { DutyExceptions } from './duty-exceptions';

const TABS: readonly MepTab[] = [
  { key: 'documents', label: 'Lúc duyệt chứng từ' },
  { key: 'duties', label: 'Lúc giao vai trò' },
];

/** Báo cáo hậu kiểm: mọi lần Giám đốc cho qua luật tách nhiệm. Chỉ xem. */
@Component({
  selector: 'mep-exceptions-page',
  imports: [DocumentExceptions, DutyExceptions, MepPageHeader, MepTabs],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Ngoại lệ" />
    <mep-tabs label="Loại ngoại lệ" [tabs]="tabs" [active]="active()" (activeChange)="open($event)" />
    <section role="tabpanel" [id]="'panel-' + active()" [attr.aria-labelledby]="'tab-' + active()">
      @if (active() === 'duties') {
        <mep-duty-exceptions />
      } @else {
        <mep-document-exceptions />
      }
    </section>
  `,
})
export class ExceptionsPage {
  /** Thẻ đang mở (`?tab=`), để gửi được liên kết tới đúng thẻ. */
  readonly tab = input<string>();

  private readonly router = inject(Router);
  protected readonly tabs = TABS;
  protected readonly active = computed(() => (this.tab() === 'duties' ? 'duties' : 'documents'));

  protected open(tab: string): void {
    // Bộ lọc của thẻ kia không theo sang: "người duyệt" và "người giữ vai trò" là hai người khác nhau.
    void this.router.navigate([], { queryParams: tab === 'documents' ? {} : { tab }, replaceUrl: true });
  }
}
