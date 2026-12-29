package com.expense_management_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Add a card network, or rename one (the code cannot change once created). */
public record CardNetworkRequest(
        @NotBlank @Size(max = 20) @Pattern(regexp = "[A-Za-z0-9_-]+", message = "letters, digits, - or _ only") String networkCode,
        @NotBlank @Size(max = 100) String networkName
) {
}
