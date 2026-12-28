import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { Tag } from 'primeng/tag';
import type { TagSeverity } from 'primeng/types/tag';

/** Sắc thái của nhãn: `neutral` xám, `waiting` vàng, `info` xanh dương, `good` xanh lá, `bad` đỏ. */
export type MepTone = 'neutral' | 'waiting' | 'info' | 'good' | 'bad';

/** Chữ và sắc thái của một trạng thái. */
export interface MepTagView {
  label: string;
  tone: MepTone;
}

const SEVERITY: Readonly<Record<MepTone, TagSeverity>> = {
  neutral: 'secondary',
  waiting: 'warn',
  info: 'info',
  good: 'success',
  bad: 'danger',
};

/** Nhãn trạng thái ngoài vòng đời chứng từ (khách hàng, đề nghị…): `<mep-tag label="Đang dùng" tone="good" />`. Luôn có chữ. */
@Component({
  selector: 'mep-tag',
  imports: [Tag],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<p-tag [value]="label()" [severity]="severity()" />`,
})
export class MepTag {
  readonly label = input.required<string>();
  readonly tone = input<MepTone>('neutral');
  protected readonly severity = computed(() => SEVERITY[this.tone()]);
}
