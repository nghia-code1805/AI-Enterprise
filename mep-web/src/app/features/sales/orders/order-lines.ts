import { DestroyRef, inject, Injectable } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, Validators } from '@angular/forms';
import { ApiClient, OperationData } from '@api/api-client';
import type { SalesOrderLineRequest, SalesOrderLineView, SuggestedPriceView } from '@api/generated';
import { SessionStore } from '@core/session';
import { decimalRange } from '@shared/forms';
import { ItemUnitsStore } from '@shared/lookups';
import { catchError, distinctUntilChanged, filter, map, merge, Observable, of, Subject, switchMap } from 'rxjs';

type LineField = 'itemId' | 'uomId' | 'quantity' | 'unitPrice' | 'discountPercent';
export type OrderLineForm = FormGroup<Record<LineField, FormControl<string | null>>>;

/** Giới hạn của cột `numeric(19,4)`; đủ xa số thật để không ai chạm tới. */
const MAX = '999999999999999';

/** Điều kiện chung của các dòng để tra giá. */
export interface PriceTerms {
  customerId: string | null;
  docDate: string | null;
}

/**
 * Tạo dòng hàng và điền sẵn đơn vị tính, đơn giá khi người dùng chọn mặt hàng. Cấp ở component của form.
 *
 * Đơn giá người dùng đã gõ thì không bao giờ bị thay. Đổi khách hàng hay ngày đơn thì chỉ tra lại các dòng mà chính form này đã điền;
 * dòng của đơn đã lưu giữ giá cũ cho tới khi đổi mặt hàng hoặc đơn vị tính. Không tra được giá thì để trống: lõi lấy theo bảng giá lúc
 * lưu, không có thì báo ở đúng ô.
 */
@Injectable()
export class OrderLines {
  private readonly api = inject(ApiClient);
  private readonly units = inject(ItemUnitsStore);
  private readonly destroyRef = inject(DestroyRef);
  private readonly canPrice = inject(SessionStore).can('sales.price-list:read');
  private readonly termsChanged = new Subject<void>();
  private terms: PriceTerms = { customerId: null, docDate: null };

  /** Khách hàng hoặc ngày đơn đổi. */
  setTerms(terms: PriceTerms): void {
    if (terms.customerId !== this.terms.customerId || terms.docDate !== this.terms.docDate) {
      this.terms = terms;
      this.termsChanged.next();
    }
  }

  create(line?: SalesOrderLineView): OrderLineForm {
    const form: OrderLineForm = new FormGroup({
      itemId: new FormControl(line?.itemId ?? null, Validators.required),
      uomId: new FormControl(line?.uomId ?? null, Validators.required),
      quantity: new FormControl(line?.quantity ?? null, [Validators.required, decimalRange('0.0001', MAX)]),
      unitPrice: new FormControl(line?.unitPrice ?? null, decimalRange('0', MAX)),
      discountPercent: new FormControl(line?.discountPercent ?? null, decimalRange('0', '100')),
    });
    const { itemId, uomId, unitPrice } = form.controls;
    let filled = false;

    // Chỉ để có danh sách đơn vị tính cho dòng đã lưu.
    if (line !== undefined) {
      this.units.load(line.itemId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe();
    }
    itemId.valueChanges
      .pipe(
        distinctUntilChanged(),
        switchMap((id) => (id === null ? of(null) : this.units.load(id))),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((units) => uomId.reset(units?.baseUomId ?? null));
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
export function isBlankLine({ value }: OrderLineForm): boolean {
  return !value.itemId && !value.quantity && !value.unitPrice && !value.discountPercent;
}

export function lineRequest(line: OrderLineForm): SalesOrderLineRequest {
  const { itemId, uomId, quantity, unitPrice, discountPercent } = line.getRawValue();
  return { itemId: itemId ?? '', uomId: uomId ?? '', quantity: quantity ?? '', unitPrice, discountPercent };
}
