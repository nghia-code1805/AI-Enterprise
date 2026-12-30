import { TestBed } from '@angular/core/testing';
import { MepLinePager } from './mep-line-pager';

describe('MepLinePager', () => {
  async function render(page: number, total: number) {
    const fixture = TestBed.createComponent(MepLinePager);
    fixture.componentRef.setInput('page', page);
    fixture.componentRef.setInput('size', 100);
    fixture.componentRef.setInput('total', total);
    const moved: number[] = [];
    fixture.componentInstance.pageChange.subscribe((to) => moved.push(to));
    await fixture.whenStable();
    const host = fixture.nativeElement as HTMLElement;
    return { moved, host, buttons: Array.from(host.querySelectorAll('button')) };
  }

  it('trang cuối: nói dòng nào trong bao nhiêu, chỉ lùi được', async () => {
    const { moved, host, buttons } = await render(1, 150);
    expect(host.querySelector('[role="status"]')?.textContent).toBe('Trang 2/2, dòng 101–150 trong 150');
    expect(buttons.map(({ disabled }) => disabled)).toEqual([false, true]);
    buttons[0]?.click();
    expect(moved).toEqual([0]);
  });

  it('vừa một trang thì không hiện', async () => {
    expect((await render(0, 100)).buttons).toHaveLength(0);
  });
});
