package com.shieldpay.fraud.graphanalysis.adapter.in.kafka;

import java.util.ArrayList;
import java.util.List;
import org.springframework.context.SmartLifecycle;

/** Runs each consumer in its own thread. */
public final class GraphConsumers implements SmartLifecycle {

    private final List<GraphConsumer<?>> consumers;
    private final List<Thread> threads = new ArrayList<>();

    public GraphConsumers(List<GraphConsumer<?>> consumers) {
        this.consumers = consumers;
    }

    @Override
    public void start() {
        consumers.forEach(c -> threads.add(Thread.ofPlatform().name("graph-consumer-" + threads.size()).start(c)));
    }

    @Override
    public void stop() {
        consumers.forEach(GraphConsumer::stop);
        for (Thread t : threads) {
            try {
                t.join(20_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        threads.clear();
    }

    /** False as soon as one consumer has died, so that the liveness check can restart the pod. */
    @Override
    public boolean isRunning() {
        return !threads.isEmpty() && threads.stream().allMatch(Thread::isAlive);
    }
}
