package com.shieldpay.fraud.ml;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Drift over a rolling period, counted per hour. Comparing one single hour with a whole day of training data reports
 * the time of day as drift: nobody shops at four in the morning.
 */
public final class DriftWindow {

    private record Hour(long number, Drift counts) {}

    private final ModelPackage.Reference reference;
    private final int hours;
    private final Deque<Hour> window = new ArrayDeque<>();

    public DriftWindow(ModelPackage.Reference reference, Duration length) {
        this.reference = reference;
        this.hours = (int) length.toHours();
    }

    public void add(long epochSecond, float[] input, double probability) {
        hour(epochSecond / 3600).add(input, probability);
    }

    private synchronized Drift hour(long number) {
        if (window.isEmpty() || window.getLast().number < number) {
            window.addLast(new Hour(number, new Drift(reference)));
            while (window.getFirst().number <= number - hours) {
                window.removeFirst();
            }
        }
        return window.getLast().counts;
    }

    public synchronized Drift.Result compare() {
        Drift total = new Drift(reference);
        window.forEach(h -> total.add(h.counts));
        return total.compare();
    }
}
