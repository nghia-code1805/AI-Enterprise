import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { MepCanDirective } from './can.directive';
import { PERMISSIONS } from './permissions.token';

@Component({
  selector: 'mep-test-host',
  imports: [MepCanDirective],
  template: `
    <p *mepCan="code(); else noAccess" data-testid="allowed">được phép</p>
    <ng-template #noAccess><p data-testid="denied">không được phép</p></ng-template>
  `,
})
class HostComponent {
  readonly code = signal('sales.order:read');
}

@Component({
  selector: 'mep-test-no-else-host',
  imports: [MepCanDirective],
  template: `<p *mepCan="'sales.order:approve'" data-testid="allowed">được phép</p>`,
})
class NoElseHostComponent {}

describe('*mepCan', () => {
  const permissions = signal<ReadonlySet<string>>(new Set());

  beforeEach(() => {
    permissions.set(new Set());
    TestBed.configureTestingModule({ providers: [{ provide: PERMISSIONS, useValue: permissions }] });
  });

  function text(root: HTMLElement, testId: string): string | null {
    return root.querySelector(`[data-testid=${testId}]`)?.textContent ?? null;
  }

  it('có quyền: hiện nội dung, không hiện nhánh else', async () => {
    permissions.set(new Set(['sales.order:read']));
    const fixture = TestBed.createComponent(HostComponent);
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    expect(text(root, 'allowed')).toBe('được phép');
    expect(text(root, 'denied')).toBeNull();
  });

  it('thiếu quyền: ẩn nội dung, hiện nhánh else', async () => {
    const fixture = TestBed.createComponent(HostComponent);
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    expect(text(root, 'allowed')).toBeNull();
    expect(text(root, 'denied')).toBe('không được phép');
  });

  it('thiếu quyền và không có else: không hiện gì', async () => {
    const fixture = TestBed.createComponent(NoElseHostComponent);
    await fixture.whenStable();
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-testid=allowed]')).toBeNull();
  });

  it('đổi tập quyền (signal) thì cập nhật cả hai chiều', async () => {
    const fixture = TestBed.createComponent(HostComponent);
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    expect(text(root, 'allowed')).toBeNull();

    permissions.set(new Set(['sales.order:read']));
    await fixture.whenStable();
    expect(text(root, 'allowed')).toBe('được phép');
    expect(text(root, 'denied')).toBeNull();

    permissions.set(new Set());
    await fixture.whenStable();
    expect(text(root, 'allowed')).toBeNull();
    expect(text(root, 'denied')).toBe('không được phép');
  });

  it('đổi mã quyền (signal) thì cập nhật', async () => {
    permissions.set(new Set(['sales.order:read']));
    const fixture = TestBed.createComponent(HostComponent);
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    expect(text(root, 'allowed')).toBe('được phép');

    fixture.componentInstance.code.set('sales.order:approve');
    await fixture.whenStable();
    expect(text(root, 'allowed')).toBeNull();
    expect(text(root, 'denied')).toBe('không được phép');
  });

  it('không tạo lại view khi tập quyền đổi nhưng kết quả vẫn như cũ', async () => {
    permissions.set(new Set(['sales.order:read']));
    const fixture = TestBed.createComponent(HostComponent);
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    const before = root.querySelector('[data-testid=allowed]');

    permissions.set(new Set(['sales.order:read', 'sales.quote:create']));
    await fixture.whenStable();
    expect(root.querySelector('[data-testid=allowed]')).toBe(before);
  });

  it('không có provider PERMISSIONS thì lỗi to (không mặc định cho phép)', () => {
    TestBed.resetTestingModule();
    expect(() => TestBed.createComponent(NoElseHostComponent)).toThrowError();
  });
});
