package com.shieldpay.fraud.graphanalysis.adapter.in.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;

class UpkeepJobTest {

    private final List<String> ran = new ArrayList<>();
    private final Map<String, Runnable> tasks = Map.of("communities", () -> ran.add("communities"), "prune", () -> ran.add("prune"));

    @Test
    void runsOnlyTheNamedTask() {
        new UpkeepJob(tasks, "prune").run(new DefaultApplicationArguments());

        assertThat(ran).containsExactly("prune");
    }

    @Test
    void anUnknownTaskStopsTheStartBeforeAnythingRuns() {
        assertThatThrownBy(() -> new UpkeepJob(tasks, "compact")).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("compact");
        assertThat(ran).isEmpty();
    }
}
