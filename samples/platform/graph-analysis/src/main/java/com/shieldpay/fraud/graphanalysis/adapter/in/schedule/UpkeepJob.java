package com.shieldpay.fraud.graphanalysis.adapter.in.schedule;

import java.util.Map;
import java.util.Objects;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;

/**
 * Runs one upkeep task and returns: the Kubernetes CronJob of each task starts the image with the profile {@code upkeep}
 * (samples/kubernetes/base/graph-upkeep.yaml). One run per cell at a time, instead of one per pod (Day 14).
 */
public final class UpkeepJob implements ApplicationRunner {

    private final Map<String, Runnable> tasks;
    private final String task;

    public UpkeepJob(Map<String, Runnable> tasks, String task) {
        this.tasks = Map.copyOf(tasks);
        this.task = Objects.requireNonNull(task, "task");
        if (!this.tasks.containsKey(task)) {
            throw new IllegalArgumentException("unknown upkeep task '" + task + "', known: " + this.tasks.keySet());
        }
    }

    @Override
    public void run(ApplicationArguments arguments) {
        tasks.get(task).run();
    }
}
