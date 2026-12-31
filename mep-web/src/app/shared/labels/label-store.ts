import { inject, Injectable, Signal, signal, WritableSignal } from '@angular/core';
import { ApiClient } from '@api/api-client';
import type { EntityLabel, EntityLabelsData, EntityLabelsResponses } from '@api/generated';
import { defer, Observable, of, Subject, take } from 'rxjs';

/** Các loại tra được ở `GET /api/labels/{loại}` (ADR 0072). */
export type LabelKind =
  | 'USER'
  | 'ROLE'
  | 'ORG_UNIT'
  | 'UOM'
  | 'WAREHOUSE'
  | 'LOCATION'
  | 'ITEM'
  | 'CUSTOMER'
  | 'SUPPLIER'
  | 'EMPLOYEE'
  | 'DOCUMENT'
  | 'FIXED_ASSET'
  | 'DEFERRED_EXPENSE';

/** `undefined`: đang tra; `null`: không có, hoặc tra lỗi. */
export type LabelLookup = EntityLabel | null | undefined;

/** Lõi nhận tối đa chừng này id một lần. */
const MAX_IDS = 100;
/** Quá chừng này thì tra lại khi có màn hình cần: tên có thể đã được sửa. */
const FRESH_MS = 5 * 60_000;

interface Entry {
  readonly value: WritableSignal<LabelLookup>;
  /** Lúc hỏi gần nhất (ms); 0 là phải hỏi lại. */
  askedAt: number;
  /** Phát mỗi khi có câu trả lời. */
  readonly answered: Subject<EntityLabel | null>;
}

/**
 * Mã và tên của những id mà API trả về (`createdBy`, `customerId`…), dùng chung cả ứng dụng. Các ô cùng xuất hiện một lúc được gộp
 * thành một request cho mỗi loại, nên bảng 50 dòng không sinh ra 50 request. Tra lỗi thì hiện như không có tên, và lần cần kế tiếp
 * hỏi lại; không hiện thông báo lỗi vì thiếu một cái tên không chặn việc đang làm.
 */
@Injectable({ providedIn: 'root' })
export class LabelStore {
  private readonly api = inject(ApiClient);
  private readonly entries = new Map<string, Entry>();
  private readonly queue = new Map<LabelKind, Set<string>>();
  private scheduled = false;

  /** Tên hiện có của một id. Không tự gọi lõi: gọi `request` để tra. */
  label(kind: LabelKind, id: string): Signal<LabelLookup> {
    return this.entry(kind, id).value.asReadonly();
  }

  /** Bảo đảm id này được tra; đã có và còn mới thì không làm gì. */
  request(kind: LabelKind, id: string): void {
    const entry = this.entry(kind, id);
    const now = Date.now();
    if (now - entry.askedAt < FRESH_MS) {
      return;
    }
    entry.askedAt = now;
    let ids = this.queue.get(kind);
    if (ids === undefined) {
      ids = new Set();
      this.queue.set(kind, ids);
    }
    ids.add(id);
    if (!this.scheduled) {
      this.scheduled = true;
      setTimeout(() => this.flush());
    }
  }

  /** Tên của một id, phát một lần: tên đang có, hoặc câu trả lời của lần tra (gộp với các ô khác cùng hỏi). */
  find(kind: LabelKind, id: string): Observable<EntityLabel | null> {
    return defer(() => {
      this.request(kind, id);
      const { value, answered } = this.entry(kind, id);
      const known = value();
      return known === undefined ? answered.pipe(take(1)) : of(known);
    });
  }

  private entry(kind: LabelKind, id: string): Entry {
    const key = `${kind}:${id}`;
    let entry = this.entries.get(key);
    if (entry === undefined) {
      entry = { value: signal<LabelLookup>(undefined), askedAt: 0, answered: new Subject() };
      this.entries.set(key, entry);
    }
    return entry;
  }

  private flush(): void {
    this.scheduled = false;
    for (const [kind, ids] of this.queue) {
      const all = [...ids];
      for (let start = 0; start < all.length; start += MAX_IDS) {
        this.fetch(kind, all.slice(start, start + MAX_IDS));
      }
    }
    this.queue.clear();
  }

  private fetch(kind: LabelKind, ids: string[]): void {
    this.api
      .get<EntityLabelsData, EntityLabelsResponses>({ url: '/api/labels/{kind}', path: { kind }, query: { ids } })
      .subscribe({
        next: (labels) => {
          const byId = new Map(labels.map((label) => [label.id, label]));
          for (const id of ids) {
            const entry = this.entry(kind, id);
            const label = byId.get(id) ?? null;
            if (kind === 'DOCUMENT' && label?.code === null) {
              // Chứng từ chưa có số sẽ có số lúc duyệt xong: lần cần kế tiếp hỏi lại.
              entry.askedAt = 0;
            }
            this.answer(entry, label);
          }
        },
        error: () => {
          for (const id of ids) {
            const entry = this.entry(kind, id);
            entry.askedAt = 0;
            // Tên cũ (nếu có) vẫn hơn là không có gì.
            this.answer(entry, entry.value() ?? null);
          }
        },
      });
  }

  private answer({ value, answered }: Entry, label: EntityLabel | null): void {
    value.set(label);
    answered.next(label);
  }
}
