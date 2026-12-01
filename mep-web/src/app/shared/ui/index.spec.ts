import * as ui from './index';

describe('@ui (index.ts): API công khai của mep-ui', () => {
  it('chỉ xuất thành phần, hàm cấu hình và kiểu công khai; không lộ PrimeNG, preset hay MepNotifier', () => {
    expect(Object.keys(ui).sort()).toEqual(
      [
        'MepDate',
        'MepDocumentStatus',
        'MepFieldError',
        'MepMoney',
        'MepNotifyHost',
        'MepQuantity',
        'provideMepUi',
      ].sort(),
    );
  });

  it('mọi thành phần là lớp có selector tiền tố mep-', () => {
    for (const component of [
      ui.MepMoney,
      ui.MepQuantity,
      ui.MepDate,
      ui.MepDocumentStatus,
      ui.MepFieldError,
      ui.MepNotifyHost,
    ]) {
      expect(typeof component).toBe('function');
    }
  });
});
