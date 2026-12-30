import { DestroyRef, inject, Injectable } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, Validators } from '@angular/forms';
import { ApiClient, OperationData } from '@api/api-client';
import type { SalesOrderLineRequest, SuggestedPriceView } from '@api/generated';
import { MAX_NUMBER } from '@core/documents';
import { SessionStore } from '@core/session';
import { decimalRange } from '@shared/forms';
import { ItemUnitsStore } from '@shared/lookups';
import type { MepPastedLine } from '@ui';
import { catchError, filter, map, merge, Observable, of, Subject, switchMap } from 'rxjs';

type LineField = 'itemId' | 'uomId' | 'quantity' | 'unitPrice' | 'discountPercent';
export type PricedLineForm = FormGroup<Record<LineField, FormControl<string | null>>>;

/** Điều kiện chung của các dòng để tra giá. */
export interface PriceTerms {
  customerId: string | null;
  docDate: string | null;
}

/**
 * Tạo dòng hàng của báo giá, đơn bán và điền sẵn đơn vị tính, đơn giá khi người dùng chọn mặt hàng. Cấp ở component của form.
 *
 * Đơn giá người dùng đã gõ thì không bao giờ bị thay. Đổi khách hàng hay ngày chứng từ thì chỉ tra lại các dòng mà chính form này đã điền;
 * dòng đã lưu giữ giá cũ cho tới khi đổi mặt hàng hoặc đơn vị tính. Không tra được giá thì để trống: lõi lấy theo bảng giá lúc
 * lưu, không có thì báo ở đúng ô.
 */
@Injectable()
export class PricedLines {
  private readonly api = inject(ApiClient);
  private readonly units = inject(ItemUnitsStore);
  private readonly destroyRef = inject(DestroyRef);
  private readonly canPrice = inject(SessionStore).can('sales.price-list:read');
  private readonly termsChanged = new Subject<void>();
  private terms: PriceTerms = { customerId: null, docDate: null };

  /** Khách hàng hoặc ngày chứng từ đổi. */
  setTerms(terms: PriceTerms): void {
    if (terms.customerId !== this.terms.customerId || terms.docDate !== this.terms.docDate) {
      this.terms = terms;
      this.termsChanged.next();
    }
  }

  /** Dòng dán từ bảng tính. Đơn giá đã dán là của người dùng: không bị thay khi đổi khách hàng. */
  pasted({ itemId, uomId, values }: MepPastedLine): PricedLineForm {
    const form = this.create({
      itemId,
      uomId,
      quantity: values['quantity'] ?? null,
      unitPrice: values['unitPrice'] ?? null,
      discountPercent: values['discountPercent'] ?? null,
    });
    if (form.controls.unitPrice.value !== null) {
      form.controls.unitPrice.markAsDirty();
    }
    return form;
  }

  create(line?: Readonly<Record<LineField, string | null>>): PricedLineForm {
    const form: PricedLineForm = new FormGroup({
      itemId: new FormControl(line?.itemId ?? null, Validators.required),
      uomId: new FormControl(line?.uomId ?? null, Validators.required),
      quantity: new FormControl(line?.quantity ?? null, [Validators.required, decimalRange('0.0001', MAX_NUMBER)]),
      unitPrice: new FormControl(line?.unitPrice ?? null, decimalRange('0', MAX_NUMBER)),
      discountPercent: new FormControl(line?.discountPercent ?? null, decimalRange('0', '100')),
    });
    const { itemId, uomId, unitPrice } = form.controls;
    let filled = false;

    this.units.follow(itemId, uomId);
    merge(uomId.valueChanges, this.termsChanged.pipe(filter(() => filled)))
      .pipe(
        filter(() => unitPrice.pristine),
        switchMap(() => this.suggest(itemId.value, uomId.value)),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((price) => {
        if (unitPrice.pristine) {
          filled = true;
          unitPrice.reset(price);
        }
      });
    return form;
  }

  private suggest(itemId: string | null, uomId: string | null): Observable<string | null> {
    const { customerId, docDate } = this.terms;
    if (!this.canPrice || itemId === null || uomId === null || docDate === null) {
      return of(null);
    }
    return this.api
      .get<OperationData, { 200: SuggestedPriceView }>({
        url: '/api/price-lists/suggested-price',
        query: { itemId, uomId, date: docDate, ...(customerId === null ? {} : { customerId }) },
      })
      .pipe(
        map(({ unitPrice }) => unitPrice),
        catchError(() => of(null)),
      );
  }
}

/** Dòng người dùng chưa điền gì (thường là dòng cuối, do `Enter` thêm ra). */
export function isBlankLine({ value }: PricedLineForm): boolean {
  return !value.itemId && !value.quantity && !value.unitPrice && !value.discountPercent;
}

export function lineRequest(line: PricedLineForm): SalesOrderLineRequest {
  const { itemId, uomId, quantity, unitPrice, discountPercent } = line.getRawValue();
  return { itemId: itemId ?? '', uomId: uomId ?? '', quantity: quantity ?? '', unitPrice, discountPercent };
}
