import { FormArray, FormControl, FormGroup } from '@angular/forms';

/** Dòng của lõi thành `FormArray` cho `mep-line-grid` ở chế độ chỉ xem. */
export function shownLines(lines: readonly object[]): FormArray<FormGroup> {
  return new FormArray<FormGroup>(
    lines.map(
      (line) =>
        new FormGroup(
          Object.fromEntries(Object.entries(line).map(([field, value]) => [field, new FormControl<unknown>(value)])),
        ),
    ),
  );
}

export const noLine = (): FormGroup => new FormGroup({});

/** Giới hạn của cột `numeric(19,4)`; đủ xa số thật để không ai chạm tới. */
export const MAX_NUMBER = '999999999999999';

const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;
export const isUuid = (value: string | undefined): value is string => value !== undefined && UUID.test(value);
