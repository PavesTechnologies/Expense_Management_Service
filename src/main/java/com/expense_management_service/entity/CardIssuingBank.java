package com.expense_management_service.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Bank master for corporate cards (Masters > Card Configuration > Banks). Card configurations and cards store the
 * bank's name in {@code issuing_bank}; it must be an active bank from this master when it is chosen.
 */
@Entity
@Table(name = "card_issuing_bank", uniqueConstraints = {
        @UniqueConstraint(name = "uk_card_issuing_bank_name", columnNames = "bank_name"),
        @UniqueConstraint(name = "uk_card_issuing_bank_code", columnNames = "bank_code")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CardIssuingBank {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "bank_id", updatable = false, nullable = false)
    private UUID bankId;

    @Column(name = "bank_name", length = 100, nullable = false)
    private String bankName;

    /** Short code, e.g. HDFC; optional. */
    @Column(name = "bank_code", length = 20)
    private String bankCode;

    @Builder.Default
    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Column(name = "created_by", length = 255)
    private String createdBy;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
