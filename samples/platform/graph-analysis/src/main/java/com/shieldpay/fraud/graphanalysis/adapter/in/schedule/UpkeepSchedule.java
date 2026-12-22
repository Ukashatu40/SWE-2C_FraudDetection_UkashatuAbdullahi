package com.shieldpay.fraud.graphanalysis.adapter.in.schedule;

import com.shieldpay.fraud.graphanalysis.application.GraphUpkeep;
import org.springframework.scheduling.annotation.Scheduled;

/** Only one pod may run these jobs, so this schedule is for a single local process. In a cluster they are CronJobs that start the
 * same image with the profile upkeep ({@link UpkeepJob}, samples/kubernetes/base/graph-upkeep.yaml). */
public final class UpkeepSchedule {

    private final GraphUpkeep upkeep;
    private final GraphUpkeep.Archive archive;

    public UpkeepSchedule(GraphUpkeep upkeep, GraphUpkeep.Archive archive) {
        this.upkeep = upkeep;
        this.archive = archive;
    }

    @Scheduled(cron = "${graph-analysis.communities-schedule}")
    void communities() {
        upkeep.refreshCommunities();
    }

    @Scheduled(cron = "${graph-analysis.prune-schedule}")
    void prune() {
        upkeep.prune(archive);
    }
}
