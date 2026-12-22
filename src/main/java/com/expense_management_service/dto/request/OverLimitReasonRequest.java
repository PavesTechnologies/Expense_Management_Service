package com.expense_management_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Body of the call that changes the employee's reason for going over a company card's trip spending limit. */
public record OverLimitReasonRequest(
        @NotBlank @Size(max = 2000) String overLimitReason
) {
}
