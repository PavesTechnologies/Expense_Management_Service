package com.expense_management_service.service.impl;

import software.amazon.awssdk.services.textract.model.ExpenseField;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.expense_management_service.service.impl.ExpenseFieldSupport.findAllFieldsByLabelContaining;
import static com.expense_management_service.service.impl.ExpenseFieldSupport.labelOf;
import static com.expense_management_service.service.impl.ExpenseFieldSupport.normalizedConfidenceOf;
import static com.expense_management_service.service.impl.ExpenseFieldSupport.textOf;

/**
 * Task 5: extracts the receipt's tax amount, trying — in order — Indian GST components
 * (CGST/SGST/IGST, summed when more than one is present, since a receipt never has just one
 * component that represents the whole tax), a generic "GST" label, "VAT", "Service Tax", and
 * finally Textract's standard TAX ExpenseType. Each tier is only tried once the previous one
 * found nothing, so a receipt with real CGST+SGST fields never falls through to a spurious
 * generic-GST or TAX match.
 */
final class TaxExtractor {

    private static final String FIELD_TAX = "TAX";
    private static final List<String> GST_COMPONENT_LABEL_KEYWORDS = List.of("CGST", "SGST", "IGST", "UTGST", "CESS");
    /**
     * Whole-word match: "CESS" must not match "PROCESSING CHARGES". Cess and UTGST are part of the
     * GST charged, so leaving them out under-reads the receipt's tax and flags a false mismatch.
     */
    private static final java.util.regex.Pattern GST_COMPONENT_LABEL =
            java.util.regex.Pattern.compile("(?<![A-Z])(" + String.join("|", GST_COMPONENT_LABEL_KEYWORDS) + ")(?![A-Z])");
    /**
     * Labels that contain a tax keyword but whose value is not a tax amount: registration numbers
     * (a GSTIN such as 29ABCDE1234F1Z5 would otherwise parse as 2912341), HSN/SAC codes and rate columns.
     */
    private static final List<String> NON_AMOUNT_LABEL_KEYWORDS =
            List.of("GSTIN", "GST NO", "GST NUMBER", "GST REG", "VAT NO", "VAT REG", "TIN", "HSN", "SAC", "RATE");

    /** Indian GSTIN: 2-digit state code, 10-character PAN, entity digit, 'Z', check character. */
    private static final java.util.regex.Pattern GSTIN =
            java.util.regex.Pattern.compile("\\b\\d{2}[A-Z]{5}\\d{4}[A-Z][A-Z\\d]Z[A-Z\\d]\\b");
    /**
     * The same shape found inside printed text. No word boundaries: spaces are removed first (OCR often splits the
     * number, "29ABCDE 1234F1Z5"), which also joins it to its label ("GST No 29..." becomes "GSTNO29..."), so a
     * boundary would reject it. Only a digit right before the 2-digit state code is ruled out.
     */
    private static final java.util.regex.Pattern GSTIN_IN_TEXT =
            java.util.regex.Pattern.compile("(?<!\\d)\\d{2}[A-Z]{5}\\d{4}[A-Z][A-Z\\d]Z[A-Z\\d]");

    /** Whether {@code value} (spaces ignored, any case) is GSTIN-shaped; returns it normalized, else null. */
    static String normalizeGstin(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.toUpperCase(Locale.ROOT).replaceAll("\\s", "");
        return GSTIN.matcher(normalized).matches() ? normalized : null;
    }
    private static final List<String> COMPONENT_CODES = List.of("CGST", "SGST", "UTGST", "IGST", "CESS");

    /**
     * The receipt's tax components as printed (CGST 900 + SGST 900), summed per code. Empty when
     * the receipt only shows one tax figure. Same field filtering as {@link #extract}.
     */
    List<com.expense_management_service.dto.ocr.OcrTaxComponent> extractComponents(ExpenseFieldIndex index) {
        java.util.Map<String, BigDecimal> byCode = new java.util.LinkedHashMap<>();
        for (ExpenseField field : index.allFields()) {
            String label = labelOf(field);
            if (label == null || !isTaxAmountField(field)) {
                continue;
            }
            String normalizedLabel = label.toUpperCase(Locale.ROOT);
            // CESS only as a whole word ("PROCESSING FEE" contains it).
            String code = COMPONENT_CODES.stream()
                    .filter(c -> "CESS".equals(c) ? normalizedLabel.matches(".*\\bCESS\\b.*") : normalizedLabel.contains(c))
                    .findFirst().orElse(null);
            if (code == null) {
                continue;
            }
            BigDecimal amount = ReceiptFieldParsingUtils.parseAmount(textOf(field), label);
            if (amount != null) {
                byCode.merge(code, amount.setScale(2, RoundingMode.HALF_UP), BigDecimal::add);
            }
        }
        return byCode.entrySet().stream()
                .map(e -> new com.expense_management_service.dto.ocr.OcrTaxComponent(e.getKey(), e.getValue()))
                .toList();
    }

    /**
     * The supplier's GSTIN: first one in a GSTIN-labelled field (its value or label text), else the first in any
     * field, else the first in the receipt's printed lines (the GSTIN line is often not one of Textract's summary
     * fields). A receipt can also print the buyer's GSTIN; the supplier's sits in the header, so the earliest wins.
     */
    String extractGstin(ExpenseFieldIndex index) {
        String anywhere = null;
        for (ExpenseField field : index.allFields()) {
            String label = labelOf(field);
            String found = gstinInText(textOf(field));
            if (found == null) {
                found = gstinInText(label);
            }
            if (found == null) {
                continue;
            }
            String letters = label == null ? "" : label.toUpperCase(Locale.ROOT).replaceAll("[^A-Z]", "");
            if (letters.contains("GSTIN") || letters.contains("GSTNO") || letters.contains("GSTNUMBER") || letters.contains("GSTREG")) {
                return found;
            }
            if (anywhere == null) {
                anywhere = found;
            }
        }
        if (anywhere != null) {
            return anywhere;
        }
        for (software.amazon.awssdk.services.textract.model.Block block : index.blocks()) {
            if (block.blockType() == software.amazon.awssdk.services.textract.model.BlockType.LINE) {
                String found = gstinInText(block.text());
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** First GSTIN printed in {@code text} (spaces ignored, any case), else null. */
    static String gstinInText(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        java.util.regex.Matcher m = GSTIN_IN_TEXT.matcher(text.toUpperCase(Locale.ROOT).replaceAll("\\s", ""));
        return m.find() ? m.group() : null;
    }

    ExtractionResult<BigDecimal> extract(ExpenseFieldIndex index) {
        ExtractionResult<BigDecimal> gstComponentSum = sumGstComponents(index.allFields());
        if (gstComponentSum.isPresent()) {
            return gstComponentSum;
        }

        ExtractionResult<BigDecimal> genericGst = firstLabeledAmount(index.allFields(), "GST");
        if (genericGst.isPresent()) {
            return genericGst;
        }

        ExtractionResult<BigDecimal> vat = firstLabeledAmount(index.allFields(), "VAT");
        if (vat.isPresent()) {
            return vat;
        }

        ExtractionResult<BigDecimal> serviceTax = firstLabeledAmount(index.allFields(), "SERVICE TAX");
        if (serviceTax.isPresent()) {
            return serviceTax;
        }

        ExpenseField taxField = index.firstByType(FIELD_TAX);
        BigDecimal taxAmount = ReceiptFieldParsingUtils.parseAmount(textOf(taxField), FIELD_TAX);
        if (taxAmount != null) {
            return ExtractionResult.of(taxAmount, normalizedConfidenceOf(taxField));
        }
        return taxLabelledAsTax(index.allFields());
    }

    /**
     * A tax line printed with a generic label such as "Tax / charges" or "Tax" when Textract did not type it as TAX.
     * The label must start with the word Tax, so "Taxable amount" (the subtotal) and "Tax ID" style identifiers are not read.
     */
    private static final java.util.regex.Pattern GENERIC_TAX_LABEL =
            java.util.regex.Pattern.compile("(?i)^\\s*tax\\b(?!able)");

    private ExtractionResult<BigDecimal> taxLabelledAsTax(List<ExpenseField> allFields) {
        for (ExpenseField field : allFields) {
            String label = labelOf(field);
            if (label == null || !GENERIC_TAX_LABEL.matcher(label).find() || !isTaxAmountField(field)) {
                continue;
            }
            BigDecimal amount = ReceiptFieldParsingUtils.parseAmount(textOf(field), label);
            if (amount != null) {
                return ExtractionResult.of(amount, normalizedConfidenceOf(field));
            }
        }
        return ExtractionResult.empty();
    }

    /** Indian GST receipts report CGST/SGST/IGST as separate label-matched OTHER-type fields rather than a single TAX line — their sum is the true tax, never just one component. */
    private ExtractionResult<BigDecimal> sumGstComponents(List<ExpenseField> allFields) {
        BigDecimal sum = null;
        List<BigDecimal> componentConfidences = new ArrayList<>();

        for (ExpenseField field : allFields) {
            String label = labelOf(field);
            if (label == null) {
                continue;
            }
            String normalizedLabel = label.toUpperCase(Locale.ROOT);
            boolean isGstComponent = GST_COMPONENT_LABEL.matcher(normalizedLabel).find();
            if (!isGstComponent || !isTaxAmountField(field)) {
                continue;
            }
            BigDecimal componentAmount = ReceiptFieldParsingUtils.parseAmount(textOf(field), label);
            if (componentAmount != null) {
                sum = sum == null ? componentAmount : sum.add(componentAmount);
                BigDecimal confidence = normalizedConfidenceOf(field);
                if (confidence != null) {
                    componentConfidences.add(confidence);
                }
            }
        }

        if (sum == null) {
            return ExtractionResult.empty();
        }
        BigDecimal averageConfidence = componentConfidences.isEmpty() ? null : average(componentConfidences);
        return ExtractionResult.of(sum.setScale(4, RoundingMode.HALF_UP), averageConfidence);
    }

    private ExtractionResult<BigDecimal> firstLabeledAmount(List<ExpenseField> allFields, String labelKeyword) {
        List<ExpenseField> matches = findAllFieldsByLabelContaining(allFields, labelKeyword);
        for (ExpenseField field : matches) {
            if (!isTaxAmountField(field)) {
                continue;
            }
            BigDecimal amount = ReceiptFieldParsingUtils.parseAmount(textOf(field), labelKeyword);
            if (amount != null) {
                return ExtractionResult.of(amount, normalizedConfidenceOf(field));
            }
        }
        return ExtractionResult.empty();
    }

    /** False for identifier and rate fields (GSTIN, HSN, "CGST Rate", a value such as "9%") that only look like tax lines. */
    private static boolean isTaxAmountField(ExpenseField field) {
        String label = labelOf(field);
        // Whole-word match on a punctuation-free label, so "GSTIN:" and "GST No." match but "SGST" doesn't hit "GST NO".
        String wordLabel = " " + (label == null ? "" : label.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", " ").trim()) + " ";
        if (NON_AMOUNT_LABEL_KEYWORDS.stream().anyMatch(keyword -> wordLabel.contains(" " + keyword + " "))) {
            return false;
        }
        String text = textOf(field);
        return text == null || !text.contains("%");
    }

    private BigDecimal average(List<BigDecimal> values) {
        BigDecimal total = BigDecimal.ZERO;
        for (BigDecimal value : values) {
            total = total.add(value);
        }
        return total.divide(BigDecimal.valueOf(values.size()), 4, RoundingMode.HALF_UP);
    }
}
