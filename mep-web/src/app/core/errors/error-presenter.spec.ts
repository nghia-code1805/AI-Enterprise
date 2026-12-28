import { TestBed } from '@angular/core/testing';
import { Observable, of } from 'rxjs';
import { ErrorNotice, InfoNotice, Notifier, QuestionAnswer } from '@shared/notify/notifier';
import { HttpErrorResponse } from '@angular/common/http';
import { IdempotentCommand } from '../http/idempotency';
import { ApiError, toApiError } from './api-error';
import { ErrorPresenter } from './error-presenter';
import { UnauthorizedCoordinator } from './unauthorized-coordinator';

class FakeNotifier extends Notifier {
  readonly errors: ErrorNotice[] = [];
  readonly infos: InfoNotice[] = [];
  readonly conflicts: { detail: string; traceId?: string }[] = [];
  conflictAnswer: 'reload' | 'cancel' = 'reload';

  override error(notice: ErrorNotice): void {
    this.errors.push(notice);
  }

  override info(notice: InfoNotice): void {
    this.infos.push(notice);
  }

  override confirmConflict(notice: { detail: string; traceId?: string }): Observable<'reload' | 'cancel'> {
    this.conflicts.push(notice);
    return of(this.conflictAnswer);
  }

  override ask(): Observable<QuestionAnswer | null> {
    return of(null);
  }
}

const TRACE = '4bf92f3577b34da6a3ce929d0e0e4736';

function apiError(status: number, code: string, detail = 'Câu chi tiết của máy chủ.', traceId: string | null = TRACE) {
  return new ApiError({ status, code, title: 'Tiêu đề của mã', detail, ...(traceId === null ? {} : { traceId }) });
}

describe('ErrorPresenter', () => {
  let notifier: FakeNotifier;
  let presenter: ErrorPresenter;
  const stepUp = vi.fn();

  beforeEach(() => {
    notifier = new FakeNotifier();
    stepUp.mockClear();
    TestBed.configureTestingModule({
      providers: [
        { provide: Notifier, useValue: notifier },
        { provide: UnauthorizedCoordinator, useValue: { stepUp } },
      ],
    });
    presenter = TestBed.inject(ErrorPresenter);
  });

  it('MEP-PLT-MFA-REQUIRED: thông báo có nút Xác thực, bấm thì đăng nhập lại với acr_values và max_age của lỗi', () => {
    const error = new ApiError({
      status: 401,
      code: 'MEP-PLT-MFA-REQUIRED',
      title: 'Cần xác thực hai lớp',
      detail: 'Chi tiết.',
      traceId: TRACE,
      acrValues: 'mep-mfa',
      maxAge: 900,
    });
    presenter.present(error);
    expect(notifier.errors).toHaveLength(1);
    const notice = notifier.errors[0] as ErrorNotice;
    expect(notice.traceId).toBe(TRACE);
    expect(notice.actions?.map((action) => action.label)).toEqual(['Xác thực']);
    notice.actions?.[0]?.run();
    expect(stepUp).toHaveBeenCalledWith('mep-mfa', 900);
  });

  it('MEP-PLT-MFA-REQUIRED thiếu acr_values hoặc max_age: vẫn báo, không có nút (không đoán mức xác thực)', () => {
    presenter.present(apiError(401, 'MEP-PLT-MFA-REQUIRED'));
    expect((notifier.errors[0] as ErrorNotice).actions).toBeUndefined();
  });

  it('MEP-API-CONFLICT: hỏi xác nhận rồi gọi reload khi người dùng chọn tải lại', () => {
    const reload = vi.fn();
    presenter.present(apiError(409, 'MEP-API-CONFLICT'), { reload });
    expect(notifier.conflicts).toEqual([{ detail: 'Câu chi tiết của máy chủ.', traceId: TRACE }]);
    expect(reload).toHaveBeenCalledTimes(1);
    expect(notifier.errors).toEqual([]);
  });

  it('MEP-API-CONFLICT: người dùng huỷ thì không tải lại, và không tự ghi đè', () => {
    notifier.conflictAnswer = 'cancel';
    const reload = vi.fn();
    presenter.present(apiError(409, 'MEP-API-CONFLICT'), { reload });
    expect(reload).not.toHaveBeenCalled();
  });

  it('MEP-API-CONFLICT không có reload: vẫn hỏi, không lỗi', () => {
    expect(() => presenter.present(apiError(409, 'MEP-API-CONFLICT'))).not.toThrow();
    expect(notifier.conflicts).toHaveLength(1);
  });

  it('MEP-API-INTERNAL: thông báo lỗi kèm traceId', () => {
    presenter.present(apiError(500, 'MEP-API-INTERNAL', 'Lỗi hệ thống, thử lại sau.'));
    expect(notifier.errors).toHaveLength(1);
    expect(notifier.errors[0]?.traceId).toBe(TRACE);
    expect(notifier.errors[0]?.detail).toBe('Lỗi hệ thống, thử lại sau.');
  });

  it('MEP-PLT-SELF-APPROVAL: nói cần người khác duyệt', () => {
    presenter.present(apiError(403, 'MEP-PLT-SELF-APPROVAL'));
    expect(notifier.errors[0]?.detail).toMatch(/người khác duyệt/i);
    expect(notifier.errors[0]?.traceId).toBe(TRACE);
  });

  it('MEP-API-FORBIDDEN: báo không có quyền, không đăng nhập lại', () => {
    presenter.present(apiError(403, 'MEP-API-FORBIDDEN'));
    expect(notifier.errors[0]?.detail).toMatch(/không có quyền/i);
  });

  it('MEP-API-UNAUTHENTICATED: thông tin đang chuyển sang đăng nhập, không phải lỗi', () => {
    presenter.present(apiError(401, 'MEP-API-UNAUTHENTICATED'));
    expect(notifier.infos).toHaveLength(1);
    expect(notifier.errors).toEqual([]);
  });

  it('MEP-API-NOT-FOUND: báo không tìm thấy', () => {
    presenter.present(apiError(404, 'MEP-API-NOT-FOUND'));
    expect(notifier.errors[0]?.title).toMatch(/không tìm thấy/i);
  });

  it('MEP-API-VALIDATION: hiện tóm tắt (các ô do applyFieldErrors lo), kèm traceId', () => {
    presenter.present(apiError(400, 'MEP-API-VALIDATION', 'Dữ liệu gửi lên có 2 lỗi.'));
    expect(notifier.errors[0]?.detail).toBe('Dữ liệu gửi lên có 2 lỗi.');
    expect(notifier.errors[0]?.traceId).toBe(TRACE);
  });

  it('POST nhận HTML 504 của proxy: hiện nút Thử lại, bấm gửi lại CÙNG khóa (không execute, không khóa mới)', () => {
    const sent: string[] = [];
    let n = 0;
    const command = new IdempotentCommand(
      (key) => {
        sent.push(key);
        return of('ok');
      },
      { keyGenerator: () => `key-${(n += 1)}` },
    );
    command.execute().subscribe();
    const gateway = toApiError(
      new HttpErrorResponse({ status: 504, statusText: 'Gateway Timeout', error: '<html>504</html>' }),
    );
    presenter.present(gateway, { retry: () => command.retry().subscribe() });
    const action = notifier.errors[0]?.actions?.[0];
    expect(action?.label).toBe('Thử lại');
    action?.run();
    expect(sent).toEqual(['key-1', 'key-1']);
  });

  it.each([502, 503, 504])('HTML %i của proxy không có retry: vẫn báo lỗi, không nút', (status) => {
    presenter.present(toApiError(new HttpErrorResponse({ status, statusText: 'x', error: '<html>x</html>' })));
    expect(notifier.errors).toHaveLength(1);
    expect(notifier.errors[0]?.actions ?? []).toEqual([]);
    expect(notifier.errors[0]?.detail).not.toContain('<');
  });

  it('MEP-WEB-NETWORK: tiêu đề nói không kết nối được, không phải "đang bận"', () => {
    presenter.present(apiError(0, 'MEP-WEB-NETWORK', 'Không kết nối được tới máy chủ.', null));
    expect(notifier.errors[0]?.title).toMatch(/không kết nối/i);
    expect(notifier.errors[0]?.title).not.toMatch(/bận/i);
  });

  it('MEP-API-BUSY: tiêu đề vẫn là hệ thống đang bận', () => {
    presenter.present(apiError(503, 'MEP-API-BUSY'));
    expect(notifier.errors[0]?.title).toMatch(/bận/i);
  });

  it('MEP-API-BUSY: có nút Thử lại gọi retry khi truyền retry', () => {
    const retry = vi.fn();
    presenter.present(apiError(503, 'MEP-API-BUSY'), { retry });
    const action = notifier.errors[0]?.actions?.[0];
    expect(action?.label).toBe('Thử lại');
    action?.run();
    expect(retry).toHaveBeenCalledTimes(1);
  });

  it('MEP-API-BUSY không truyền retry: không có nút', () => {
    presenter.present(apiError(503, 'MEP-API-BUSY'));
    expect(notifier.errors[0]?.actions ?? []).toEqual([]);
  });

  it('MEP-API-IDEMPOTENCY-IN-PROGRESS: có nút Thử lại (cùng khóa do người gọi giữ)', () => {
    const retry = vi.fn();
    presenter.present(apiError(409, 'MEP-API-IDEMPOTENCY-IN-PROGRESS'), { retry });
    notifier.errors[0]?.actions?.[0]?.run();
    expect(retry).toHaveBeenCalledTimes(1);
  });

  it('MEP-WEB-NETWORK: có nút Thử lại', () => {
    const retry = vi.fn();
    presenter.present(apiError(0, 'MEP-WEB-NETWORK', 'Không kết nối được.', null), { retry });
    expect(notifier.errors[0]?.actions?.[0]?.label).toBe('Thử lại');
  });

  it('MEP-PLT-DOCUMENT-INVALID-STATE: có nút Tải lại chứng từ gọi reload', () => {
    const reload = vi.fn();
    presenter.present(apiError(409, 'MEP-PLT-DOCUMENT-INVALID-STATE'), { reload });
    const action = notifier.errors[0]?.actions?.[0];
    expect(action?.label).toMatch(/tải lại/i);
    action?.run();
    expect(reload).toHaveBeenCalledTimes(1);
  });

  it('MEP-PLT-NUMBERING-UNAVAILABLE: nói thử lại sau và báo quản trị kèm traceId', () => {
    presenter.present(apiError(503, 'MEP-PLT-NUMBERING-UNAVAILABLE'));
    expect(notifier.errors[0]?.detail).toMatch(/số chứng từ/i);
    expect(notifier.errors[0]?.traceId).toBe(TRACE);
  });

  it.each([
    'MEP-API-MALFORMED-BODY',
    'MEP-API-INVALID-PARAMETER',
    'MEP-API-IDEMPOTENCY-KEY-INVALID',
    'MEP-API-IDEMPOTENCY-KEY-REUSED',
    'MEP-API-PRECONDITION-REQUIRED',
  ])('%s là lỗi lập trình: câu chung của giao diện (không lộ detail kỹ thuật), kèm traceId', (code) => {
    presenter.present(apiError(400, code, 'Chi tiết kỹ thuật không nên hiện.'));
    expect(notifier.errors[0]?.detail).not.toContain('Chi tiết kỹ thuật');
    expect(notifier.errors[0]?.detail).toMatch(/lỗi/i);
    expect(notifier.errors[0]?.traceId).toBe(TRACE);
  });

  it('mã lạ 4xx: hiện detail của máy chủ', () => {
    presenter.present(apiError(422, 'MEP-SAL-CREDIT-LIMIT-EXCEEDED', 'Vượt hạn mức công nợ.'));
    expect(notifier.errors[0]?.detail).toBe('Vượt hạn mức công nợ.');
  });

  it('mã lạ 5xx: câu chung, không hiện detail, vẫn kèm traceId', () => {
    presenter.present(apiError(500, 'MEP-XYZ-LA', 'Chi tiết nội bộ.'));
    expect(notifier.errors[0]?.detail).not.toContain('Chi tiết nội bộ');
    expect(notifier.errors[0]?.traceId).toBe(TRACE);
  });

  it('lỗi không có traceId (mất mạng): thông báo vẫn hiện, traceId undefined', () => {
    presenter.present(apiError(0, 'MEP-WEB-NETWORK', 'Mất mạng.', null));
    expect(notifier.errors[0]?.traceId).toBeUndefined();
  });

  it('detail được chuyển nguyên là văn bản thuần, không bị bọc hay biến đổi thành HTML', () => {
    const detail = '<img src=x onerror=alert(1)> & "x"';
    presenter.present(apiError(409, 'MEP-API-DATA-INTEGRITY', detail));
    expect(notifier.errors[0]?.detail).toBe(detail);
  });

  it('SILENT_ERRORS (error.silent): không thông báo gì, kể cả hỏi xung đột', () => {
    const silent = new ApiError({ status: 409, code: 'MEP-API-CONFLICT', title: 't', detail: 'd', silent: true });
    const reload = vi.fn();
    presenter.present(silent, { reload });
    expect(notifier.errors).toEqual([]);
    expect(notifier.infos).toEqual([]);
    expect(notifier.conflicts).toEqual([]);
    expect(reload).not.toHaveBeenCalled();
  });

  it('giá trị không phải ApiError (ngoại lệ lạ): câu chung, không lộ message gốc', () => {
    presenter.present(new Error('SELECT * FROM secrets'));
    presenter.present('<b>x</b>');
    presenter.present(null);
    expect(notifier.errors).toHaveLength(3);
    for (const notice of notifier.errors) {
      expect(notice.detail).not.toContain('SELECT');
      expect(notice.detail).not.toContain('<b>');
    }
  });
});
