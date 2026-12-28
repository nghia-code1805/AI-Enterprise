import { ChangeDetectionStrategy, Component, ElementRef, inject, input, output } from '@angular/core';

export interface MepTab {
  key: string;
  label: string;
}

/**
 * Hàng thẻ của một trang: `<mep-tabs [tabs]="tabs()" [active]="tab()" (activeChange)="open($event)" label="Thông tin khách hàng" />`, rồi
 * màn hình tự dựng nội dung trong `<section role="tabpanel" [id]="'panel-' + tab()" [attr.aria-labelledby]="'tab-' + tab()">`.
 *
 * Thành phần không tự đổi thẻ mà chỉ phát `activeChange`: màn hình còn phải hỏi về thay đổi chưa lưu. Bàn phím theo mẫu của WAI-ARIA:
 * `Tab` vào thẻ đang mở, mũi tên trái phải, `Home`, `End` chuyển focus, `Enter` hoặc dấu cách để mở.
 */
@Component({
  selector: 'mep-tabs',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="mep-tabs" role="tablist" [attr.aria-label]="label()">
      @for (tab of tabs(); track tab.key) {
        <button
          type="button"
          role="tab"
          [id]="'tab-' + tab.key"
          [attr.aria-selected]="tab.key === active()"
          [attr.aria-controls]="tab.key === active() ? 'panel-' + tab.key : null"
          [tabIndex]="tab.key === active() ? 0 : -1"
          (click)="select(tab.key)"
          (keydown)="onKey($event)"
        >
          {{ tab.label }}
        </button>
      }
    </div>
  `,
  styles: `
    .mep-tabs {
      display: flex;
      flex-wrap: wrap;
      gap: 0.25rem;
      margin-bottom: 1rem;
      border-bottom: 1px solid var(--p-content-border-color, #e2e8f0);
    }
    button {
      padding: 0.5rem 0.875rem;
      border: 0;
      border-bottom: 2px solid transparent;
      background: none;
      color: var(--p-text-muted-color, #64748b);
      font: inherit;
      cursor: pointer;
    }
    button[aria-selected='true'] {
      border-bottom-color: var(--p-primary-color, #1d4ed8);
      color: var(--p-text-color, inherit);
      font-weight: 600;
    }
    button:focus-visible {
      outline: 2px solid var(--p-primary-color, #1d4ed8);
      outline-offset: -2px;
    }
  `,
})
export class MepTabs {
  readonly tabs = input.required<readonly MepTab[]>();
  readonly active = input.required<string>();
  readonly label = input.required<string>();
  readonly activeChange = output<string>();

  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;

  protected select(key: string): void {
    if (key !== this.active()) {
      this.activeChange.emit(key);
    }
  }

  protected onKey(event: KeyboardEvent): void {
    const buttons = Array.from(this.host.querySelectorAll('button'));
    const at = buttons.findIndex((button) => button === event.target);
    const last = buttons.length - 1;
    const target =
      event.key === 'ArrowRight'
        ? at === last
          ? 0
          : at + 1
        : event.key === 'ArrowLeft'
          ? at === 0
            ? last
            : at - 1
          : event.key === 'Home'
            ? 0
            : event.key === 'End'
              ? last
              : null;
    if (at !== -1 && target !== null) {
      event.preventDefault();
      buttons[target]?.focus();
    }
  }
}
