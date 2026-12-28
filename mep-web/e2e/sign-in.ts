import { expect, type Browser, type Page } from '@playwright/test';

/** Mỗi người một phiên trình duyệt riêng, như hai người ngồi hai máy. Mật khẩu trùng tên đăng nhập (chỉ ở stack thử). */
export async function signIn(browser: Browser, user: string, path: string): Promise<Page> {
  const page = await (await browser.newContext()).newPage();
  await page.goto(path);
  await page.locator('#username').fill(user);
  await page.locator('#password').fill(user);
  await page.locator('#kc-login').click();
  await expect(page.getByTestId('user-name')).toBeVisible();
  return page;
}
