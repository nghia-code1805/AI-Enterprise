import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { ApprovalFlowType, FlowSummary, FlowWarning } from '@api/generated';
import { SessionStore } from '@core/session';
import { MepRef } from '@ui';
import { warningText } from './flow-text';

/** Các cảnh báo cấu hình của một loại chứng từ. Chỉ nhắc, không chặn lưu: sửa nhiều luồng thì có lúc giữa chừng chưa đủ. */
@Component({
  selector: 'mep-flow-warnings',
  imports: [MepRef, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="mep-note">
      <ul>
        @for (text of texts(); track $index) {
          <li>
            {{ text.before }}
            @if (text.roleId; as roleId) {
              @if (seesRoles()) {
                <a [routerLink]="['/platform/roles', roleId]"><mep-ref kind="ROLE" [id]="roleId" /></a>
              } @else {
                <mep-ref kind="ROLE" [id]="roleId" />
              }
            }
            {{ text.after }}
          </li>
        }
      </ul>
    </div>
  `,
  styles: `
    ul {
      margin: 0;
      padding-left: 1.25rem;
    }
  `,
})
export class FlowWarnings {
  readonly type = input.required<Pick<ApprovalFlowType, 'hasAmount' | 'required'>>();
  readonly warnings = input.required<readonly FlowWarning[]>();
  readonly flows = input.required<readonly FlowSummary[]>();

  private readonly session = inject(SessionStore);
  protected readonly seesRoles = computed(() => this.session.can('platform.role:read'));
  protected readonly texts = computed(() =>
    this.warnings().map((warning) => warningText(warning, this.type(), this.flows())),
  );
}
