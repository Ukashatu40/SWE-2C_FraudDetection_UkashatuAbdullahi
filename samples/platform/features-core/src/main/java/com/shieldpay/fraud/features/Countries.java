package com.shieldpay.fraud.features;

import java.util.Map;
import java.util.Set;

/** Country centroids, for distances that only need to be roughly right. */
public record Countries(Map<String, Place> places) {

    public record Place(double latitude, double longitude, Set<String> neighbours) {}

    /** Great-circle distance in km, 0 for the same or a neighbouring country, null when a country is unknown. */
    public Double distanceKm(String a, String b) {
        Place x = places.get(a);
        Place y = places.get(b);
        if (x == null || y == null) {
            return null;
        }
        if (a.equals(b) || x.neighbours().contains(b) || y.neighbours().contains(a)) {
            return 0.0;
        }
        double p1 = Math.toRadians(x.latitude());
        double p2 = Math.toRadians(y.latitude());
        double dl = Math.toRadians(y.longitude() - x.longitude());
        double h = Math.pow(Math.sin((p2 - p1) / 2), 2) + Math.cos(p1) * Math.cos(p2) * Math.pow(Math.sin(dl / 2), 2);
        return 2 * 6371 * Math.asin(Math.sqrt(h));
    }
}
