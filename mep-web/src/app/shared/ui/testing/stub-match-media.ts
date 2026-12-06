/**
 * Chỉ dùng trong spec của `shared/ui`: các hàm giả cho chỗ jsdom thiếu mà PrimeNG gọi. Mỗi hàm trả hàm khôi phục.
 */

/**
 * jsdom không có `window.matchMedia`, còn lớp phủ (overlay) của PrimeNG gọi nó khi dựng danh sách gợi ý. Gắn bản giả
 * luôn trả "không khớp" (giao diện không dùng media query khi test).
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

/** jsdom không có `Element.scrollIntoView`; danh sách gợi ý của PrimeNG gọi nó khi có mục đang chọn. */
export function stubScrollIntoView(): () => void {
  const original = Element.prototype.scrollIntoView as typeof Element.prototype.scrollIntoView | undefined;
  Element.prototype.scrollIntoView = () => undefined;
  return () => {
    if (original) {
      Element.prototype.scrollIntoView = original;
    } else {
      delete (Element.prototype as { scrollIntoView?: unknown }).scrollIntoView;
    }
  };
}
