import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { ApprovalFlowType, FlowSummary, FlowWarning } from '@api/generated';
import { SessionStore } from '@core/session';
import { workTypeLabel } from '@shared/document';
import { matchesText } from '@shared/text';
import { MepFilterBar, MepPageHeader, MepTag } from '@ui';
import { byRange, rangeText } from './flow-text';
import { FlowWarnings } from './flow-warnings';
import { FlowCatalog, FlowOverview } from './flow.store';

interface TypeView {
  type: ApprovalFlowType;
  label: string;
  flows: readonly FlowSummary[];
  warnings: readonly FlowWarning[];
  /** Lõi không còn loại này: luồng chỉ còn để xem. */
  gone: boolean;
}

function typesOf({ types, flows, warnings }: FlowOverview): TypeView[] {
  const known = new Set(types.map(({ type }) => type));
  const gone = [...new Set(flows.map(({ docType }) => docType))]
    .filter((type) => !known.has(type))
    .map((type) => ({ type, documentType: type, approvePermission: '', hasAmount: true, required: false }));
  return [...types, ...gone]
    .map((type) => ({
      type,
      label: workTypeLabel(type.type),
      flows: flows.filter(({ docType }) => docType === type.type).sort(byRange),
      warnings: warnings.find(({ docType }) => docType === type.type)?.warnings ?? [],
      gone: !known.has(type.type),
    }))
    .sort((a, b) => a.label.localeCompare(b.label, 'vi'));
}

/** Mọi loại chứng từ và luồng duyệt của nó. Loại có cảnh báo đứng trước. */
@Component({
  selector: 'mep-flows-page',
  imports: [FlowWarnings, MepFilterBar, MepPageHeader, MepTag, RouterLink],
  providers: [FlowCatalog],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Luồng duyệt">
      <p>Mỗi loại chứng từ cần những ai duyệt, qua mấy cấp. Loại chưa có luồng thì một người có quyền duyệt là xong.</p>
    </mep-page-header>
    @if (catalog.error(); as error) {
      <p role="alert">
        Không tải được luồng duyệt. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="catalog.load()">Thử lại</button>
      </p>
    }
    @if (catalog.overview() !== null) {
      <mep-filter-bar
        placeholder="Tìm loại chứng từ, tên luồng"
        [search]="search()"
        [active]="search() !== null"
        (searchChange)="search.set($event)"
        (cleared)="search.set(null)"
      />
      @for (group of groups(); track group.title) {
        <section [attr.aria-label]="group.title">
          <h2>{{ group.title }}</h2>
          @for (view of group.views; track view.type.type) {
            <article class="mep-flow-type" [attr.data-type]="view.type.type">
              <h3>{{ view.label }}</h3>
              @if (view.gone) {
                <p class="mep-muted">Loại này không còn trong hệ thống, các luồng dưới đây không được dùng.</p>
              }
              @if (view.warnings.length > 0) {
                <mep-flow-warnings [type]="view.type" [warnings]="view.warnings" [flows]="view.flows" />
              }
              @if (view.flows.length > 0) {
                <ul class="mep-row-list">
                  @for (flow of view.flows; track flow.id) {
                    <li>
                      <a class="mep-link-button" [routerLink]="flow.id">{{ flow.name }}</a>
                      @if (view.type.hasAmount) {
                        <span>{{ range(flow) }}</span>
                      }
                      <span class="mep-muted">{{ flow.levelCount }} cấp duyệt</span>
                      @if (view.flows.length > 1 && flow.priority > 0) {
                        <span class="mep-muted">Ưu tiên {{ flow.priority }}</span>
                      }
                      @if (!flow.active) {
                        <mep-tag label="Ngừng dùng" tone="neutral" />
                      }
                    </li>
                  }
                </ul>
              }
              @if (canCreate() && !view.gone) {
                <a
                  class="mep-link-button"
                  routerLink="new"
                  [queryParams]="{ docType: view.type.type }"
                  [attr.aria-label]="'Thêm luồng: ' + view.label"
                >
                  Thêm luồng
                </a>
              }
            </article>
          }
        </section>
      } @empty {
        <p role="status">Không có loại chứng từ nào khớp “{{ search() }}”.</p>
      }
    } @else if (catalog.error() === null) {
      <p role="status">Đang tải…</p>
    }
  `,
  styles: `
    .mep-flow-type {
      max-width: 60rem;
      margin-bottom: 1.25rem;
    }
    h3 {
      margin: 0 0 0.25rem;
      font-size: 1rem;
    }
    .mep-row-list {
      margin-bottom: 0.25rem;
    }
  `,
})
export class FlowsPage {
  protected readonly catalog = inject(FlowCatalog);
  private readonly session = inject(SessionStore);

  protected readonly search = signal<string | null>(null);
  protected readonly canCreate = computed(() => this.session.can('platform.approval-flow:create'));
  protected readonly groups = computed(() => {
    const overview = this.catalog.overview();
    const views = (overview === null ? [] : typesOf(overview)).filter(({ label, flows }) =>
      matchesText([label, ...flows.map(({ name }) => name)].join(' '), this.search() ?? ''),
    );
    const warned = views.filter(({ warnings }) => warnings.length > 0);
    const fine = views.filter(({ warnings }) => warnings.length === 0);
    return [
      { title: 'Cần xem lại', views: warned },
      { title: 'Đang có luồng', views: fine.filter(({ flows }) => flows.length > 0) },
      { title: 'Duyệt một cấp', views: fine.filter(({ flows }) => flows.length === 0) },
    ].filter((group) => group.views.length > 0);
  });

  constructor() {
    this.catalog.load();
  }

  protected range({ minAmount, maxAmount }: FlowSummary): string {
    return rangeText(minAmount, maxAmount);
  }
}
