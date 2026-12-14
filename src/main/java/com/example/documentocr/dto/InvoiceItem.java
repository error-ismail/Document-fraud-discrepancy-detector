package com.example.documentocr.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

@JsonPropertyOrder({"sl_no", "style_no", "description", "quantity", "quantity_unit", "net_weight", "unit_price", "total_amount", "hs_code"})
public record InvoiceItem(@JsonProperty("sl_no") Object slNo, @JsonProperty("style_no") String styleNo,@JsonProperty("description") String description,
        @JsonProperty("quantity") Double quantity, @JsonProperty("quantity_unit") String quantityUnit, @JsonProperty("net_weight") Object netWeight,
        @JsonProperty("unit_price") Double unitPrice, @JsonProperty("total_amount") Double totalAmount, @JsonProperty("hs_code") String hsCode) {
}