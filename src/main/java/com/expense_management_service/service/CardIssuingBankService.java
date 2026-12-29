package com.expense_management_service.service;

import com.expense_management_service.dto.request.CardIssuingBankRequest;
import com.expense_management_service.dto.response.CardIssuingBankResponse;

import java.util.List;
import java.util.UUID;

/** Bank master for corporate cards. */
public interface CardIssuingBankService {

    /** Every bank, or only the active ones (for the forms). Sorted by name. */
    List<CardIssuingBankResponse> list(boolean activeOnly);

    CardIssuingBankResponse create(CardIssuingBankRequest request);

    /** Renaming a bank also renames it on the configurations and cards that use it. */
    CardIssuingBankResponse update(UUID bankId, CardIssuingBankRequest request);

    CardIssuingBankResponse setActive(UUID bankId, boolean active);

    /** Only a bank no configuration or card uses; otherwise deactivate it. */
    void delete(UUID bankId);

    /**
     * The master's spelling of a bank chosen on a configuration or card. It must be an active bank, unless it is the
     * value the record already had ({@code previous}), which may stay even if the bank was deactivated or is not in
     * the master (older records).
     */
    String requireActiveBank(String bankName, String previous);
}
