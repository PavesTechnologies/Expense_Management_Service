package com.expense_management_service.entity;

import com.expense_management_service.enums.EmployeePaymentMethod;
import com.expense_management_service.enums.TaxSource;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** One missing expense on a supplementary claim. Receipts attach to it through the receipt's claim-item link. */
@Entity
@Table(name = "supplementary_claim_item")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@ToString(exclude = "claim")
public class SupplementaryClaimItem {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "claim_item_id", updatable = false, nullable = false)
    @EqualsAndHashCode.Include
    private UUID claimItemId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "claim_id", nullable = false)
    private SupplementaryExpenseClaim claim;

    @Column(name = "expense_date", nullable = false)
    private LocalDate expenseDate;

    @Column(name = "category_id", nullable = false)
    private UUID categoryId;

    @Column(name = "merchant_name", length = 255)
    private String merchantName;

    @Column(name = "description", length = 500)
    private String description;

    @Column(name = "amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "currency_code", nullable = false, length = 3)
    private String currencyCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "employee_payment_method", length = 32)
    private EmployeePaymentMethod employeePaymentMethod;

    @Column(name = "notes", length = 500)
    private String notes;

    // ---- Tax, worked out by the same engine as a report line item (amount is tax-inclusive). ----

    @Column(name = "tax_code_id")
    private UUID taxCodeId;

    @Column(name = "tax_code", length = 50)
    private String taxCode;

    @Column(name = "tax_rate_percent", precision = 9, scale = 4)
    private BigDecimal taxRatePercent;

    /** What the tax code says; null when no code applies. */
    @Column(name = "calculated_tax_amount", precision = 19, scale = 4)
    private BigDecimal calculatedTaxAmount;

    /** The final tax: the calculation, or what the receipt shows when it differs beyond rounding. */
    @Column(name = "tax_amount", precision = 19, scale = 4)
    private BigDecimal taxAmount;

    /** amount - taxAmount. */
    @Column(name = "net_amount", precision = 19, scale = 4)
    private BigDecimal netAmount;

    @Enumerated(EnumType.STRING)
    @Column(name = "tax_source", length = 30)
    private TaxSource taxSource;

    @Column(name = "tax_override_reason", length = 500)
    private String taxOverrideReason;

    @Column(name = "itc_recoverable_percent", precision = 9, scale = 4)
    private BigDecimal itcRecoverablePercent;

    @Column(name = "recoverable_tax_amount", precision = 19, scale = 4)
    private BigDecimal recoverableTaxAmount;

    @Column(name = "supplier_gstin", length = 15)
    private String supplierGstin;

    @Column(name = "invoice_number", length = 60)
    private String invoiceNumber;

    // ---- Client billing, checked the same way as a report line item. ----

    @Column(name = "client_billable")
    private Boolean clientBillable;

    @Column(name = "project_id")
    private UUID projectId;

    @Column(name = "resolved_client_id")
    private UUID resolvedClientId;

    @Column(name = "resolved_client_name", length = 255)
    private String resolvedClientName;
}
