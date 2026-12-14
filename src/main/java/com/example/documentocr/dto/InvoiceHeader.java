package com.example.documentocr.dto;

import java.util.Map;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

@JsonPropertyOrder({"pi_no", "pi_date", "applicant_name", "applicant_addr", "beneficiary_name", "beneficiary_addr", "bank_name", "currency", "payment_terms", "partial_shipment", "shipment_validity", "draft_at_days", "delivery_date", "delivery_address", "pi_validity_days", "total_amount", "status", "remarks", "swift", "content"})
public record InvoiceHeader(@JsonProperty("pi_no") String piNo,@JsonProperty("pi_date") String piDate, @JsonProperty("applicant_name") String applicantName,
        @JsonProperty("applicant_addr") String applicantAddr, @JsonProperty("beneficiary_name") String beneficiaryName,
        @JsonProperty("beneficiary_addr") String beneficiaryAddr, @JsonProperty("bank_name") String bankName, @JsonProperty("currency") String currency,
        @JsonProperty("payment_terms") String paymentTerms, @JsonProperty("partial_shipment") String partialShipment, @JsonProperty("shipment_validity") String shipmentValidity,
        @JsonProperty("draft_at_days") Integer draftAtDays, @JsonProperty("delivery_date") String deliveryDate, @JsonProperty("delivery_address") String deliveryAddress,
        @JsonProperty("pi_validity_days") Integer piValidityDays, @JsonProperty("total_amount") Double totalAmount, @JsonProperty("status") String status,
        @JsonProperty("remarks") String remarks, @JsonProperty("swift") String swift, @JsonProperty("content") Map<String, Object> content) {
}