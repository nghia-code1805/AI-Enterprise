import Aura from '@primeuix/themes/aura';
import { definePreset } from '@primeuix/themes';

/**
 * Giao diện của MEP: preset Aura của PrimeNG với ba chỉnh sửa (quyết định 9 của ADR 0018).
 *
 * - Màu chủ đạo `blue` (Aura mặc định là `emerald`).
 * - Bo góc nhỏ hơn (ứng dụng nghiệp vụ dày đặc dữ liệu, không cần góc tròn lớn).
 * - Bảng dữ liệu đặc hơn: đệm ô nhỏ lại để một màn hình chứa được nhiều dòng chứng từ.
 *
 * Không có chế độ tối (`darkModeSelector: false` ở `provideMepUi`), nên không khai báo bảng màu `dark`.
 */
export const MepPreset = definePreset(Aura, {
  primitive: {
    borderRadius: {
      none: '0',
      xs: '2px',
      sm: '3px',
      md: '4px',
      lg: '6px',
      xl: '8px',
    },
  },
  semantic: {
    primary: {
      50: '{blue.50}',
      100: '{blue.100}',
      200: '{blue.200}',
      300: '{blue.300}',
      400: '{blue.400}',
      500: '{blue.500}',
      600: '{blue.600}',
      700: '{blue.700}',
      800: '{blue.800}',
      900: '{blue.900}',
      950: '{blue.950}',
    },
  },
  components: {
    datatable: {
      headerCell: { padding: '0.5rem 0.75rem' },
      bodyCell: { padding: '0.375rem 0.75rem' },
      footerCell: { padding: '0.5rem 0.75rem' },
    },
  },
});
