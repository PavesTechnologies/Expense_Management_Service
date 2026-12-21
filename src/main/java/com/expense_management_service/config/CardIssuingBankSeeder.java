package com.expense_management_service.config;

import com.expense_management_service.entity.CardIssuingBank;
import com.expense_management_service.repository.CardIssuingBankRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Fills the corporate card bank master with the common card-issuing banks the first time the service starts with an
 * empty master. Runs only while the master is empty, so banks an admin later removes or renames are left alone.
 * Turn off with {@code xms.seed.card-banks.enabled=false}.
 */
@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "xms.seed.card-banks.enabled", havingValue = "true", matchIfMissing = true)
public class CardIssuingBankSeeder implements ApplicationRunner {

    /** [name, code]. Names match what existing cards use (e.g. "SBI Card"), so they link to the master as they are. */
    static final List<String[]> DEFAULT_BANKS = List.of(
            new String[]{"HDFC Bank", "HDFC"},
            new String[]{"ICICI Bank", "ICICI"},
            new String[]{"SBI Card", "SBI"},
            new String[]{"Axis Bank", "AXIS"},
            new String[]{"Kotak Mahindra Bank", "KOTAK"},
            new String[]{"IndusInd Bank", "INDUSIND"},
            new String[]{"Yes Bank", "YES"},
            new String[]{"IDFC FIRST Bank", "IDFCFIRST"},
            new String[]{"RBL Bank", "RBL"},
            new String[]{"Federal Bank", "FEDERAL"},
            new String[]{"AU Small Finance Bank", "AUSFB"},
            new String[]{"Bank of Baroda", "BOB"},
            new String[]{"Punjab National Bank", "PNB"},
            new String[]{"Canara Bank", "CANARA"},
            new String[]{"Union Bank of India", "UBI"},
            new String[]{"Bank of India", "BOI"},
            new String[]{"Indian Bank", "INDIAN"},
            new String[]{"Standard Chartered", "SCB"},
            new String[]{"HSBC", "HSBC"},
            new String[]{"Citibank", "CITI"},
            new String[]{"DBS Bank", "DBS"},
            new String[]{"American Express", "AMEX"}
    );

    private final CardIssuingBankRepository bankRepository;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        try {
            if (bankRepository.count() > 0) {
                return;
            }
            bankRepository.saveAll(DEFAULT_BANKS.stream()
                    .map(b -> CardIssuingBank.builder().bankName(b[0]).bankCode(b[1]).active(true).createdBy("SYSTEM").build())
                    .toList());
            log.info("Card bank master was empty: added {} default banks", DEFAULT_BANKS.size());
        } catch (RuntimeException e) {
            // Never stop the service from starting over reference data.
            log.warn("Could not seed the card bank master: {}", e.getMessage());
        }
    }
}
