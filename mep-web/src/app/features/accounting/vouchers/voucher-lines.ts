import { FormControl, FormGroup, Validators } from '@angular/forms';
import type { JournalVoucherLineRequest, JournalVoucherLineView, PartnerType } from '@api/generated';
import { MAX_NUMBER } from '@core/documents';
import { compare, multiply, roundHalfUp, sum } from '@shared/decimal/decimal';
import { decimalRange, textOrNull, trimmedLength } from '@shared/forms';

export type VoucherLine = FormGroup<{
  accountCode: FormControl<string | null>;
  description: FormControl<string | null>;
  debit: FormControl<string | null>;
  credit: FormControl<string | null>;
  partnerType: FormControl<PartnerType | null>;
  partnerId: FormControl<string | null>;
  productionOrderId: FormControl<string | null>;
  orgUnitId: FormControl<string | null>;
  currency: FormControl<string | null>;
  fxAmount: FormControl<string | null>;
  fxRate: FormControl<string | null>;
}>;

/** Điều đã biết của một dòng khi phiếu mở từ nơi khác. */
export type VoucherLineStart = Partial<
  Pick<JournalVoucherLineView, 'accountCode' | 'debit' | 'credit' | 'description'>
>;

/** Tài khoản nào theo dõi công nợ của ai: 131 là khách hàng, 331 là nhà cung cấp. */
export const partnerTypeOf = (account: string | null): PartnerType | null =>
  account === null ? null : account.startsWith('131') ? 'CUSTOMER' : account.startsWith('331') ? 'SUPPLIER' : null;

/** Tài khoản theo dõi được theo lệnh sản xuất; riêng 621 bắt buộc có lệnh. */
export const takesOrder = (account: string | null): boolean => account !== null && /^(154|621|622|627)/.test(account);
const needsOrder = (account: string | null): boolean => account?.startsWith('621') ?? false;

const amountOf = (value: string | null | undefined): string | null =>
  value === null || value === undefined || compare(value, '0') === 0 ? null : value;

/** Số đồng của một dòng ngoại tệ, làm tròn một lần ở cuối như lõi; `null` khi chưa đủ số. */
export function vndOf({ fxAmount, fxRate }: { fxAmount: string | null; fxRate: string | null }): string | null {
  return fxAmount === null || fxRate === null ? null : roundHalfUp(multiply(fxAmount, fxRate), 0);
}

export function voucherLine(from: Partial<JournalVoucherLineView> = {}): VoucherLine {
  const text = (value: string | null | undefined) => new FormControl<string | null>(value ?? null);
  const accountCode = new FormControl<string | null>(from.accountCode ?? null, Validators.required);
  const debit = new FormControl<string | null>(amountOf(from.debit), decimalRange('1', MAX_NUMBER));
  const credit = new FormControl<string | null>(amountOf(from.credit), decimalRange('1', MAX_NUMBER));
  const partnerType = new FormControl<PartnerType | null>(from.partnerType ?? partnerTypeOf(from.accountCode ?? null));
  const partnerId = text(from.partnerId);
  const productionOrderId = text(from.productionOrderId);
  const currency = text(from.currency);
  const fxAmount = new FormControl<string | null>(from.fxAmount ?? null, decimalRange('0.001', MAX_NUMBER));
  const fxRate = new FormControl<string | null>(from.fxRate ?? null, decimalRange('0.0001', MAX_NUMBER));

  debit.addValidators(() => (debit.value === null && credit.value === null ? { required: true } : null));
  partnerId.addValidators(() =>
    partnerTypeOf(accountCode.value) !== null && partnerId.value === null ? { required: true } : null,
  );
  productionOrderId.addValidators(() =>
    needsOrder(accountCode.value) && productionOrderId.value === null ? { required: true } : null,
  );
  // Ba ô ngoại tệ có đủ hoặc trống cả ba.
  const foreign = [currency, fxAmount, fxRate];
  for (const control of foreign) {
    control.addValidators(() =>
      control.value === null && foreign.some(({ value }) => value !== null) ? { required: true } : null,
    );
  }

  const line: VoucherLine = new FormGroup({
    accountCode,
    description: new FormControl(from.description ?? null, trimmedLength(0, 500)),
    debit,
    credit,
    partnerType,
    partnerId,
    productionOrderId,
    orgUnitId: text(from.orgUnitId),
    currency,
    fxAmount,
    fxRate,
  });
  for (const control of [debit, partnerId, productionOrderId, ...foreign]) {
    control.updateValueAndValidity({ emitEvent: false });
  }

  const recheck = (...controls: FormControl[]) =>
    controls.forEach((control) => control.updateValueAndValidity({ emitEvent: false }));
  // Mỗi dòng ghi đúng một bên: gõ bên này thì bên kia trống.
  debit.valueChanges.subscribe((value) => {
    if (value !== null && credit.value !== null) {
      credit.setValue(null);
    }
  });
  credit.valueChanges.subscribe((value) => {
    if (value !== null && debit.value !== null) {
      debit.setValue(null);
    }
    recheck(debit);
  });
  accountCode.valueChanges.subscribe((account) => {
    const type = partnerTypeOf(account);
    if (type !== partnerType.value) {
      partnerType.setValue(type);
      partnerId.reset(null);
    }
    if (!takesOrder(account) && productionOrderId.value !== null) {
      productionOrderId.setValue(null);
    }
    recheck(partnerId, productionOrderId);
  });
  currency.valueChanges.subscribe(() => recheck(fxAmount, fxRate));
  for (const control of [fxAmount, fxRate]) {
    control.valueChanges.subscribe(() => {
      recheck(currency, fxAmount, fxRate);
      const vnd = vndOf({ fxAmount: fxAmount.value, fxRate: fxRate.value });
      const side = credit.value !== null ? credit : debit;
      if (vnd !== null && side.value !== vnd) {
        side.setValue(vnd);
      }
    });
  }
  return line;
}

export const isBlankLine = ({ controls: { accountCode, debit, credit, partnerId, fxAmount } }: VoucherLine): boolean =>
  [accountCode, debit, credit, partnerId, fxAmount].every(({ value }) => value === null);

export function lineRequest(line: VoucherLine): JournalVoucherLineRequest {
  const value = line.getRawValue();
  return {
    ...value,
    accountCode: value.accountCode ?? '',
    description: textOrNull(value.description),
    // Loại đối tượng chỉ có nghĩa khi có đối tượng.
    partnerType: value.partnerId === null ? null : value.partnerType,
    currency: textOrNull(value.currency)?.toUpperCase() ?? null,
  };
}

/** Tổng của một bên, bỏ các ô còn trống. */
export const total = (lines: readonly VoucherLine[], side: 'debit' | 'credit'): string =>
  sum(lines.map(({ controls }) => controls[side].value ?? '0'));
