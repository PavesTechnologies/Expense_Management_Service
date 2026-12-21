package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.common.exception.DuplicateResourceException;
import com.expense_management_service.common.exception.ResourceInUseException;
import com.expense_management_service.common.exception.ResourceNotFoundException;
import com.expense_management_service.dto.request.CardIssuingBankRequest;
import com.expense_management_service.dto.response.CardIssuingBankResponse;
import com.expense_management_service.entity.CardIssuingBank;
import com.expense_management_service.repository.CardIssuingBankRepository;
import com.expense_management_service.repository.CorporateCardProfileRepository;
import com.expense_management_service.repository.CorporateCardRepository;
import com.expense_management_service.security.CurrentUserService;
import com.expense_management_service.service.CardIssuingBankService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class CardIssuingBankServiceImpl implements CardIssuingBankService {

    private final CardIssuingBankRepository bankRepository;
    private final CorporateCardProfileRepository profileRepository;
    private final CorporateCardRepository cardRepository;
    private final CurrentUserService currentUserService;

    @Override
    @Transactional(readOnly = true)
    public List<CardIssuingBankResponse> list(boolean activeOnly) {
        List<CardIssuingBank> banks = activeOnly
                ? bankRepository.findByActiveTrueOrderByBankNameAsc()
                : bankRepository.findAllByOrderByBankNameAsc();
        return banks.stream().map(this::toResponse).toList();
    }

    @Override
    public CardIssuingBankResponse create(CardIssuingBankRequest request) {
        String name = request.bankName().trim();
        String code = code(request.bankCode());
        assertFree(name, code, null);
        CardIssuingBank bank = CardIssuingBank.builder()
                .bankName(name).bankCode(code).active(true).createdBy(currentUserService.getActorId()).build();
        CardIssuingBank saved = bankRepository.save(bank);
        log.info("Added card bank {} ({})", saved.getBankId(), name);
        return toResponse(saved);
    }

    @Override
    public CardIssuingBankResponse update(UUID bankId, CardIssuingBankRequest request) {
        CardIssuingBank bank = find(bankId);
        String name = request.bankName().trim();
        String code = code(request.bankCode());
        assertFree(name, code, bankId);
        String oldName = bank.getBankName();
        bank.setBankName(name);
        bank.setBankCode(code);
        CardIssuingBank saved = bankRepository.save(bank);
        if (!oldName.equals(name)) {
            int profiles = profileRepository.renameIssuingBank(oldName, name);
            int cards = cardRepository.renameIssuingBank(oldName, name);
            log.info("Renamed card bank {} -> {} on {} configuration(s) and {} card(s)", oldName, name, profiles, cards);
        }
        return toResponse(saved);
    }

    @Override
    public CardIssuingBankResponse setActive(UUID bankId, boolean active) {
        CardIssuingBank bank = find(bankId);
        bank.setActive(active);
        return toResponse(bankRepository.save(bank));
    }

    @Override
    public void delete(UUID bankId) {
        CardIssuingBank bank = find(bankId);
        long configurations = profileRepository.countByIssuingBankIgnoreCase(bank.getBankName());
        long cards = cardRepository.countByIssuingBankIgnoreCase(bank.getBankName());
        if (configurations + cards > 0) {
            throw new ResourceInUseException(bank.getBankName() + " is used by " + configurations + " configuration(s) and "
                    + cards + " card(s). Deactivate it instead, so they keep their bank.");
        }
        bankRepository.delete(bank);
        log.info("Deleted card bank {} ({})", bankId, bank.getBankName());
    }

    @Override
    @Transactional(readOnly = true)
    public String requireActiveBank(String bankName, String previous) {
        if (bankName == null || bankName.isBlank()) {
            throw new BusinessRuleViolationException("Choose the issuing bank.");
        }
        String name = bankName.trim();
        if (previous != null && previous.equalsIgnoreCase(name)) {
            return previous; // unchanged: may stay even if deactivated or not in the master (older records)
        }
        CardIssuingBank bank = bankRepository.findByBankNameIgnoreCase(name).orElseThrow(() ->
                new BusinessRuleViolationException("\"" + name + "\" is not in the bank master. Add it under Masters > Card"
                        + " Configuration > Banks, or choose another bank."));
        if (!bank.isActive()) {
            throw new BusinessRuleViolationException(bank.getBankName() + " is inactive in the bank master and cannot be chosen.");
        }
        return bank.getBankName();
    }

    // ------------------------------------------------------------------ helpers

    private static String code(String code) {
        return code == null || code.isBlank() ? null : code.trim().toUpperCase();
    }

    private void assertFree(String name, String code, UUID currentId) {
        bankRepository.findByBankNameIgnoreCase(name).ifPresent(b -> {
            if (!Objects.equals(b.getBankId(), currentId)) {
                throw new DuplicateResourceException("A bank named \"" + name + "\" already exists.");
            }
        });
        if (code != null) {
            bankRepository.findByBankCodeIgnoreCase(code).ifPresent(b -> {
                if (!Objects.equals(b.getBankId(), currentId)) {
                    throw new DuplicateResourceException("Bank code " + code + " is already used by " + b.getBankName() + ".");
                }
            });
        }
    }

    private CardIssuingBank find(UUID bankId) {
        return bankRepository.findById(bankId)
                .orElseThrow(() -> new ResourceNotFoundException("Bank not found with id: " + bankId));
    }

    private CardIssuingBankResponse toResponse(CardIssuingBank b) {
        return new CardIssuingBankResponse(b.getBankId(), b.getBankName(), b.getBankCode(), b.isActive(),
                profileRepository.countByIssuingBankIgnoreCase(b.getBankName()),
                cardRepository.countByIssuingBankIgnoreCase(b.getBankName()),
                b.getCreatedBy(), b.getCreatedAt(), b.getUpdatedAt());
    }
}
