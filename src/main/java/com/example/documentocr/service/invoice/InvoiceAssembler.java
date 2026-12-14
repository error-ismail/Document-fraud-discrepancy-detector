package com.example.documentocr.service.invoice;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import com.example.documentocr.dto.InvoiceHeader;
import com.example.documentocr.dto.InvoiceItem;
import com.example.documentocr.dto.ProformaInvoice;
import org.springframework.stereotype.Component;

@Component
public class InvoiceAssembler {
    private static final List<String> DISCREPANCY_FIELDS = List.of("pi_no", "pi_date", "applicant_name", "beneficiary_name", "currency", "swift", "bank_name");
    private static final Pattern PLAIN_NUMBER = Pattern.compile("-?\\d[\\d,]*(\\.\\d+)?");
    public List<ProformaInvoice> assemble(List<PageData> pages) {
        Draft draft = new Draft();
        boolean any = false;
        for (PageData p : pages) {
            if (!p.hasData()) {
                draft.warnings.addAll(p.notes());
                continue;
            }
            draft.add(p);
            any = true;
        }
        return any ? List.of(draft.build()) : List.of();
    }
    private static final class Draft {
        final Map<String, String> header = new LinkedHashMap<>();
        final List<Map<String, String>> rawItems = new ArrayList<>();
        final List<Integer> pages = new ArrayList<>();
        final List<String> warnings = new ArrayList<>();

        void add(PageData p) {
            if (!pages.isEmpty()) {
                for (String f : DISCREPANCY_FIELDS) {
                    String existing = header.get(f);
                    String incoming = p.header().get(f);
                    if (existing != null && incoming != null && !incoming.isBlank() && !similar(existing, incoming)) {
                        warnings.add("page %d: %s '%s' differs from '%s' on an earlier page of this invoice".formatted(p.page(), f, incoming.strip(), existing));
                    }
                }
            }
            warnings.addAll(p.notes());
            pages.add(p.page());
            for (Map.Entry<String, String> e : p.header().entrySet()) {
                String v = e.getValue();
                if (v == null || v.isBlank()) {
                    continue;
                }
                if ("total_amount".equals(e.getKey())) {
                    header.put("total_amount", v.strip());
                } else {
                    header.putIfAbsent(e.getKey(), v.strip());
                }
            }
            for (Map<String, String> item : p.items()) {
                if (item.values().stream().anyMatch(v -> v != null && !v.isBlank()) && !isSummaryRow(item)) {
                    rawItems.add(item);
                }
            }
        }
        ProformaInvoice build() {
            List<String> warnings = new ArrayList<>(this.warnings);
            List<InvoiceItem> items = new ArrayList<>();
            for (Map<String, String> r : rawItems) {
                String qtyText = r.get("quantity");
                String unit = blankToNull(r.get("quantity_unit"));
                if (unit == null && qtyText != null) {
                    Matcher m = Pattern.compile("[A-Za-z]+").matcher(qtyText);
                    if (m.find()) {
                        unit = m.group().toUpperCase(Locale.ROOT);
                    }
                }
                items.add(new InvoiceItem(slNo(r.get("sl_no")), blankToNull(r.get("style_no")), blankToNull(r.get("description")), parseNumber(qtyText), unit, weight(r.get("net_weight")), parseNumber(r.get("unit_price")), parseNumber(r.get("total_amount")), blankToNull(r.get("hs_code"))));
            }
            Double total = parseNumber(header.get("total_amount"));
            validate(items, total, warnings);
            Map<String, Object> content = new LinkedHashMap<>();
            content.put("source_pages", List.copyOf(pages));
            content.put("warnings", warnings);
            InvoiceHeader h = new InvoiceHeader(blankToNull(header.get("pi_no")), blankToNull(header.get("pi_date")), blankToNull(header.get("applicant_name")), blankToNull(header.get("applicant_addr")), blankToNull(header.get("beneficiary_name")), blankToNull(header.get("beneficiary_addr")), blankToNull(header.get("bank_name")), blankToNull(header.get("currency")), blankToNull(header.get("payment_terms")), blankToNull(header.get("partial_shipment")), blankToNull(header.get("shipment_validity")), parseInt(header.get("draft_at_days")), blankToNull(header.get("delivery_date")), blankToNull(header.get("delivery_address")), parseInt(header.get("pi_validity_days")), total, blankToNull(header.get("status")), blankToNull(header.get("remarks")), blankToNull(header.get("swift")), content);
            return new ProformaInvoice(UUID.randomUUID().toString(), h, items);
        }
        private static void checkSerialNumbers(List<InvoiceItem> items, List<String> warnings) {
            List<Long> nums = new ArrayList<>();
            for (InvoiceItem it : items) {
                if (it.slNo() instanceof Long n) {
                    nums.add(n);
                }
            }
            if (nums.size() < 2 || nums.size() != items.size()) {
                return;
            }
            java.util.TreeSet<Long> set = new java.util.TreeSet<>(nums);
            if (set.size() < nums.size()) {
                warnings.add("duplicate sl_no values among product lines");
            }
            if (set.last() <= 5000) {
                List<Long> missing = new ArrayList<>();
                for (long v = 1; v <= set.last() && missing.size() < 10; v++) {
                    if (!set.contains(v)) {
                        missing.add(v);
                    }
                }
                if (!missing.isEmpty()) {
                    warnings.add("sl_no sequence has gaps, missing: " + missing + " (rows may be lost)");
                }
            }
        }
        private void validate(List<InvoiceItem> items, Double total, List<String> warnings) {
            if (header.get("pi_no") == null) {
                warnings.add("pi_no not found");
            }
            if (items.isEmpty()) {
                warnings.add("no product lines found");
            }
            double sum = 0;
            boolean allTotals = !items.isEmpty();
            for (InvoiceItem it : items) {
                if (it.totalAmount() == null) {
                    allTotals = false;
                } else {
                    sum += it.totalAmount();
                }
                if (it.quantity() != null && it.unitPrice() != null && it.totalAmount() != null) {
                    double calc = it.quantity() * it.unitPrice();
                    if (Math.abs(calc - it.totalAmount()) > Math.max(0.02, 0.005 * Math.abs(it.totalAmount()))) {
                        warnings.add(String.format(Locale.ROOT, "line %s: quantity x unit_price = %.2f but total_amount = %.2f", it.slNo(), calc, it.totalAmount()));
                    }
                }
            }
            checkSerialNumbers(items, warnings);
            if (total == null) {
                warnings.add("total_amount not found");
            } else if (allTotals && Math.abs(sum - total) > Math.max(0.02, 0.001 * Math.abs(total))) {
                warnings.add(String.format(Locale.ROOT, "sum of line totals = %.2f but invoice total_amount = %.2f", sum, total));
            }
        }
    }
    static boolean isSummaryRow(Map<String, String> item) {
        if (blankToNull(item.get("sl_no")) != null || blankToNull(item.get("style_no")) != null || blankToNull(item.get("hs_code")) != null) {
            return false;
        }
        String d = item.get("description") == null ? "" : item.get("description").toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
        return d.isEmpty() || d.startsWith("total") || d.startsWith("subtotal") || d.startsWith("grandtotal");
    }
    static boolean similar(String a, String b) {
        String x = a.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        String y = b.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        return x.equals(y) || x.contains(y) || y.contains(x);
    }
    static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
    static Double parseNumber(String s) {
        if (s == null) {
            return null;
        }
        String t = s.replaceAll("[^0-9,.\\-]", "");
        if (t.isEmpty() || !t.matches(".*\\d.*")) {
            return null;
        }
        int comma = t.lastIndexOf(',');
        int dot = t.lastIndexOf('.');
        if (comma >= 0 && dot >= 0) {
            t = comma > dot ? t.replace(".", "").replace(',', '.') : t.replace(",", "");
        } else if (comma >= 0) {
            t = t.matches("-?\\d{1,3}(,\\d{3})+") ? t.replace(",", "") : t.replace(',', '.');
        } else if (dot >= 0 && t.matches("-?\\d{1,3}(\\.\\d{3}){2,}")) {
            t = t.replace(".", "");
        }
        try {
            return Double.valueOf(t);
        } catch (NumberFormatException e) {
            return null;
        }
    }
    static Integer parseInt(String s) {
        if (s == null) {
            return null;
        }
        Matcher m = Pattern.compile("\\d+").matcher(s);
        if (!m.find()) {
            return null;
        }
        try {
            return Integer.valueOf(m.group());
        } catch (NumberFormatException e) {
            return null;
        }
    }
    static Object slNo(String s) {
        String v = blankToNull(s);
        if (v == null) {
            return null;
        }
        return v.matches("\\d{1,9}") ? (Object) Long.valueOf(v) : v;
    }
    static Object weight(String s) {
        String v = blankToNull(s);
        if (v == null) {
            return null;
        }
        if (PLAIN_NUMBER.matcher(v).matches()) {
            Double d = parseNumber(v);
            return d != null ? d : v;
        }
        return v;
    }
}