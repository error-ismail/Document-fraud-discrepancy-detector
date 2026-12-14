package com.example.documentocr.dto;

import java.util.List;
import com.fasterxml.jackson.annotation.JsonProperty;

public record InvoiceResponse(@JsonProperty("PROFORMA_INVOICES") List<ProformaInvoice> proformaInvoices) {
}