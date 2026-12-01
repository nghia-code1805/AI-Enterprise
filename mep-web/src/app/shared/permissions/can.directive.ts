import { computed, Directive, effect, inject, input, TemplateRef, ViewContainerRef } from '@angular/core';
import { PERMISSIONS } from './permissions.token';

/**
 * Hiện khối khi người dùng có quyền, không thì ẩn hoặc hiện khối `else`:
 *
 * ```html
 * <button *mepCan="'sales.order:approve'; else khongCoQuyen">Duyệt</button>
 * <ng-template #khongCoQuyen>…</ng-template>
 * ```
 *
 * Chỉ để ẩn/khóa giao diện; lõi vẫn kiểm quyền ở mỗi lần gọi. Cập nhật khi tập quyền (Signal `PERMISSIONS`) hoặc mã
 * quyền đổi, và không dựng lại view khi kết quả không đổi.
 */
@Directive({ selector: '[mepCan]' })
export class MepCanDirective {
  /** Mã quyền cần có, dạng `<module>.<chức năng>:<hành động>`. */
  readonly mepCan = input.required<string>();
  /** Nội dung hiện khi thiếu quyền (tùy chọn). */
  readonly mepCanElse = input<TemplateRef<unknown> | null>(null);

  private readonly permissions = inject(PERMISSIONS);
  private readonly template = inject<TemplateRef<unknown>>(TemplateRef);
  private readonly container = inject(ViewContainerRef);
  private rendered: TemplateRef<unknown> | null = null;

  private readonly target = computed(() => (this.permissions().has(this.mepCan()) ? this.template : this.mepCanElse()));

  constructor() {
    effect(() => {
      const next = this.target();
      if (next === this.rendered) {
        return;
      }
      this.container.clear();
      this.rendered = next;
      if (next !== null) {
        this.container.createEmbeddedView(next);
      }
    });
  }
}
