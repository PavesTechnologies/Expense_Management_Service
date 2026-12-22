package com.expense_management_service.dto.response;

import java.util.UUID;

/**
 * The cost center a corporate card's spend is charged to, and where it came from ({@code source}):
 * <ul>
 *   <li>{@link #HOME}: a named card without its own cost center, so the holder's home cost center (their department's).</li>
 *   <li>{@link #CARD}: a pooled card with its own dedicated cost center.</li>
 *   <li>{@link #TRIP}: a pooled card without one, so the cost center of the trip it is checked out for.</li>
 * </ul>
 */
public record CardCostCenterResponse(UUID costCenterId, String costCenterCode, String costCenterName, String source) {
    public static final String HOME = "HOME";
    public static final String CARD = "CARD";
    public static final String TRIP = "TRIP";
}
