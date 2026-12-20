package com.shieldpay.fraud.rules;

import static com.shieldpay.fraud.rules.RuleLifecycle.Command.*;
import static com.shieldpay.fraud.rules.RuleLifecycle.Role.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shieldpay.fraud.rules.RuleLifecycle.Command;
import com.shieldpay.fraud.rules.RuleLifecycle.State;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

class LifecycleTest {

    private static final Instant T0 = Instant.parse("2026-12-20T09:00:00Z");

    private static RuleLifecycle reviewed(boolean emergency) {
        return RuleLifecycle.draft("ana", emergency).apply(SUBMIT, "ana", RULE_ANALYST, T0).apply(REVIEW, "max", RULE_MANAGER, T0);
    }

    @Test
    void theNormalPathNeedsThreePeopleAndSevenDays() {
        RuleLifecycle approved = reviewed(false).apply(APPROVE, "dee", RISK_DIRECTOR, T0);
        assertThatThrownBy(() -> approved.apply(ACTIVATE, "scheduler", SYSTEM, T0.plus(Duration.ofDays(7)).minusMillis(1))).hasMessageContaining("shadow period");
        RuleLifecycle active = approved.apply(ACTIVATE, "scheduler", SYSTEM, T0.plus(Duration.ofDays(7)));
        assertThat(active.state()).isEqualTo(State.ACTIVE);
        assertThat(active.apply(DEPRECATE, "max", RULE_MANAGER, T0).apply(RETIRE, "scheduler", SYSTEM, T0).state()).isEqualTo(State.RETIRED);
    }

    @Test
    void nobodyChecksTheirOwnWork() {
        RuleLifecycle submitted = RuleLifecycle.draft("ana", false).apply(SUBMIT, "ana", RULE_ANALYST, T0);
        assertThatThrownBy(() -> submitted.apply(REVIEW, "ana", RULE_MANAGER, T0)).hasMessageContaining("author");
        assertThatThrownBy(() -> submitted.apply(APPROVE, "dee", RISK_DIRECTOR, T0)).hasMessageContaining("review has not passed");
        assertThatThrownBy(() -> reviewed(false).apply(APPROVE, "max", RISK_DIRECTOR, T0)).hasMessageContaining("third person");
        assertThatThrownBy(() -> reviewed(false).apply(APPROVE, "ana", RISK_DIRECTOR, T0)).hasMessageContaining("third person");
        assertThatThrownBy(() -> submitted.apply(REVIEW, "max", RULE_ANALYST, T0)).hasMessageContaining("needs the role");
    }

    @Test
    void aRejectedRuleLosesItsReview() {
        RuleLifecycle draft = reviewed(false).apply(REJECT, "max", RULE_MANAGER, T0);
        assertThat(draft.state()).isEqualTo(State.DRAFT);
        assertThatThrownBy(() -> draft.apply(SUBMIT, "ana", RULE_ANALYST, T0).apply(APPROVE, "dee", RISK_DIRECTOR, T0)).hasMessageContaining("review has not passed");
    }

    @Test
    void anEmergencyRuleSkipsOnlyTheShadowPeriod() {
        assertThat(reviewed(true).apply(APPROVE, "dee", RISK_DIRECTOR, T0).apply(ACTIVATE, "scheduler", SYSTEM, T0).state()).isEqualTo(State.ACTIVE);
        assertThatThrownBy(() -> reviewed(true).apply(APPROVE, "max", RISK_DIRECTOR, T0)).hasMessageContaining("third person");
    }

    @Test
    void theCodeMatchesTheConfiguration() throws Exception {
        JsonNode life = new YAMLMapper().readTree(Files.readString(Sample.ROOT.resolve("configs/rules/lifecycle.yaml")));
        Map<String, Command> names = Map.of("SubmitRuleForReview", SUBMIT, "RejectRule", REJECT, "ReviewRule", REVIEW, "ApproveRule", APPROVE, "ActivateRule", ACTIVATE, "DeprecateRule", DEPRECATE, "RetireRule", RETIRE);
        assertThat(life.get("transitions")).hasSize(names.size());
        for (JsonNode t : life.get("transitions")) {
            Command c = names.get(t.get("command").asString());
            assertThat(RuleLifecycle.FROM.get(c).name()).isEqualToIgnoringCase(t.get("from").asString());
            assertThat(RuleLifecycle.TO.get(c).name()).isEqualToIgnoringCase(t.get("to").asString());
            assertThat(RuleLifecycle.ACTOR.get(c).name().replace('_', '-')).isEqualToIgnoringCase(t.get("actor").asString());
        }
        assertThat(life.get("shadow").get("min_days").asLong()).isEqualTo(RuleLifecycle.SHADOW_PERIOD.toDays());
    }

    @Test
    void everyFieldOfTheConfigurationHasAResolver() throws Exception {
        JsonNode fields = new YAMLMapper().readTree(Files.readString(Sample.ROOT.resolve("configs/rules/fields.yaml"))).get("fields");
        Set<String> paths = StreamSupport.stream(fields.spliterator(), false).map(f -> f.get("path").asString()).collect(Collectors.toSet());
        assertThat(Fields.paths()).isEqualTo(paths);
    }
}
