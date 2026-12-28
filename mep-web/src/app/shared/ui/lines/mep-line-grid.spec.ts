import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { FormArray, FormControl, FormGroup, Validators } from '@angular/forms';
import { ApiClient } from '@api/api-client';
import { of } from 'rxjs';
import { provideMepUi } from '../provide-mep-ui';
import { quietPrimeLicense } from '../testing/quiet-prime-license';
import { MepLineColumn, MepLineGrid } from './mep-line-grid';

const newLine = (itemId: string | null = null, quantity: string | null = null) =>
  new FormGroup({
    itemId: new FormControl<string | null>(itemId),
    quantity: new FormControl<string | null>(quantity, Validators.required),
    note: new FormControl<string | null>(null),
    uomId: new FormControl<string | null>('u1'),
  });

@Component({
  imports: [MepLineGrid],
  template: `<mep-line-grid
    label="Dòng hàng"
    [lines]="lines"
    [columns]="columns"
    [createLine]="create"
    [readonly]="readonly()"
  />`,
})
class Host {
  readonly lines = new FormArray<FormGroup>([newLine('i1', '1'), newLine('i2', '2')]);
  readonly create = () => newLine();
  readonly readonly = signal(false);
  readonly units = signal([{ value: 'u1', label: 'Cái' }]);
  readonly columns: readonly MepLineColumn[] = [
    { kind: 'lookup', field: 'itemId', header: 'Mặt hàng', required: true, refKind: 'ITEM', search: () => of([]) },
    { kind: 'decimal', field: 'quantity', header: 'Số lượng', decimal: 'quantity', required: true },
    { kind: 'display', field: 'double', header: 'Gấp đôi', numeric: true, text: (l) => `2×${String(l['quantity'])}` },
    { kind: 'text', field: 'note', header: 'Ghi chú', maxLength: 100 },
    {
      kind: 'select',
      field: 'uomId',
      header: 'ĐVT',
      refKind: 'UOM',
      options: (line) => ((line.value as { itemId: string | null }).itemId === 'i1' ? this.units() : []),
    },
  ];
}

describe('mep-line-grid', () => {
  let fixture: ComponentFixture<Host>;
  let host: Host;
  let root: HTMLElement;
  let restoreLicense: () => void;

  beforeEach(async () => {
    restoreLicense = quietPrimeLicense();
    const labels = { get: () => of([{ id: 'i1', code: 'G01', name: 'Ghế', inactive: false }]) };
    TestBed.configureTestingModule({ providers: [provideMepUi(), { provide: ApiClient, useValue: labels }] });
    fixture = TestBed.createComponent(Host);
    document.body.append(fixture.nativeElement as HTMLElement);
    host = fixture.componentInstance;
    root = fixture.nativeElement as HTMLElement;
    await fixture.whenStable();
  });

  afterEach(() => {
    TestBed.resetTestingModule();
    document.body.replaceChildren();
    restoreLicense();
  });

  const cell = (row: number, field: string) =>
    root.querySelector(`td[data-row="${String(row)}"][data-field="${field}"] input`) as HTMLInputElement;
  const press = async (target: Element, key: string, init: KeyboardEventInit = {}): Promise<KeyboardEvent> => {
    const event = new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true, ...init });
    target.dispatchEvent(event);
    await fixture.whenStable();
    return event;
  };
  const type = async (target: HTMLInputElement, text: string) => {
    target.value = text;
    target.dispatchEvent(new Event('input'));
    await fixture.whenStable();
  };

  it('cột chọn có danh sách theo từng dòng, đổi tín hiệu thì ô tự cập nhật; chỉ xem thì hiện tên tra được', async () => {
    const options = (row: number) =>
      Array.from(root.querySelectorAll(`td[data-row="${String(row)}"][data-field="uomId"] option`)).map((o) =>
        o.textContent?.trim(),
      );
    expect(options(0)).toEqual(['Cái']);
    expect(options(1)).not.toContain('Cái');
    host.units.set([
      { value: 'u1', label: 'Cái' },
      { value: 'u2', label: 'Thùng' },
    ]);
    await fixture.whenStable();
    expect(options(0)).toEqual(['Cái', 'Thùng']);
    host.readonly.set(true);
    await fixture.whenStable();
    expect(root.querySelector('td[data-row="0"][data-field="uomId"] mep-ref')).not.toBeNull();
  });

  it('Enter xuống ô cùng cột ở dòng dưới và không gửi form', async () => {
    cell(0, 'quantity').focus();
    const event = await press(cell(0, 'quantity'), 'Enter');
    expect(document.activeElement).toBe(cell(1, 'quantity'));
    expect(event.defaultPrevented).toBe(true);
  });

  it('Enter ở dòng cuối thêm dòng mới và đứng ở ô đầu; dòng mới còn trống thì không thêm nữa', async () => {
    cell(1, 'quantity').focus();
    await press(cell(1, 'quantity'), 'Enter');
    expect(host.lines).toHaveLength(3);
    expect(document.activeElement).toBe(cell(2, 'itemId'));
    await press(cell(2, 'itemId'), 'Enter');
    expect(host.lines).toHaveLength(3);
  });

  it('Ctrl+Delete xóa dòng đang đứng, con trỏ ở lại cùng cột; Delete thường thì không', async () => {
    cell(0, 'quantity').focus();
    await press(cell(0, 'quantity'), 'Delete');
    expect(host.lines).toHaveLength(2);
    await press(cell(0, 'quantity'), 'Delete', { ctrlKey: true });
    expect(host.lines.getRawValue()).toEqual([{ itemId: 'i2', quantity: '2', note: null, uomId: 'u1' }]);
    expect(document.activeElement).toBe(cell(0, 'quantity'));
    expect(host.lines.dirty).toBe(true);
  });

  it('Esc trả ô về giá trị trước khi sửa, kể cả khi đang gõ sai', async () => {
    const quantity = cell(0, 'quantity');
    quantity.focus();
    await type(quantity, 'abc');
    expect(host.lines.valid).toBe(false);
    await press(quantity, 'Escape');
    expect(host.lines.at(0).value).toMatchObject({ quantity: '1' });
    expect(quantity.value).toBe('1');
    expect(host.lines.at(0).controls['quantity']?.pristine).toBe(true);
  });

  it('danh sách gợi ý đang mở thì Enter và Esc để cho nó', async () => {
    const item = cell(0, 'itemId');
    item.setAttribute('aria-expanded', 'true');
    item.focus();
    const event = await press(item, 'Enter');
    expect(event.defaultPrevented).toBe(false);
    expect(document.activeElement).toBe(item);
  });

  it('mỗi ô có nhãn riêng cho trình đọc màn hình; nút xóa nằm ngoài thứ tự Tab', () => {
    const quantity = cell(1, 'quantity');
    const label = root.querySelector(`label[for="${quantity.id}"]`);
    expect(label?.textContent.replace(/\s+/g, ' ')).toContain('Số lượng, dòng 2');
    expect(root.querySelector('.mep-lines-remove')?.getAttribute('tabindex')).toBe('-1');
  });

  it('lỗi của lõi hiện ở đúng ô', async () => {
    host.lines.at(1).controls['quantity']?.setErrors({ server: 'Vượt số còn lại' });
    host.lines.at(1).controls['quantity']?.markAsTouched();
    await fixture.whenStable();
    expect(cell(1, 'quantity').closest('td')?.textContent).toContain('Vượt số còn lại');
    expect(cell(1, 'quantity').getAttribute('aria-invalid')).toBe('true');
    expect(cell(0, 'quantity').closest('td')?.textContent).not.toContain('Vượt số còn lại');
  });

  it('cột tính ra đổi theo ô nhập; chỉ xem thì không còn ô nhập nào', async () => {
    await type(cell(0, 'quantity'), '5');
    expect(root.querySelector('td[data-row="0"][data-field="double"]')?.textContent).toContain('2×5');
    host.readonly.set(true);
    await fixture.whenStable();
    await new Promise((resolve) => setTimeout(resolve));
    await fixture.whenStable();
    expect(root.querySelector('input, button')).toBeNull();
    expect(root.textContent).toContain('G01 · Ghế');
  });
});
