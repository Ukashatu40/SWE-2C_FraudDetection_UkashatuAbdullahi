package com.shieldpay.fraud.gateway.adapter.in.http;

import com.shieldpay.fraud.gateway.application.TightenLimits;
import java.util.Map;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** Webhook for Alertmanager. The port is not public, and the mesh lets only Alertmanager call this path. */
@RestController
public class AlertController {

    private final TightenLimits useCase;

    public AlertController(TightenLimits useCase) {
        this.useCase = useCase;
    }

    @PostMapping("/internal/alerts")
    Map<String, Integer> alerts(@RequestBody JsonNode message) {
        int used = 0;
        for (JsonNode a : message.path("alerts")) {
            if (useCase.onAlert(a.at("/labels/alertname").asString(""), a.at("/labels/client_id").asString(""), a.path("status").asString("").equals("firing"))) {
                used++;
            }
        }
        return Map.of("used", used);
    }
}
