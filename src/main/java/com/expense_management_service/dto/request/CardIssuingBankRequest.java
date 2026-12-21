package com.expense_management_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Add or rename a bank in the card bank master. */
public record CardIssuingBankRequest(
        @NotBlank @Size(max = 100) String bankName,
        @Size(max = 20) @Pattern(regexp = "^$|[A-Za-z0-9_-]+", message = "letters, digits, - or _ only") String bankCode
) {
}
