package com.expense_management_service.entity;

import com.expense_management_service.enums.CorporateCardType;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Card configuration (Masters): a kind of corporate card the company holds, e.g. "HDFC Corporate Platinum" - its type,
 * issuing bank, network, billing currency, default cost center and default limit. When Finance onboards a card it picks
 * a configuration and the card takes these values, so every card of that kind is recorded the same way.
 */
@Entity
@Table(name = "corporate_card_profile", uniqueConstraints = {
        @UniqueConstraint(name = "uk_corporate_card_profile_name", columnNames = "name")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@ToString
public class CorporateCardProfile {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "profile_id", updatable = false, nullable = false)
    @EqualsAndHashCode.Include
    private UUID profileId;

    /** Card name, e.g. "HDFC Corporate Platinum". Unique. */
    @Column(name = "name", length = 100, nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "card_type", length = 20, nullable = false)
    private CorporateCardType cardType;

    /** Network code from the card network master (Masters > Card Configuration > Networks), e.g. VISA. */
    @Column(name = "network", length = 20, nullable = false)
    private String network;

    @Column(name = "issuing_bank", length = 100, nullable = false)
    private String issuingBank;

    /** Billing currency from the Currency master; null = the organization base currency. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "currency_id")
    @ToString.Exclude
    private Currency currency;

    /**
     * Default cost center (from the Cost Center master) for pooled cards of this kind; null = the trip's cost center.
     * Never set for a named card: its spend takes the holder's home cost center.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cost_center_id")
    @ToString.Exclude
    private CostCenter costCenter;

    /** Limit a new card of this kind starts with; Finance can change it per card. */
    @Column(name = "default_credit_limit", precision = 19, scale = 4)
    private BigDecimal defaultCreditLimit;

    /** Inactive configurations stay on the cards that use them but cannot be picked for new cards. */
    @Column(name = "active", nullable = false)
    @Builder.Default
    private boolean active = true;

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
}
