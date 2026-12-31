import { FormControl, FormGroup, Validators } from '@angular/forms';
import type { PartnerType, PostingRuleLineRequest, PostingRuleLineView, PostingSide } from '@api/generated';
import { workTypeLabel } from '@shared/document';
import { textOrNull, trimmedLength } from '@shared/forms';
import { PARTNER_NAME } from '../common/names';

export type RuleLine = FormGroup<{
  [K in keyof PostingRuleLineRequest]-?: FormControl<PostingRuleLineRequest[K] | null>;
}>;

/** Đường dẫn trường dài tối đa chừng này ký tự. */
export const PATH_LENGTH = 100;

export const SIDES: readonly { value: PostingSide; label: string }[] = [
  { value: 'DEBIT', label: 'Nợ' },
  { value: 'CREDIT', label: 'Có' },
];

export function ruleLine(line: Partial<PostingRuleLineRequest> = {}): RuleLine {
  const path = (value: string | null | undefined) => new FormControl(value ?? null, trimmedLength(0, PATH_LENGTH));
  return new FormGroup({
    side: new FormControl<PostingSide | null>(line.side ?? null, Validators.required),
    accountCode: new FormControl(line.accountCode ?? null),
    accountField: path(line.accountField),
    amountField: new FormControl(line.amountField ?? null, trimmedLength(1, PATH_LENGTH)),
    foreachField: path(line.foreachField),
    partnerType: new FormControl<PartnerType | null>(line.partnerType ?? null),
    partnerField: path(line.partnerField),
    orgUnitField: path(line.orgUnitField),
    settleDocType: new FormControl(line.settleDocType ?? null, trimmedLength(0, 30)),
    settleDocField: path(line.settleDocField),
    productionOrderField: path(line.productionOrderField),
  });
}

export const isBlankRuleLine = (line: RuleLine): boolean =>
  Object.values(line.getRawValue()).every((value) => value === null || value === '');

export function ruleLineRequest(line: RuleLine): PostingRuleLineRequest {
  const value = line.getRawValue();
  return {
    side: value.side ?? 'DEBIT',
    accountCode: textOrNull(value.accountCode),
    accountField: textOrNull(value.accountField),
    amountField: value.amountField?.trim() ?? '',
    foreachField: textOrNull(value.foreachField),
    partnerType: value.partnerType,
    partnerField: textOrNull(value.partnerField),
    orgUnitField: textOrNull(value.orgUnitField),
    settleDocType: textOrNull(value.settleDocType),
    settleDocField: textOrNull(value.settleDocField),
    productionOrderField: textOrNull(value.productionOrderField),
  };
}

/** Đọc một dòng quy tắc thành câu: những điều kèm theo tài khoản và số tiền. */
export function detailsOf(line: PostingRuleLineView): string {
  const of = (path: string): string => path.replace(/^line\./, '');
  return [
    line.foreachField === null ? null : `mỗi dòng của ${line.foreachField} một dòng bút toán`,
    line.partnerType === null ? null : `theo ${PARTNER_NAME[line.partnerType].toLowerCase()}`,
    line.settleDocType === null
      ? null
      : line.settleDocType === 'OPEN_ITEM'
        ? 'đóng đúng khoản công nợ được chọn'
        : `đóng công nợ của ${workTypeLabel(line.settleDocType).toLowerCase()}`,
    line.orgUnitField === null ? null : `đơn vị lấy từ ${of(line.orgUnitField)}`,
    line.productionOrderField === null ? null : `lệnh sản xuất lấy từ ${of(line.productionOrderField)}`,
  ]
    .filter((part) => part !== null)
    .join('; ');
}
