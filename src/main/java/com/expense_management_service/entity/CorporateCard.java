package com.expense_management_service.entity;

import com.expense_management_service.enums.CorporateCardStatus;
import com.expense_management_service.enums.CorporateCardType;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * A company-paid card that Admin/Finance registers and assigns to employees. Spend on it is never reimbursed to the
 * employee (see {@code EmployeePaymentMethod.COMPANY_CARD}).
 * <p>
 * Only the last four digits are stored. The full card number, CVV and expiry are never stored, accepted or shown
 * (keeps EMS out of PCI-DSS scope).
 */
@Entity
@Table(name = "corporate_card", uniqueConstraints = {
        @UniqueConstraint(name = "uk_corporate_card_nickname", columnNames = "nickname")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@ToString
public class CorporateCard {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "card_id", updatable = false, nullable = false)
    @EqualsAndHashCode.Include
    private UUID cardId;

    /** Short unique name people recognise the card by, e.g. "Travel Pool Card 2". */
    @Column(name = "nickname", length = 100, nullable = false)
    private String nickname;

    /** Last four digits of the card number: the only part of the number ever stored. */
    @Column(name = "last_four", length = 4, nullable = false)
    private String lastFour;

    /** Network code from the card network master (Masters > Card Configuration > Networks), e.g. VISA. */
    @Column(name = "network", length = 20, nullable = false)
    private String network;

    @Column(name = "issuing_bank", length = 100, nullable = false)
    private String issuingBank;

    @Enumerated(EnumType.STRING)
    @Column(name = "card_type", length = 20, nullable = false)
    private CorporateCardType cardType;

    /** Billing currency of the card. Optional. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "currency_id")
    @ToString.Exclude
    private Currency currency;

    /**
     * Legacy settlement GL account. V54 drops this column, but it is still NOT NULL on databases where V54 has not
     * been run, so a new card must carry a value or the insert fails. Not used anywhere else; set once on create.
     */
    @Column(name = "gl_account_id", updatable = false)
    @ToString.Exclude
    private UUID legacyGlAccountId;

    /**
     * Dedicated cost center of a pooled card (e.g. a "Marketing Events" card always bills Marketing). Optional, and only
     * for {@link CorporateCardType#SHARED_POOL}: when null, a pooled card's spend takes the cost center of the trip it
     * is checked out for. A named ({@link CorporateCardType#INDIVIDUAL}) card never carries one: its spend takes the
     * holder's home cost center. See {@code CorporateCardServiceImpl#defaultCostCenter}.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cost_center_id")
    @ToString.Exclude
    private CostCenter costCenter;

    /** The card configuration (Masters) the card was onboarded from; null for cards added before configurations. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "card_profile_id")
    @ToString.Exclude
    private CorporateCardProfile profile;

    @Column(name = "credit_limit", precision = 19, scale = 4)
    private BigDecimal creditLimit;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 20, nullable = false)
    @Builder.Default
    private CorporateCardStatus status = CorporateCardStatus.ACTIVE;

    /** Why the card was last blocked, reactivated or closed; null while its status has never changed. */
    @Column(name = "status_reason", length = 500)
    private String statusReason;

    @Column(name = "notes", length = 500)
    private String notes;

    @Column(name = "created_by", length = 255)
    private String createdBy;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    /** "•••• 4321" - the masked number every screen shows. */
    public String maskedNumber() {
        return "•••• " + lastFour;
    }

    /** "HDFC Bank VISA •••• 4321 (Travel Pool Card 2)" - the one label every screen shows for this card. */
    public String displayLabel() {
        return issuingBank + " " + network + " " + maskedNumber() + " (" + nickname + ")";
    }
}
