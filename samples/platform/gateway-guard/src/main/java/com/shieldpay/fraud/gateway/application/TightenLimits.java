package com.shieldpay.fraud.gateway.application;

import com.shieldpay.fraud.gateway.application.Contracts.Adaptive;

/**
 * The adaptive tier. An alert about the fraud rate of one client halves its payment limit until the alert ends or no
 * longer repeats. Only a registered client can be named, so a wrong alert cannot fill the store.
 */
public final class TightenLimits {

    private final Contracts contracts;
    private final Clients clients;
    private final SharedCounters counters;
    private final Observer observer;

    public TightenLimits(Contracts contracts, Clients clients, SharedCounters counters, Observer observer) {
        this.contracts = contracts;
        this.clients = clients;
        this.counters = counters;
        this.observer = observer;
    }

    /** False when the alert is not for this service. */
    public boolean onAlert(String alert, String clientId, boolean active) {
        Adaptive rule = contracts.adaptive();
        if (!rule.alert().equals(alert) || clients.find(clientId).isEmpty()) {
            return false;
        }
        String key = contracts.adaptiveKey(clientId);
        if (active) {
            counters.tighten(key, rule.factor(), rule.expiresAfter());
        } else {
            counters.release(key);
        }
        observer.tightened(clientId, rule.factor(), active);
        return true;
    }
}
