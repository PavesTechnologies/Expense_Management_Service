package com.expense_management_service.config;

import com.expense_management_service.entity.CardNetworkMaster;
import com.expense_management_service.repository.CardNetworkMasterRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Fills the card network master the first time the service starts with an empty master. The first six codes are the
 * ones cards already stored before the master existed (the old CardNetwork enum), so every existing card links to it.
 * Runs only while the master is empty. Turn off with {@code xms.seed.card-networks.enabled=false}.
 */
@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "xms.seed.card-networks.enabled", havingValue = "true", matchIfMissing = true)
public class CardNetworkSeeder implements ApplicationRunner {

    /** [code, name]. */
    static final List<String[]> DEFAULT_NETWORKS = List.of(
            new String[]{"VISA", "Visa"},
            new String[]{"MASTERCARD", "Mastercard"},
            new String[]{"RUPAY", "RuPay"},
            new String[]{"AMEX", "American Express"},
            new String[]{"DINERS", "Diners Club"},
            new String[]{"OTHER", "Other"},
            new String[]{"DISCOVER", "Discover"},
            new String[]{"JCB", "JCB"},
            new String[]{"UNIONPAY", "UnionPay"}
    );

    private final CardNetworkMasterRepository networkRepository;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        try {
            if (networkRepository.count() > 0) {
                return;
            }
            networkRepository.saveAll(DEFAULT_NETWORKS.stream()
                    .map(n -> CardNetworkMaster.builder().networkCode(n[0]).networkName(n[1]).active(true).createdBy("SYSTEM").build())
                    .toList());
            log.info("Card network master was empty: added {} default networks", DEFAULT_NETWORKS.size());
        } catch (RuntimeException e) {
            log.warn("Could not seed the card network master: {}", e.getMessage());
        }
    }
}
