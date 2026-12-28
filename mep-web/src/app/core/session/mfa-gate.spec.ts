import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Notifier, Question, QuestionAnswer } from '@shared/notify/notifier';
import { of } from 'rxjs';
import { AuthService, NOW_MS } from '../auth/auth.service';
import { MfaGate } from './mfa-gate';
import { SessionStore } from './session.store';

const NOW = Date.parse('2026-12-28T03:00:00Z');
const CODE = 'masterdata.customer-bank-account:update';

describe('MfaGate', () => {
  const stepUp = vi.fn();
  const ask = vi.fn<(question: Question) => unknown>();

  function gate(validUntil: string | null, answer: QuestionAnswer | null = null, permissions = [CODE]): MfaGate {
    stepUp.mockClear();
    ask.mockReset();
    ask.mockReturnValue(of(answer));
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: NOW_MS, useValue: () => NOW },
        { provide: SessionStore, useValue: { me: signal({ mfa: { permissions, validUntil, acrValues: 'mep-mfa' } }) } },
        { provide: AuthService, useValue: { stepUp } },
        { provide: Notifier, useValue: { ask } },
      ],
    });
    return TestBed.inject(MfaGate);
  }

  it('quyền không cần hai lớp, hoặc còn hạn dài: mở ngay, không hỏi', async () => {
    expect(await gate(null, null, []).ensure(CODE)).toBe(true);
    TestBed.resetTestingModule();
    expect(await gate('2026-12-28T03:06:00Z').ensure(CODE)).toBe(true);
    expect(ask).not.toHaveBeenCalled();
  });

  it('chưa xác thực và từ chối: không mở, không chuyển trang', async () => {
    expect(await gate(null).ensure(CODE)).toBe(false);
    expect(ask).toHaveBeenCalledOnce();
    expect(stepUp).not.toHaveBeenCalled();
  });

  it('đồng ý thì xin đúng mức của lõi và buộc xác thực mới', async () => {
    expect(await gate(null, { comment: null }).ensure(CODE)).toBe(false);
    expect(stepUp).toHaveBeenCalledWith('/', 'mep-mfa', 60);
  });

  it('require hỏi dù mã quyền không nói cần hai lớp (duyệt phiếu đảo, duyệt bằng ngoại lệ)', async () => {
    expect(await gate(null, null, []).require()).toBe(false);
    expect(ask).toHaveBeenCalledOnce();
    TestBed.resetTestingModule();
    expect(await gate('2026-12-28T03:06:00Z', null, []).require()).toBe(true);
  });

  it('sắp hết hạn: vẫn chọn làm tiếp được', async () => {
    expect(await gate('2026-12-28T03:02:00Z').ensure(CODE)).toBe(true);
    expect(ask.mock.calls[0]?.[0].rejectLabel).toContain('Làm tiếp');
  });
});
