import { Location } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, ElementRef, inject, input, viewChild } from '@angular/core';
import { Router, UrlTree } from '@angular/router';
import { Notifier } from '@shared/notify/notifier';

/** Địa chỉ đầy đủ của một trang và nút sao chép, để quản trị gửi việc cần ngoại lệ cho Giám đốc. */
@Component({
  selector: 'mep-director-link',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <input #address class="mep-input" readonly aria-label="Liên kết cho Giám đốc" [value]="url()" />
    <button type="button" class="mep-button mep-button-secondary" (click)="copy()">
      Sao chép liên kết cho Giám đốc
    </button>
  `,
  styles: `
    :host {
      display: flex;
      flex-wrap: wrap;
      gap: 0.5rem;
      margin-top: 0.5rem;
    }
    input {
      flex: 1 1 20rem;
    }
  `,
})
export class DirectorLink {
  readonly link = input.required<UrlTree>();

  private readonly router = inject(Router);
  private readonly location = inject(Location);
  private readonly notifier = inject(Notifier);
  private readonly address = viewChild.required<ElementRef<HTMLInputElement>>('address');

  protected readonly url = computed(
    () => globalThis.location.origin + this.location.prepareExternalUrl(this.router.serializeUrl(this.link())),
  );

  protected async copy(): Promise<void> {
    try {
      await navigator.clipboard.writeText(this.url());
      this.notifier.info({ title: 'Đã sao chép liên kết' });
    } catch {
      // Trình duyệt không cho ghi bộ nhớ tạm: chọn sẵn chữ để người dùng tự chép.
      this.address().nativeElement.select();
    }
  }
}
