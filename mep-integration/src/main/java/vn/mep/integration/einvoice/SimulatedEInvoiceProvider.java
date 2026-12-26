package vn.mep.integration.einvoice;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.contracts.integration.EInvoiceAdjustRequest;
import vn.mep.contracts.integration.EInvoiceIssueRequest;
import vn.mep.contracts.integration.EInvoiceIssued;
import vn.mep.contracts.integration.EInvoiceReplaceRequest;

/**
 * Nhà cung cấp hóa đơn điện tử giả lập cho dev và test (ADR 0049): cấp số tăng dần theo (doanh nghiệp, ký hiệu), ngày hóa đơn là hôm
 * nay, XML mẫu có các trường chính của NĐ 123/2020 nhưng <b>không có chữ ký số</b>. Cùng khóa thì trả lại đúng hóa đơn đã cấp.
 */
@Component
@ConditionalOnProperty(name = "mep.einvoice.provider", havingValue = EInvoiceProviderGuard.SIMULATED)
class SimulatedEInvoiceProvider implements EInvoiceProvider {

    private final JdbcClient jdbc;
    private final Clock clock;
    private final EInvoiceProperties.Simulated properties;

    SimulatedEInvoiceProvider(JdbcClient jdbc, Clock clock, EInvoiceProperties properties) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.properties = properties.simulated();
    }

    @Override
    @Transactional
    public Outcome issue(UUID requestId, UUID tenantId, EInvoiceIssueRequest request) {
        return allocate(requestId, tenantId, invoice -> xml(invoice, request, null));
    }

    /** Hóa đơn điều chỉnh dùng chung dãy số với hóa đơn thường của doanh nghiệp. */
    @Override
    @Transactional
    public Outcome adjust(UUID requestId, UUID tenantId, EInvoiceAdjustRequest request) {
        return allocate(requestId, tenantId, invoice -> xml(invoice, request));
    }

    /** Hóa đơn thay thế cũng lấy số kế tiếp của dãy đó. */
    @Override
    @Transactional
    public Outcome replace(UUID requestId, UUID tenantId, EInvoiceReplaceRequest request) {
        return allocate(
                requestId,
                tenantId,
                invoice -> xml(
                        invoice, request.invoice(), new Related("1", request.original(), replacementNote(request))));
    }

    private static String replacementNote(EInvoiceReplaceRequest request) {
        EInvoiceIssued original = request.original();
        String note = "Thay thế cho hóa đơn ký hiệu " + original.series() + " số " + original.number() + " ngày "
                + original.issuedOn() + ". Lý do: " + request.reason();
        return request.agreementNo() == null
                ? note
                : note + ". Văn bản thỏa thuận số " + request.agreementNo() + " ngày " + request.agreementDate();
    }

    private Outcome allocate(UUID requestId, UUID tenantId, Function<EInvoiceIssued, byte[]> render) {
        switch (properties.mode()) {
            case UNAVAILABLE -> throw new EInvoiceUnavailableException("Bản giả lập đang được đặt là không dùng được");
            case REJECT -> {
                return new Outcome.Rejected("Bản giả lập đang được đặt là từ chối mọi hóa đơn.");
            }
            case OK -> {
                // Tiếp tục phát hành bên dưới.
            }
        }
        Outcome.Issued existing = find(requestId);
        if (existing != null) {
            return existing;
        }
        LocalDate today = LocalDate.now(clock);
        // 1 = hóa đơn GTGT, C = có mã của cơ quan thuế, hai chữ số cuối của năm, rồi ba chữ của doanh nghiệp.
        String series = String.format(Locale.ROOT, "1C%02d%s", today.getYear() % 100, properties.seriesSuffix());
        jdbc.sql("select pg_advisory_xact_lock(hashtext(:series), hashtext(cast(:tenant as text)))")
                .param("series", series)
                .param("tenant", tenantId)
                .query(resultSet -> {});
        int number = jdbc.sql("""
                        select coalesce(max(number), 0) + 1 from gw.simulated_invoice
                        where tenant_id = :tenant and series = :series
                        """)
                .param("tenant", tenantId)
                .param("series", series)
                .query(Integer.class)
                .single();
        EInvoiceIssued invoice = issued(requestId, series, number, today);
        byte[] document = render.apply(invoice);
        jdbc.sql("""
                        insert into gw.simulated_invoice (job_id, tenant_id, series, number, issued_on, document)
                        values (:job, :tenant, :series, :number, :issuedOn, :document)
                        """)
                .param("job", requestId)
                .param("tenant", tenantId)
                .param("series", series)
                .param("number", number)
                .param("issuedOn", Date.valueOf(today))
                .param("document", document)
                .update();
        return new Outcome.Issued(invoice, document);
    }

    private Outcome.@Nullable Issued find(UUID requestId) {
        return jdbc.sql("select series, number, issued_on, document from gw.simulated_invoice where job_id = :job")
                .param("job", requestId)
                .query((rs, row) -> new Outcome.Issued(
                        issued(
                                requestId,
                                rs.getString("series"),
                                rs.getInt("number"),
                                rs.getDate("issued_on").toLocalDate()),
                        rs.getBytes("document")))
                .optional()
                .orElse(null);
    }

    private static EInvoiceIssued issued(UUID requestId, String series, int number, LocalDate issuedOn) {
        return new EInvoiceIssued(
                series,
                String.format(Locale.ROOT, "%08d", number),
                issuedOn,
                requestId.toString().replace("-", "").substring(20).toUpperCase(Locale.ROOT));
    }

    private static byte[] xml(EInvoiceIssued invoice, EInvoiceIssueRequest request, @Nullable Related related) {
        return document(invoice, related, xml -> {
            party(xml, "NBan", request.seller());
            party(xml, "NMua", request.buyer());
            xml.writeStartElement("DSHHDVu");
            for (EInvoiceIssueRequest.Line line : request.lines()) {
                xml.writeStartElement("HHDVu");
                element(xml, "STT", Integer.toString(line.lineNo()));
                element(xml, "MHHDVu", line.itemCode());
                element(xml, "THHDVu", line.itemName());
                element(xml, "DVTinh", line.unit());
                element(xml, "SLuong", line.quantity());
                element(xml, "DGia", line.unitPrice());
                element(xml, "ThTien", line.amount());
                element(xml, "TSuat", taxRate(line.vatCategory(), line.vatRate()));
                xml.writeEndElement();
            }
            xml.writeEndElement();
            totals(xml, request.amount(), request.vatAmount(), request.totalAmount());
        });
    }

    /** Hóa đơn điều chỉnh giảm: số tiền và số lượng ghi âm, kèm hóa đơn bị điều chỉnh. */
    private static byte[] xml(EInvoiceIssued invoice, EInvoiceAdjustRequest request) {
        return document(invoice, new Related("2", request.original(), request.reason()), xml -> {
            party(xml, "NBan", request.seller());
            party(xml, "NMua", request.buyer());
            xml.writeStartElement("DSHHDVu");
            for (EInvoiceAdjustRequest.Line line : request.lines()) {
                BigDecimal quantity = line.quantity();
                xml.writeStartElement("HHDVu");
                element(xml, "STT", Integer.toString(line.lineNo()));
                element(xml, "MHHDVu", line.itemCode());
                element(xml, "THHDVu", line.itemName());
                element(xml, "DVTinh", line.unit());
                if (quantity != null) {
                    element(xml, "SLuong", quantity.negate());
                }
                element(xml, "ThTien", line.amount().negate());
                element(xml, "TSuat", taxRate(line.vatCategory(), line.vatRate()));
                xml.writeEndElement();
            }
            xml.writeEndElement();
            totals(
                    xml,
                    request.amount().negate(),
                    request.vatAmount().negate(),
                    request.totalAmount().negate());
        });
    }

    /** Hóa đơn liên quan; {@code nature} là 1 thay thế, 2 điều chỉnh. */
    private record Related(String nature, EInvoiceIssued original, String note) {}

    /** Phần thân của hóa đơn. */
    @FunctionalInterface
    private interface Body {
        void write(XMLStreamWriter xml) throws XMLStreamException;
    }

    private static byte[] document(EInvoiceIssued invoice, @Nullable Related related, Body body) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            XMLStreamWriter xml =
                    XMLOutputFactory.newInstance().createXMLStreamWriter(out, StandardCharsets.UTF_8.name());
            xml.writeStartDocument(StandardCharsets.UTF_8.name(), "1.0");
            xml.writeStartElement("HDon");
            xml.writeComment(" HÓA ĐƠN GIẢ LẬP: không có chữ ký số, không có giá trị pháp lý ");
            xml.writeStartElement("DLHDon");
            xml.writeStartElement("TTChung");
            element(xml, "THDon", "Hóa đơn giá trị gia tăng");
            element(xml, "KHMSHDon", invoice.series().substring(0, 1));
            element(xml, "KHHDon", invoice.series().substring(1));
            element(xml, "SHDon", invoice.number());
            element(xml, "NLap", invoice.issuedOn().toString());
            element(xml, "DVTTe", "VND");
            if (related != null) {
                EInvoiceIssued original = related.original();
                xml.writeStartElement("TTHDLQuan");
                element(xml, "TCHDon", related.nature());
                element(xml, "KHMSHDCLQuan", original.series().substring(0, 1));
                element(xml, "KHHDCLQuan", original.series().substring(1));
                element(xml, "SHDCLQuan", original.number());
                element(xml, "NLHDCLQuan", original.issuedOn().toString());
                element(xml, "GChu", related.note());
                xml.writeEndElement();
            }
            xml.writeEndElement();
            xml.writeStartElement("NDHDon");
            body.write(xml);
            xml.writeEndElement();
            xml.writeEndElement();
            xml.writeEndElement();
            xml.writeEndDocument();
            xml.close();
        } catch (XMLStreamException e) {
            throw new IllegalStateException("Không dựng được XML hóa đơn giả lập", e);
        }
        return out.toByteArray();
    }

    private static void totals(XMLStreamWriter xml, BigDecimal amount, BigDecimal vatAmount, BigDecimal total)
            throws XMLStreamException {
        xml.writeStartElement("TToan");
        element(xml, "TgTCThue", amount);
        element(xml, "TgTThue", vatAmount);
        element(xml, "TgTTTBSo", total);
        xml.writeEndElement();
    }

    /** KCT: không chịu thuế; KKKNT: không kê khai, nộp thuế; còn lại là phần trăm. */
    private static String taxRate(String vatCategory, BigDecimal vatRate) {
        return switch (vatCategory) {
            case "EXEMPT" -> "KCT";
            case "NOT_DECLARED" -> "KKKNT";
            default -> vatRate.stripTrailingZeros().toPlainString() + "%";
        };
    }

    private static void party(XMLStreamWriter xml, String name, EInvoiceIssueRequest.Party party)
            throws XMLStreamException {
        xml.writeStartElement(name);
        element(xml, "Ten", party.name());
        element(xml, "MST", party.taxCode());
        element(xml, "DChi", party.address());
        xml.writeEndElement();
    }

    private static void element(XMLStreamWriter xml, String name, BigDecimal value) throws XMLStreamException {
        element(xml, name, value.stripTrailingZeros().toPlainString());
    }

    private static void element(XMLStreamWriter xml, String name, @Nullable String value) throws XMLStreamException {
        if (value != null) {
            xml.writeStartElement(name);
            xml.writeCharacters(value);
            xml.writeEndElement();
        }
    }
}
