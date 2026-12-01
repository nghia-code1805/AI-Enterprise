import { bootstrapApplication } from '@angular/platform-browser';
import { appConfig } from './app/app.config';
import { App } from './app/app';
import { AppConfig, loadAppConfig, provideAppConfig } from './app/core/config/app-config';
import { renderStartupError } from './app/core/config/startup-error';

async function start(): Promise<void> {
  let config: AppConfig;
  try {
    config = await loadAppConfig();
  } catch (error) {
    // Thông điệp lỗi do chính ứng dụng dựng (tiếng Việt, không kèm thân phản hồi); màn hình chỉ hiện thông báo tĩnh.
    console.error(error instanceof Error ? error.message : 'Không tải được cấu hình chạy.');
    renderStartupError(document);
    return;
  }
  try {
    await bootstrapApplication(App, { ...appConfig, providers: [...appConfig.providers, provideAppConfig(config)] });
  } catch (error) {
    console.error(error);
  }
}

void start();
