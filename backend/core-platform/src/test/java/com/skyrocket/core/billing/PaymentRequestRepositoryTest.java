package com.skyrocket.core.billing;

import static com.skyrocket.core.billing.BillingFixtures.AGENT;
import static com.skyrocket.core.common.tenancy.TenantContext.callAs;
import static org.assertj.core.api.Assertions.assertThat;

import com.skyrocket.core.messaging.internal.MemoryMessageBox;
import com.skyrocket.core.quote.Quote;
import com.skyrocket.core.quote.QuoteFixtures;
import com.skyrocket.core.quote.QuoteService;
import com.skyrocket.core.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class PaymentRequestRepositoryTest extends IntegrationTest {

    @Autowired
    PaymentService payments;

    @Autowired
    PaymentRequestRepository repository;

    @Autowired
    QuoteService quotes;

    @Autowired
    MemoryMessageBox box;

    @Test
    void une_demande_se_relit_et_reste_dans_son_locataire() {
        BillingFixtures fixtures = BillingFixtures.withMerchant(quotes, box);
        Quote ready = fixtures.ready();
        PaymentRequest request = fixtures.as(() -> payments.request(AGENT, ready.id(), PaymentInput.mobile(fixtures.phone)));

        PaymentRequest read = fixtures.as(() -> repository.find(request.id())).orElseThrow();
        assertThat(read).isEqualTo(request);
        assertThat(fixtures.as(() -> repository.listBySubject("QUOTE", ready.id()))).containsExactly(request);

        java.util.UUID other = QuoteFixtures.tenant();
        assertThat(callAs(other, () -> repository.find(request.id()))).isEmpty();
        assertThat(callAs(other, () -> repository.listBySubject("QUOTE", ready.id()))).isEmpty();

        PaymentRequestRepository.Lookup lookup = repository.lookup(request.reference()).orElseThrow();
        assertThat(lookup.tenantId()).isEqualTo(fixtures.tenant);
        assertThat(lookup.requestId()).isEqualTo(request.id());
        assertThat(lookup.open()).isTrue();
    }
}
