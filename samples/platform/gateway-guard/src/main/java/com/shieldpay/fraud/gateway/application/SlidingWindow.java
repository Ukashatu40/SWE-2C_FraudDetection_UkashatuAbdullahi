package com.shieldpay.fraud.gateway.application;

/**
 * Sliding window counter: the count of the current window plus the part of the previous window that a window ending now
 * still covers. Two numbers per limit, however many requests there are. The same rules are in limits.lua.
 *
 * <p>Unlike a plain counter per second it allows no double burst where two windows meet. The estimate assumes that the
 * requests of the previous window were spread evenly. A client that sends all of them at its end and then goes on slowly
 * can get up to twice the limit inside one window length, but never more than the limit at once.
 */
public record SlidingWindow(long index, long current, long previous) {

    static final SlidingWindow EMPTY = new SlidingWindow(0, 0, 0);

    SlidingWindow at(long nowMs, long windowMs) {
        long i = nowMs / windowMs;
        return i == index ? this : new SlidingWindow(i, 0, i == index + 1 ? current : 0);
    }

    double used(long nowMs, long windowMs) {
        return current + previous * (1 - (double) (nowMs % windowMs) / windowMs);
    }

    SlidingWindow plusOne() {
        return new SlidingWindow(index, current + 1, previous);
    }

    /** Until enough of the previous window has left, or the next window begins. */
    long waitMs(long nowMs, long windowMs, long max) {
        long toEnd = windowMs - nowMs % windowMs;
        double tooMany = used(nowMs, windowMs) + 1 - max;
        if (tooMany <= 0) {
            return 0;
        }
        double perMs = (double) previous / windowMs;
        return perMs * toEnd >= tooMany ? (long) Math.ceil(tooMany / perMs) : toEnd;
    }
}
