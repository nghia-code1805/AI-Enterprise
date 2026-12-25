package vn.mep.integration.einvoice;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Cấu hình của hóa đơn điện tử. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(EInvoiceProperties.class)
class EInvoiceConfiguration {}
