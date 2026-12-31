import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { Router } from '@angular/router';
import { SessionStore } from '@core/session';
import { MepTabs } from '@ui';
import { CARD, CardTab } from './card';

/** Các danh sách của một mục (thẻ, chứng từ ghi nhận, ghi giảm); chỉ hiện danh sách người xem có quyền. */
@Component({
  selector: 'mep-card-tabs',
  imports: [MepTabs],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<mep-tabs [label]="meta.title" [tabs]="tabs()" [active]="active()" (activeChange)="open($event)" />`,
})
export class CardTabs {
  readonly active = input.required<CardTab['key']>();

  protected readonly meta = inject(CARD);
  private readonly session = inject(SessionStore);
  private readonly router = inject(Router);
  protected readonly tabs = computed(() => this.meta.tabs.filter(({ permission }) => this.session.can(permission)));

  protected open(key: string): void {
    const tab = this.meta.tabs.find((candidate) => candidate.key === key);
    if (tab !== undefined) {
      void this.router.navigateByUrl(tab.path);
    }
  }
}
