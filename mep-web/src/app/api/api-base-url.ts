import { InjectionToken } from '@angular/core';

/**
 * Địa chỉ gốc của lõi (ví dụ `http://localhost:8180`), đọc lúc chạy từ `/config.json`.
 * Không có giá trị mặc định: thiếu cấu hình thì lỗi ngay lúc inject, không gọi nhầm sang origin của giao diện.
 */
export const API_BASE_URL = new InjectionToken<string>('API_BASE_URL');
