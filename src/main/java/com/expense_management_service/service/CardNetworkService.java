package com.expense_management_service.service;

import com.expense_management_service.dto.request.CardNetworkRequest;
import com.expense_management_service.dto.response.CardNetworkResponse;

import java.util.List;
import java.util.UUID;

/** Card network master. */
public interface CardNetworkService {

    List<CardNetworkResponse> list(boolean activeOnly);

    CardNetworkResponse create(CardNetworkRequest request);

    /** Renames the network; its code is fixed. */
    CardNetworkResponse update(UUID networkId, CardNetworkRequest request);

    CardNetworkResponse setActive(UUID networkId, boolean active);

    /** Only a network no configuration or card uses; otherwise deactivate it. */
    void delete(UUID networkId);

    /**
     * The code of a network chosen on a configuration or card (upper case). It must be an active network, unless it is
     * the value the record already had ({@code previous}).
     */
    String requireActiveNetwork(String networkCode, String previous);
}
