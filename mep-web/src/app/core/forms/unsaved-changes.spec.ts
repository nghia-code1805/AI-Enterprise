import { Component, DestroyRef, inject, signal, viewChild } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Notifier } from '@shared/notify/notifier';
import { of } from 'rxjs';
import { UnsavedChanges, unsavedChangesGuard } from './unsaved-changes';

@Component({ selector: 'mep-test-child', template: '' })
class Child {
  dirty = false;
  constructor() {
    inject(UnsavedChanges).track(() => this.dirty, inject(DestroyRef));
  }
}

@Component({
  imports: [Child],
  providers: [UnsavedChanges],
  template: `
    @if (shown()) {
      <mep-test-child />
    }
  `,
})
class Page {
  readonly unsaved = inject(UnsavedChanges);
  readonly child = viewChild(Child);
  readonly shown = signal(true);
}

describe('UnsavedChanges', () => {
  const ask = vi.fn();

  async function render() {
    ask.mockReset();
    TestBed.configureTestingModule({ providers: [{ provide: Notifier, useValue: { ask } }] });
    const fixture = TestBed.createComponent(Page);
    await fixture.whenStable();
    return fixture;
  }

  const closing = (): boolean => {
    const event = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(event);
    return event.defaultPrevented;
  };

  it('không có gì chưa lưu: rời trang ngay, đóng tab không bị hỏi', async () => {
    const page = (await render()).componentInstance;
    await expect(page.unsaved.confirmDiscard()).resolves.toBe(true);
    expect(ask).not.toHaveBeenCalled();
    expect(closing()).toBe(false);
  });

  it('có thay đổi: guard hỏi, và theo câu trả lời', async () => {
    const page = (await render()).componentInstance;
    (page.child() as Child).dirty = true;
    expect(closing()).toBe(true);
    ask.mockReturnValueOnce(of(null)).mockReturnValueOnce(of({ comment: null }));
    const guard = () =>
      TestBed.runInInjectionContext(() => unsavedChangesGuard(page, {} as never, {} as never, {} as never));
    await expect(guard()).resolves.toBe(false);
    await expect(guard()).resolves.toBe(true);
  });

  it('form đóng thì không còn tính; trang đóng thì gỡ khỏi cửa sổ', async () => {
    const fixture = await render();
    const page = fixture.componentInstance;
    (page.child() as Child).dirty = true;
    page.shown.set(false);
    await fixture.whenStable();
    expect(page.unsaved.dirty()).toBe(false);
    page.unsaved.track(() => true, fixture.componentRef.injector.get(DestroyRef));
    fixture.destroy();
    expect(closing()).toBe(false);
  });
});
