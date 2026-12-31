import type { BankDirection } from '@api/generated';
import { formatVnd } from '@shared/format';

/** "+110.000.000" là tiền vào, "−22.000" là tiền ra. */
export const signedAmount = ({ direction, amount }: { direction: BankDirection; amount: string }): string =>
  `${direction === 'IN' ? '+' : '−'}${formatVnd(amount)}`;
