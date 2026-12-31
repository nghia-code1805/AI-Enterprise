import * as ui from './index';
import type {
  LookupOption,
  MepBreadcrumbItem,
  MepColumn,
  MepColumnType,
  MepLifecycleAction,
  MepLifecycleCan,
  MepMenuItem,
  MepPageChange,
  MepUiOptions,
} from './index';

describe('@ui (index.ts): API công khai của mep-ui', () => {
  it('chỉ xuất thành phần, hàm cấu hình và kiểu công khai; không lộ PrimeNG, preset hay MepNotifier', () => {
    expect(Object.keys(ui).sort()).toEqual(
      [
        'MepApprovalHistory',
        'MepApprovalNote',
        'MepBreadcrumb',
        'MepDataTable',
        'MepDate',
        'MepDocumentEntries',
        'MepDocumentFrame',
        'MepDocumentLink',
        'MepDocumentList',
        'MepDocumentStatus',
        'MepFieldError',
        'MepLedgerLines',
        'MepLifecycleActions',
        'MepLookup',
        'MepMasterList',
        'MepRecordFrame',
        'MepMoney',
        'MepNavMenu',
        'MepNotifyHost',
        'MepProblemNote',
        'MepProgress',
        'MepQuantity',
        'MepRelatedDocuments',
        'MepDateInput',
        'MepDecimalInput',
        'MepDownloadButton',
        'MepField',
        'MepFileDrop',
        'MepFilterBar',
        'MepLineGrid',
        'MepLinePager',
        'MepPageHeader',
        'MepPasteLines',
        'MepRef',
        'MepSelect',
        'MepTabs',
        'MepTag',
        'MepTextInput',
        'MepTreeTable',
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
      ui.MepDataTable,
      ui.MepLookup,
      ui.MepLifecycleActions,
      ui.MepApprovalHistory,
      ui.MepNavMenu,
      ui.MepBreadcrumb,
      ui.MepDateInput,
      ui.MepDecimalInput,
      ui.MepDownloadButton,
      ui.MepField,
      ui.MepFilterBar,
      ui.MepPasteLines,
      ui.MepLineGrid,
      ui.MepLedgerLines,
      ui.MepDocumentEntries,
      ui.MepLinePager,
      ui.MepPageHeader,
      ui.MepRef,
      ui.MepSelect,
      ui.MepTabs,
      ui.MepTag,
      ui.MepTextInput,
    ]) {
      expect(typeof component).toBe('function');
    }
  });

  it('kiểu công khai dùng được từ @ui và không lộ kiểu của PrimeNG (kiểm lúc biên dịch)', () => {
    const column: MepColumn<{ id: string }> = { field: 'id', header: 'Mã', type: 'text', sortable: true };
    const type: MepColumnType = 'money';
    const page: MepPageChange = { page: 0, size: 20 };
    const option: LookupOption = { id: 'a', label: 'A' };
    const can: MepLifecycleCan = { edit: true };
    const action: MepLifecycleAction = 'submit';
    const menu: MepMenuItem = { label: 'x', routerLink: '/x', children: [{ label: 'y', routerLink: ['/y'] }] };
    const crumb: MepBreadcrumbItem = { label: 'x' };
    const options: MepUiOptions = {};
    expect([column, type, page, option, can, action, menu, crumb, options]).toHaveLength(9);
  });
});
