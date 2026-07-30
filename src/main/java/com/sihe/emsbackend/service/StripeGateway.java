package com.sihe.emsbackend.service;

import com.stripe.exception.StripeException;
import com.stripe.model.Refund;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import com.stripe.param.RefundCreateParams;
import com.stripe.param.checkout.SessionCreateParams;
import org.springframework.stereotype.Component;

/**
 * Narrow boundary around Stripe's static SDK entry points. Keeping provider I/O
 * here makes the payment state machine deterministic and independently testable.
 */
@Component
public class StripeGateway {

    public Session createCheckout(SessionCreateParams params, RequestOptions options) throws StripeException {
        return Session.create(params, options);
    }

    public Session retrieveCheckout(String sessionId, RequestOptions options) throws StripeException {
        return Session.retrieve(sessionId, options);
    }

    public Session expireCheckout(Session session, RequestOptions options) throws StripeException {
        return session.expire(options);
    }

    public Refund createRefund(RefundCreateParams params, RequestOptions options) throws StripeException {
        return Refund.create(params, options);
    }
}
