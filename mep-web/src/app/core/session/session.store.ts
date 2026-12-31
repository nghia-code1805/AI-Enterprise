import { computed, inject } from '@angular/core';
import { ApiClient } from '@api/api-client';
import type { MeData, MeResponse, MeResponses } from '@api/generated';
import { patchState, signalStore, withComputed, withMethods, withState } from '@ngrx/signals';
import { firstValueFrom } from 'rxjs';

/** `idle`: chưa tải; `loading`: đang gọi `/api/me`; `ready`: có phiên người dùng; `error`: tải lỗi hoặc không dùng được. */
export type SessionStatus = 'idle' | 'loading' | 'ready' | 'error';

interface SessionState {
  me: MeResponse | null;
  status: SessionStatus;
}

const initialState: SessionState = { me: null, status: 'idle' };

const NO_PERMISSIONS: ReadonlySet<string> = new Set<string>();

/**
 * Phiên người dùng của giao diện: danh tính và quyền do `GET /api/me` trả về. Quyền ở đây chỉ để ẩn/khóa thao tác;
 * lõi vẫn kiểm quyền ở mỗi lần gọi.
 *
 * Đóng theo mặc định: chưa tải, đang tải, tải lỗi hay chủ thể không phải người dùng (kind SERVICE, thiếu tenant)
 * thì không có quyền nào.
 */
export const SessionStore = signalStore(
  { providedIn: 'root' },
  withState(initialState),
  withComputed(({ me }) => ({
    /** Mọi mã quyền của người dùng, theo mọi phạm vi (tập `permissions` hợp với các `grants`). */
    permissions: computed<ReadonlySet<string>>(() => {
      const current = me();
      if (current === null) {
        return NO_PERMISSIONS;
      }
      return new Set<string>([...current.permissions, ...current.grants.map((grant) => grant.permission)]);
    }),
    displayName: computed(() => {
      const current = me();
      return current === null ? null : (current.displayName ?? current.name);
    }),
    tenantId: computed(() => me()?.tenantId ?? null),
    /** Tên doanh nghiệp từ `plt.tenant`; `null` khi chưa có (header rơi về mã rút gọn). */
    tenantName: computed(() => me()?.tenantName ?? null),
  })),
  withMethods((store, api = inject(ApiClient)) => {
    // Lần tải đang bay (gộp các lời gọi đồng thời) và "thế hệ" để bỏ kết quả của lần tải bị `clear()` chen ngang.
    let inFlight: Promise<void> | null = null;
    let generation = 0;

    async function fetchMe(startedAt: number): Promise<void> {
      let next: SessionState;
      try {
        const me = await firstValueFrom(api.get<MeData, MeResponses>({ url: '/api/me' }));
        // Giao diện chỉ phục vụ người dùng thuộc một tenant; token dịch vụ hay người dùng không tenant là sai chỗ.
        next = me.kind === 'USER' && me.tenantId !== null ? { me, status: 'ready' } : { me: null, status: 'error' };
      } catch {
        next = { me: null, status: 'error' };
      }
      if (startedAt === generation) {
        patchState(store, next);
      }
    }

    /** Gọi `GET /api/me`. Các lời gọi đồng thời dùng chung một request. Không bao giờ từ chối: lỗi là `status = 'error'`. */
    function load(): Promise<void> {
      if (inFlight !== null) {
        return inFlight;
      }
      patchState(store, { status: 'loading' });
      const request = fetchMe(generation).finally(() => {
        if (inFlight === request) {
          inFlight = null;
        }
      });
      inFlight = request;
      return request;
    }

    return {
      load,

      /** Bảo đảm đã có phiên trước khi quyết định theo quyền: `ready` thì xong ngay, còn lại thì tải (hoặc chờ lần đang tải). */
      ensureLoaded(): Promise<void> {
        return store.status() === 'ready' ? Promise.resolve() : load();
      },

      /** Xóa phiên (đăng xuất) và bỏ kết quả của lần tải đang bay. */
      clear(): void {
        generation += 1;
        inFlight = null;
        patchState(store, initialState);
      },

      can(code: string): boolean {
        return store.permissions().has(code);
      },

      /** Giữ quyền này ở toàn doanh nghiệp, không chỉ ở một đơn vị: số liệu tính trên cả doanh nghiệp đòi vậy (ADR 0074). */
      canEverywhere(code: string): boolean {
        return store.me()?.grants.some((grant) => grant.permission === code && grant.orgUnitId === null) ?? false;
      },

      /** Có ít nhất một quyền có tiền tố `<module>.` (`sales` khớp `sales.order:read`, `sal` thì không). */
      canAnyInModule(module: string): boolean {
        if (module === '') {
          return false;
        }
        const prefix = `${module}.`;
        for (const code of store.permissions()) {
          if (code.startsWith(prefix)) {
            return true;
          }
        }
        return false;
      },
    };
  }),
);
