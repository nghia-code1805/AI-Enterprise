/**
 * Chỉ dùng trong spec của `shared/ui`: jsdom không có `window.matchMedia`, còn lớp phủ (overlay) của PrimeNG gọi nó
 * khi dựng danh sách gợi ý. Gắn bản giả luôn trả "không khớp" (giao diện không dùng media query khi test) và trả hàm
 * khôi phục.
 */
export function stubMatchMedia(): () => void {
  const original = window.matchMedia as typeof window.matchMedia | undefined;
  window.matchMedia = ((query: string): MediaQueryList =>
    ({
      matches: false,
      media: query,
      onchange: null,
      addEventListener: () => undefined,
      removeEventListener: () => undefined,
      addListener: () => undefined,
      removeListener: () => undefined,
      dispatchEvent: () => false,
    }) as MediaQueryList) as typeof window.matchMedia;
  return () => {
    if (original) {
      window.matchMedia = original;
    } else {
      // jsdom không định nghĩa sẵn: trả về đúng trạng thái ban đầu.
      delete (window as { matchMedia?: unknown }).matchMedia;
    }
  };
}
