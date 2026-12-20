package vn.mep.masterdata;

/**
 * Ngoại tệ đang dùng như module khác nhìn thấy (ADR 0041): mã ISO 4217 và số chữ số lẻ của loại tiền, để làm tròn số tiền
 * ngoại tệ qua {@code Amounts.foreign}. VND là đồng tiền ghi sổ cố định nên không có ở đây.
 */
public record CurrencyInfo(String code, int minorUnits) {}
