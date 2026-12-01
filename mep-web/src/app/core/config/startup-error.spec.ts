import { renderStartupError, STARTUP_ERROR_MESSAGE } from './startup-error';

describe('renderStartupError', () => {
  it('thay nội dung body bằng thông báo tiếng Việt tĩnh, dạng văn bản (không phải HTML)', () => {
    document.body.innerHTML = '<mep-root></mep-root>';
    renderStartupError(document);
    expect(document.body.children).toHaveLength(1);
    const notice = document.body.firstElementChild as HTMLElement;
    expect(notice.getAttribute('role')).toBe('alert');
    expect(notice.textContent).toBe(STARTUP_ERROR_MESSAGE);
    expect(notice.children).toHaveLength(0);
    expect(STARTUP_ERROR_MESSAGE).toMatch(/Không khởi động được/);
  });
});
