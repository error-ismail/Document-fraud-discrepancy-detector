package com.example.documentocr.dto;

import java.util.List;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

@JsonPropertyOrder({"unique_id", "DEFN_PROFORMA_INVOICE", "DEFN_PROFORMA_INVOICE_HSC"})
public record ProformaInvoice(@JsonProperty("unique_id") String uniqueId, @JsonProperty("DEFN_PROFORMA_INVOICE") InvoiceHeader header, @JsonProperty("DEFN_PROFORMA_INVOICE_HSC") List<InvoiceItem> items) {
}