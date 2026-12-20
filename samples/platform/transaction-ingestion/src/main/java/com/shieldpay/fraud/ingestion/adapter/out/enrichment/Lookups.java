package com.shieldpay.fraud.ingestion.adapter.out.enrichment;

import com.shieldpay.fraud.client.GuardedCall;
import com.shieldpay.fraud.client.ServicePolicies;
import com.shieldpay.fraud.common.v1.DeviceEnrichment;
import com.shieldpay.fraud.common.v1.IpEnrichment;
import com.shieldpay.fraud.common.v1.Money;
import com.shieldpay.fraud.common.v1.ProfileSummary;
import com.shieldpay.fraud.ingestion.application.Enrichment;
import com.shieldpay.fraud.services.v1.CustomerProfileServiceGrpc;
import com.shieldpay.fraud.services.v1.GetProfileRequest;
import com.shieldpay.fraud.services.v1.GetProfileResponse;
import io.grpc.Channel;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Optional;

/**
 * The lookups that exist. customer-profile is called and falls back while it is not there. The device service and the
 * place of an IP address need a provider, and exchange rates need reference-data, so they report "not available".
 */
public final class Lookups implements Enrichment {

    private static final String BASE_CURRENCY = "INR";

    private final GuardedCall<GetProfileRequest, GetProfileResponse> profiles;

    public Lookups(Channel customerProfile, ServicePolicies policies, MeterRegistry metrics) {
        this.profiles = new GuardedCall<>(customerProfile, CustomerProfileServiceGrpc.getGetProfileMethod(), policies, metrics);
    }

    @Override
    public Optional<ProfileSummary> profile(String cardRef) {
        return profiles.call(GetProfileRequest.newBuilder().setCardNumberHash(cardRef).build()).map(GetProfileResponse::getProfile);
    }

    @Override
    public Optional<DeviceEnrichment> device(String fingerprintId, String ipAddress) {
        return Optional.empty();
    }

    @Override
    public Optional<IpEnrichment> location(String ipAddress) {
        return Optional.empty();
    }

    @Override
    public Optional<Money> inBaseCurrency(Money amount) {
        return amount.getCurrency().equals(BASE_CURRENCY) ? Optional.of(amount) : Optional.empty();
    }
}
