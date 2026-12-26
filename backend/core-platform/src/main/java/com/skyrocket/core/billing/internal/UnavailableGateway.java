package com.skyrocket.core.billing.internal;

import com.skyrocket.core.billing.GatewayRequest;
import com.skyrocket.core.billing.GatewayStatus;
import com.skyrocket.core.billing.MobileMoneyGateway;
import com.skyrocket.core.billing.PaymentGatewayException;
import com.skyrocket.core.billing.PaymentNotification;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.util.Map;

/** Aucun fournisseur configuré : toute demande échoue (503 {@code PAYMENT_UNAVAILABLE}). */
public class UnavailableGateway implements MobileMoneyGateway {

    @Override
    public String provider() {
        return "none";
    }

    @Override
    public void request(GatewayRequest request) {
        throw new PaymentGatewayException("aucun fournisseur de paiement configuré");
    }

    @Override
    public GatewayStatus status(String reference) {
        throw new PaymentGatewayException("aucun fournisseur de paiement configuré");
    }

    @Override
    public void cancel(String reference) {
        throw new PaymentGatewayException("aucun fournisseur de paiement configuré");
    }

    @Override
    public PaymentNotification parse(Map<String, String> headers, byte[] body) {
        throw new BusinessException(ErrorCode.AUTHENTICATION_REQUIRED, LocalizedMessage.of(
                "Aucun fournisseur de paiement configuré : notification refusée.",
                "No payment provider configured: notification refused."));
    }
}
