package com.example.documentocr.service.invoice;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class InvoiceSchema {
    public static final List<String> HEADER_FIELDS = List.of("pi_no", "pi_date", "applicant_name", "applicant_addr", "beneficiary_name", "beneficiary_addr", "bank_name", "currency", "payment_terms", "partial_shipment", "shipment_validity", "draft_at_days", "delivery_date", "delivery_address", "pi_validity_days", "total_amount", "status", "remarks", "swift");
    public static final List<String> ITEM_FIELDS = List.of("sl_no", "style_no", "description", "quantity", "quantity_unit", "net_weight", "unit_price", "total_amount", "hs_code");

    private static final String GENERAL = "One page of a Proforma Invoice PDF. Use an empty string for any field that is not on this page. Copy values exactly as printed (digits, commas, decimals, codes). Never guess or invent a value.";
    private static final String INVOICE_TOTAL = "Grand total of the whole invoice, not a line total.";
    private static final String LINE_TOTAL = "Total of this one product row.";
    private static final String ITEMS = "One object per product row of the table on this page, in order. Exclude table header rows, subtotal rows and grand-total rows. A row that spans several lines is one item.";

    private InvoiceSchema() {
    }
    public static Map<String, Object> schema() {
        Map<String, Object> props = new LinkedHashMap<>();
        for (String f : HEADER_FIELDS) {
            props.put(f, "total_amount".equals(f) ? Map.of("type", "string", "description", INVOICE_TOTAL) : Map.of("type", "string"));
        }
        Map<String, Object> itemProps = new LinkedHashMap<>();
        for (String f : ITEM_FIELDS) {
            itemProps.put(f, "total_amount".equals(f) ? Map.of("type", "string", "description", LINE_TOTAL) : Map.of("type", "string"));
        }
        props.put("items", Map.of("type", "array", "description", ITEMS, "items", Map.of("type", "object", "properties", itemProps, "required", ITEM_FIELDS)));
        List<String> required = new ArrayList<>(props.keySet());
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("type", "object");
        root.put("description", GENERAL);
        root.put("properties", props);
        root.put("required", required);
        return root;
    }
}