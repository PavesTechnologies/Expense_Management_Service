package com.expense_management_service.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Card network master (Masters > Card Configuration > Networks), e.g. VISA / Visa. Card configurations and cards
 * store the network's code in {@code network}; it must be an active network from this master when it is chosen.
 * The code never changes once created (cards keep it); the display name can.
 */
@Entity
@Table(name = "card_network", uniqueConstraints = {
        @UniqueConstraint(name = "uk_card_network_code", columnNames = "network_code"),
        @UniqueConstraint(name = "uk_card_network_name", columnNames = "network_name")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CardNetworkMaster {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "network_id", updatable = false, nullable = false)
    private UUID networkId;

    /** Stored on cards, e.g. VISA. Upper case; fixed once created. */
    @Column(name = "network_code", length = 20, nullable = false, updatable = false)
    private String networkCode;

    /** Shown to people, e.g. Visa. */
    @Column(name = "network_name", length = 100, nullable = false)
    private String networkName;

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
