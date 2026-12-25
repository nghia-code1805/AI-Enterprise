package vn.mep.inventory.internal.label;

import java.util.List;

/**
 * Một tem: mã QR và các dòng chữ bên cạnh.
 *
 * @param code    nội dung mã QR
 * @param title   mã in to: mã hàng, số lô hoặc mã vị trí
 * @param details các dòng nhỏ hơn, dòng quan trọng trước; hết chỗ thì dòng cuối bị bỏ
 */
record StockLabel(LabelCode code, String title, List<String> details) {}
