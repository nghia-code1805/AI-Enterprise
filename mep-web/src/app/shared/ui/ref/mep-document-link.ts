import { ChangeDetectionStrategy, Component, computed, effect, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { type DocumentStatus, workLink, workTypeLabel } from '@shared/document';
import { LabelStore } from '@shared/labels';

/**
 * Một chứng từ liên quan, theo loại và id: `<mep-document-link type="PURCHASE_ORDER" [id]="move.sourceDocId" />` hiện "Đơn mua DMH-2026-000012".
 * Loại đã có màn hình thì là liên kết; người xem không có quyền mở (`canOpen` là `false`) thì chỉ hiện số.
 */
@Component({
  selector: 'mep-document-link',
  imports: [RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (link(); as link) {
      <a [routerLink]="link.path" [queryParams]="link.query">{{ text() }}</a>
    } @else {
      {{ text() }}
    }
  `,
})
export class MepDocumentLink {
  readonly type = input.required<string>();
  readonly id = input.required<string>();
  readonly canOpen = input(true);
  /** Trạng thái đang biết của chứng từ; đổi thì tra lại số, vì chứng từ có số lúc duyệt xong. */
  readonly status = input<DocumentStatus>();

  private readonly labels = inject(LabelStore);

  protected readonly link = computed(() =>
    this.canOpen() ? workLink({ type: this.type(), id: this.id(), party: null }) : null,
  );
  protected readonly text = computed(() => {
    const label = this.labels.label('DOCUMENT', this.id())();
    // Không có trong mục lục chứng từ (phiếu bảo trì, chứng từ đã xóa) thì chỉ nêu loại.
    const number = label === undefined ? ' …' : label === null ? '' : ` ${label.code ?? '(chưa có số)'}`;
    return `${workTypeLabel(this.type())}${number}`;
  });

  constructor() {
    effect(() => {
      this.status();
      this.labels.request('DOCUMENT', this.id());
    });
  }
}
