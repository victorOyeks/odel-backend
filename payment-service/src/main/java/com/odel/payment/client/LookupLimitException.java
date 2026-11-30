package com.odel.payment.client;

/** Paystack refused an account-name lookup because the key's daily lookup limit is used up (test mode allows 3 a day). */
public class LookupLimitException extends GatewayException {
    public LookupLimitException(String message) {
        super(message, true);
    }
}
