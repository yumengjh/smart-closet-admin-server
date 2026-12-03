package com.yumg.starter.modules.integrations.closet.application;

import com.yumg.starter.common.api.ApiException;
import com.yumg.starter.modules.integrations.closet.infrastructure.ClosetManagementClient;
import com.yumg.starter.modules.security.application.AuditService;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

@Service
@ConditionalOnProperty(prefix = "app.integrations.closet", name = "enabled", havingValue = "true")
public class ClosetEtaService {
    private static final Set<String> KINDS = Set.of("RENDER_OOTD", "RENDER_BASELINE", "CREATION", "REALTIME_START");
    private static final Set<String> TIERS = Set.of("STANDARD", "PREMIUM");
    private final ClosetManagementClient client;
    private final AuditService audit;
    public ClosetEtaService(ClosetManagementClient client, AuditService audit) { this.client = client; this.audit = audit; }

    public JsonNode list() { return client.get("/eta", Map.of()); }
    public JsonNode update(String kind, String tier, JsonNode body) {
        if (!KINDS.contains(kind) || !TIERS.contains(tier)) throw ApiException.invalidParameter();
        String target = kind + ":" + tier;
        return audited("CLOSET_ETA_UPDATE", target, () -> client.put("/eta/" + kind + "/" + tier, body));
    }
    public JsonNode recompute(JsonNode body) {
        return audited("CLOSET_ETA_RECOMPUTE", "eta", () -> client.post("/eta/recompute", body));
    }
    private JsonNode audited(String action, String target, Supplier<JsonNode> call) {
        try {
            JsonNode result = call.get();
            audit.event(action, "ClosetEta", target, "SUCCESS", "{}");
            return result;
        } catch (ApiException e) {
            audit.event(action, "ClosetEta", target, "FAILURE", "{\"errorCode\":\"" + e.error().name() + "\"}");
            throw e;
        } catch (RuntimeException e) {
            audit.event(action, "ClosetEta", target, "FAILURE", "{\"errorCode\":\"CLOSET_SERVICE_UNAVAILABLE\"}");
            throw ApiException.closetServiceUnavailable();
        }
    }
}
