import { ChangeDetectionStrategy, Component, computed, inject, input, output } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { SessionStore } from '@core/session';
import { Lookups } from '@shared/lookups';
import { MepDateInput, MepLookup } from '@ui';
import type { ExceptionFilter } from './exception.store';

/** Thanh lọc của hai báo cáo ngoại lệ: khoảng ngày và người. */
@Component({
  selector: 'mep-exception-filter',
  imports: [FormsModule, MepDateInput, MepLookup],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="mep-exception-filter" role="search" aria-label="Lọc danh sách">
      <span>Từ ngày</span>
      <mep-date-input ariaLabel="Từ ngày" [ngModel]="filter().from ?? null" (ngModelChange)="set('from', $event)" />
      <span>đến</span>
      <mep-date-input ariaLabel="Đến ngày" [ngModel]="filter().to ?? null" (ngModelChange)="set('to', $event)" />
      @if (seesUsers()) {
        <mep-lookup
          [ariaLabel]="personLabel()"
          [placeholder]="personLabel()"
          [compact]="true"
          [search]="lookups.users"
          [resolve]="resolveUser"
          [ngModel]="filter().person ?? null"
          (ngModelChange)="set('person', $event)"
        />
      }
      @if (filtered()) {
        <button type="button" class="mep-link-button" (click)="filterChange.emit({})">Bỏ lọc</button>
      }
    </div>
  `,
  styles: `
    .mep-exception-filter {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.5rem 0.75rem;
      margin-bottom: 0.75rem;
    }
    mep-date-input {
      width: 9rem;
    }
    mep-lookup {
      flex: 0 1 18rem;
    }
  `,
})
export class ExceptionFilterBar {
  readonly filter = input.required<ExceptionFilter>();
  readonly personLabel = input.required<string>();
  readonly filterChange = output<ExceptionFilter>();

  protected readonly lookups = inject(Lookups);
  private readonly session = inject(SessionStore);
  protected readonly resolveUser = this.lookups.resolve('USER');
  protected readonly seesUsers = computed(() => this.session.can('platform.user:read'));
  protected readonly filtered = computed(() => Object.keys(this.filter()).length > 0);

  protected set(key: keyof ExceptionFilter, value: string | null): void {
    const { [key]: before, ...others } = this.filter();
    if (value !== (before ?? null)) {
      this.filterChange.emit(value === null ? others : { ...others, [key]: value });
    }
  }
}
