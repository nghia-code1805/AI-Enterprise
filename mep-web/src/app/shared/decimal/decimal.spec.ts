import {
  compare,
  dec,
  isValidDecimal,
  divide,
  multiply,
  parsePastedDecimal,
  parseViDecimalInput,
  roundHalfUp,
  subtract,
  sum,
} from './decimal';

describe('decimal', () => {
  describe('isValidDecimal', () => {
    it.each(['0', '1', '-1', '12.5', '-0.0001', '12345678901234567890', '-0', '007'])('chấp nhận "%s"', (text) => {
      expect(isValidDecimal(text)).toBe(true);
    });

    it.each([
      '',
      ' ',
      '1e3',
      '1E3',
      ' 1',
      '1 ',
      '1.',
      '.5',
      '+1',
      '--1',
      '1.2.3',
      '1,5',
      'abc',
      'NaN',
      'Infinity',
      '0x10',
    ])('từ chối "%s"', (text) => {
      expect(isValidDecimal(text)).toBe(false);
    });
  });

  describe('dec', () => {
    it('ném lỗi tiếng Việt khi chuỗi không hợp lệ', () => {
      expect(() => dec('1e3')).toThrow(/không phải số thập phân hợp lệ/);
      expect(() => dec('')).toThrow(/không phải số thập phân hợp lệ/);
    });

    it('giữ chính xác số vượt 2^53', () => {
      expect(dec('9007199254740993').toFixed()).toBe('9007199254740993');
      expect(dec('12345678901234567890.1234').toFixed()).toBe('12345678901234567890.1234');
    });
  });

  describe('roundHalfUp', () => {
    it('làm tròn nửa ra xa số không như HALF_UP của Java', () => {
      expect(roundHalfUp('2.5', 0)).toBe('3');
      expect(roundHalfUp('-2.5', 0)).toBe('-3');
      expect(roundHalfUp('3.5', 0)).toBe('4');
      expect(roundHalfUp('0.5', 0)).toBe('1');
      expect(roundHalfUp('-0.5', 0)).toBe('-1');
      expect(roundHalfUp('2.4999', 0)).toBe('2');
      expect(roundHalfUp('1234.4999', 0)).toBe('1234');
    });

    it('trả đúng số chữ số thập phân của scale (như BigDecimal.setScale)', () => {
      expect(roundHalfUp('1.5', 4)).toBe('1.5000');
      expect(roundHalfUp('1.23455', 4)).toBe('1.2346');
      expect(roundHalfUp('-1.23455', 4)).toBe('-1.2346');
      expect(roundHalfUp('1.23454', 4)).toBe('1.2345');
      expect(roundHalfUp('12', 2)).toBe('12.00');
    });

    it('không bao giờ trả "-0"', () => {
      expect(roundHalfUp('-0.4', 0)).toBe('0');
      expect(roundHalfUp('-0', 0)).toBe('0');
      expect(roundHalfUp('-0.00004', 4)).toBe('0.0000');
    });

    it('chính xác với số rất lớn', () => {
      expect(roundHalfUp('12345678901234567890.5', 0)).toBe('12345678901234567891');
      expect(roundHalfUp('-12345678901234567890.5', 0)).toBe('-12345678901234567891');
    });

    it('từ chối scale âm hoặc không nguyên và chuỗi không hợp lệ', () => {
      expect(() => roundHalfUp('1', -1)).toThrow();
      expect(() => roundHalfUp('1', 1.5)).toThrow();
      expect(() => roundHalfUp('1e3', 0)).toThrow(/không phải số thập phân hợp lệ/);
    });
  });

  describe('sum', () => {
    it('cộng chính xác, không sai số nhị phân', () => {
      expect(sum(['0.1', '0.2'])).toBe('0.3');
      expect(sum(['9007199254740993', '1'])).toBe('9007199254740994');
      expect(sum(['1.50', '2.5'])).toBe('4');
    });

    it('ném lỗi thay vì làm tròn thầm lặng khi tổng vượt 40 chữ số có nghĩa', () => {
      expect(() => sum(['1'.repeat(40), '0.1'])).toThrow(/quá 40 chữ số/);
      expect(sum(['1'.repeat(39), '0.1'])).toBe(`${'1'.repeat(39)}.1`);
    });

    it('danh sách rỗng là "0"', () => {
      expect(sum([])).toBe('0');
    });

    it('cộng cả số âm và không trả "-0"', () => {
      expect(sum(['-1', '1'])).toBe('0');
      expect(sum(['-0.5', '-0.25'])).toBe('-0.75');
    });
  });

  describe('multiply', () => {
    it('nhân chính xác, không làm tròn', () => {
      expect(multiply('1250000', '0.1')).toBe('125000');
      expect(multiply('0.00005', '30000')).toBe('1.5');
      expect(multiply('12345678901', '98765432109')).toBe('1219326311336229232209');
    });

    it('không trả "-0"', () => {
      expect(multiply('-1', '0')).toBe('0');
    });

    it('chính xác với tích 31 chữ số, ném lỗi thay vì làm tròn thầm lặng khi vượt 40 chữ số có nghĩa', () => {
      expect(multiply('12345678901234567890', '12345678901')).toBe('152415787529492467651425088890');
      expect(() => multiply('1234567890123456789012345', '1234567890123456789012345')).toThrow(/quá 40 chữ số/);
    });
  });

  describe('compare', () => {
    it('so sánh theo giá trị, không theo chuỗi', () => {
      expect(compare('9', '10')).toBe(-1);
      expect(compare('10', '9')).toBe(1);
      expect(compare('1.0', '1.0000')).toBe(0);
      expect(compare('-0', '0')).toBe(0);
      expect(compare('9007199254740993', '9007199254740992')).toBe(1);
      expect(compare('-2', '-10')).toBe(1);
    });
  });

  describe('parseViDecimalInput', () => {
    it('đọc định dạng vi-VN: chấm nhóm nghìn, phẩy thập phân', () => {
      expect(parseViDecimalInput('1.250.000,5')).toBe('1250000.5');
      expect(parseViDecimalInput('1.250.000')).toBe('1250000');
      expect(parseViDecimalInput('1250000')).toBe('1250000');
      expect(parseViDecimalInput('0,0001')).toBe('0.0001');
      expect(parseViDecimalInput('12,50')).toBe('12.50');
      expect(parseViDecimalInput('-1.250,25')).toBe('-1250.25');
      expect(parseViDecimalInput('  12,5  ')).toBe('12.5');
    });

    it('bỏ số không đứng đầu và không trả "-0"', () => {
      expect(parseViDecimalInput('007')).toBe('7');
      expect(parseViDecimalInput('-0')).toBe('0');
      expect(parseViDecimalInput('0')).toBe('0');
    });

    it('đọc đúng số có phần nguyên 0 và dấu âm', () => {
      expect(parseViDecimalInput('0,125')).toBe('0.125');
      expect(parseViDecimalInput('-0,125')).toBe('-0.125');
      expect(parseViDecimalInput('-1.250')).toBe('-1250');
      expect(parseViDecimalInput('1.250')).toBe('1250');
    });

    it('giữ chính xác số vượt 2^53', () => {
      expect(parseViDecimalInput('12.345.678.901.234.567.890')).toBe('12345678901234567890');
    });

    it.each([
      '0.125',
      '0.500',
      '00.123',
      '-0.125',
      '1,2,3',
      'abc',
      '',
      ' ',
      ',5',
      '5,',
      '1.2',
      '12.34',
      '1.2345',
      '1..000',
      '1e3',
      '+1',
      '1 000',
      '--1',
      '1,5.5',
      '.5',
    ])('từ chối "%s"', (text) => {
      expect(parseViDecimalInput(text)).toBeNull();
    });
  });

  it.each([
    ['20000000', '1000', 4, '20000'],
    ['1', '3', 4, '0.3333'],
    ['2', '3', 0, '1'],
    ['1', '2', 0, '1'],
    ['-1', '2', 0, '-1'],
    ['9007199254740993', '1', 0, '9007199254740993'],
  ])('chia %s cho %s, lấy %i số lẻ → %s', (a, b, scale, expected) => {
    expect(compare(divide(a, b, scale), expected)).toBe(0);
  });

  it('trừ chính xác', () => {
    expect(subtract('9007199254740993', '0.1')).toBe('9007199254740992.9');
    expect(subtract('1', '-2')).toBe('3');
  });
});

describe('parsePastedDecimal', () => {
  it('đọc theo dấu thập phân đã biết, bỏ ký hiệu tiền, phần trăm và khoảng trắng', () => {
    expect(parsePastedDecimal('1.250.000,5 ₫', ',')).toBe('1250000.5');
    expect(parsePastedDecimal('1,250,000.5', '.')).toBe('1250000.5');
    expect(parsePastedDecimal(' 1 250 đ', ',')).toBe('1250');
    expect(parsePastedDecimal('5%', '.')).toBe('5');
    expect(parsePastedDecimal('12 VND', ',')).toBe('12');
  });

  it('không đoán: sai dấu hoặc là chữ thì trả null', () => {
    expect(parsePastedDecimal('12.5', ',')).toBeNull();
    expect(parsePastedDecimal('12,5', '.')).toBeNull();
    expect(parsePastedDecimal('5 cái', ',')).toBeNull();
    expect(parsePastedDecimal('', ',')).toBeNull();
  });
});
