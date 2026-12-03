package com.yumg.starter.modules.integrations.closet.api;

import com.yumg.starter.modules.integrations.closet.application.ClosetEtaService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/closet/eta")
@ConditionalOnProperty(prefix = "app.integrations.closet", name = "enabled", havingValue = "true")
public class ClosetEtaController {
    private final ClosetEtaService eta;
    public ClosetEtaController(ClosetEtaService eta) { this.eta = eta; }

    @GetMapping @PreAuthorize("hasAuthority('closet:models:read')")
    public JsonNode list() { return eta.list(); }

    @PutMapping("/{kind}/{tier}") @PreAuthorize("hasAuthority('closet:models:write')")
    public JsonNode update(@PathVariable String kind, @PathVariable String tier, @RequestBody JsonNode body) {
        return eta.update(kind, tier, body);
    }

    @PostMapping("/recompute") @PreAuthorize("hasAuthority('closet:models:write')")
    public JsonNode recompute(@RequestBody(required = false) JsonNode body) { return eta.recompute(body); }
}
