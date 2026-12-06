import * as ui from './index';
import * as shell from './shell';

describe('@ui/shell (cổng cho gói đầu)', () => {
  it('chỉ xuất những gì gốc ứng dụng và shell cần lúc khởi động', () => {
    expect(Object.keys(shell).sort()).toEqual(['MepBreadcrumb', 'MepNavMenu', 'MepNotifyHost', 'provideMepUi']);
  });

  it('là tập con của @ui (index.ts): cùng một đối tượng, không bản sao', () => {
    for (const name of Object.keys(shell) as (keyof typeof shell)[]) {
      expect(ui[name]).toBe(shell[name]);
    }
  });
});
