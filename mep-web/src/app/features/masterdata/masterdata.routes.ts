import type { Type } from '@angular/core';
import { Route, Routes } from '@angular/router';
import { unsavedChangesGuard } from '@core/forms';
import { requirePermission } from '@core/session';
import { MasterdataHome } from './masterdata-home';

interface MasterRoutes {
  path: string;
  /** Tên trên đường dẫn đầu trang. */
  label: string;
  /** Phần đầu của mã quyền: `masterdata.uom`. */
  permission: string;
  list: () => Promise<Type<unknown>>;
  create: () => Promise<Type<unknown>>;
  detail: () => Promise<Type<unknown>>;
  more?: Routes;
}

/** Ba trang của một danh mục: danh sách, thêm mới, chi tiết. Hai trang sau hỏi trước khi bỏ thay đổi chưa lưu. */
function masterRoutes({ path, label, permission, list, create, detail, more = [] }: MasterRoutes): Route {
  return {
    path,
    canMatch: [requirePermission(`${permission}:read`)],
    data: { breadcrumb: label },
    children: [
      { path: '', pathMatch: 'full', loadComponent: list },
      {
        path: 'new',
        canMatch: [requirePermission(`${permission}:create`)],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Thêm mới' },
        loadComponent: create,
      },
      {
        path: ':id',
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: detail,
      },
      ...more,
    ],
  };
}

const orgUnitPage = () => import('./org-units/org-unit-page').then((m) => m.OrgUnitPage);
const uomPage = () => import('./uoms/uom-page').then((m) => m.UomPage);
const itemPage = () => import('./items/item-page').then((m) => m.ItemPage);
const warehousePage = () => import('./warehouses/warehouse-page').then((m) => m.WarehousePage);
const locationPage = () => import('./warehouses/location-page').then((m) => m.LocationPage);
const customerPage = () => import('./customers/customer-page').then((m) => m.CustomerPage);
const supplierPage = () => import('./suppliers/supplier-page').then((m) => m.SupplierPage);
const currencyPage = () => import('./currencies/currency-page').then((m) => m.CurrencyPage);

/** Route con của phân hệ Danh mục (nạp lazy từ `app.routes.ts`). */
export const MASTERDATA_ROUTES: Routes = [
  { path: '', pathMatch: 'full', component: MasterdataHome },
  masterRoutes({
    path: 'org-units',
    label: 'Cơ cấu tổ chức',
    permission: 'masterdata.org-unit',
    list: () => import('./org-units/org-units-page').then((m) => m.OrgUnitsPage),
    create: orgUnitPage,
    detail: orgUnitPage,
  }),
  masterRoutes({
    path: 'uoms',
    label: 'Đơn vị tính',
    permission: 'masterdata.uom',
    list: () => import('./uoms/uoms-page').then((m) => m.UomsPage),
    create: uomPage,
    detail: uomPage,
  }),
  masterRoutes({
    path: 'items',
    label: 'Mặt hàng',
    permission: 'masterdata.item',
    list: () => import('./items/items-page').then((m) => m.ItemsPage),
    create: itemPage,
    detail: itemPage,
  }),
  masterRoutes({
    path: 'warehouses',
    label: 'Kho',
    permission: 'masterdata.warehouse',
    list: () => import('./warehouses/warehouses-page').then((m) => m.WarehousesPage),
    create: warehousePage,
    detail: warehousePage,
    more: [
      {
        path: ':warehouseId/locations/new',
        canMatch: [requirePermission('masterdata.location:create')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Thêm vị trí' },
        loadComponent: locationPage,
      },
      {
        path: ':warehouseId/locations/:id',
        canMatch: [requirePermission('masterdata.location:read')],
        canDeactivate: [unsavedChangesGuard],
        data: { breadcrumb: 'Vị trí' },
        loadComponent: locationPage,
      },
    ],
  }),
  masterRoutes({
    path: 'customers',
    label: 'Khách hàng',
    permission: 'masterdata.customer',
    list: () => import('./customers/customers-page').then((m) => m.CustomersPage),
    create: customerPage,
    detail: customerPage,
  }),
  masterRoutes({
    path: 'suppliers',
    label: 'Nhà cung cấp',
    permission: 'masterdata.supplier',
    list: () => import('./suppliers/suppliers-page').then((m) => m.SuppliersPage),
    create: supplierPage,
    detail: supplierPage,
  }),
  {
    path: 'partner-links',
    canMatch: [requirePermission('masterdata.customer-supplier-link:read')],
    data: { breadcrumb: 'Liên kết bù trừ' },
    children: [
      {
        path: '',
        pathMatch: 'full',
        canDeactivate: [unsavedChangesGuard],
        loadComponent: () => import('./partner-links/partner-links-page').then((m) => m.PartnerLinksPage),
      },
      {
        path: ':id',
        data: { breadcrumb: 'Chi tiết' },
        loadComponent: () => import('./partner-links/partner-link-page').then((m) => m.PartnerLinkPage),
      },
    ],
  },
  masterRoutes({
    path: 'currencies',
    label: 'Ngoại tệ',
    permission: 'masterdata.currency',
    list: () => import('./currencies/currencies-page').then((m) => m.CurrenciesPage),
    create: currencyPage,
    detail: currencyPage,
  }),
];
