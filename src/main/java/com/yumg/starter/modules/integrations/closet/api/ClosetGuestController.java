package com.yumg.starter.modules.integrations.closet.api;

import com.yumg.starter.modules.integrations.closet.api.dto.ClosetGuestRequests;
import com.yumg.starter.modules.integrations.closet.application.ClosetGuestService;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Fish Closet guest experience. Reading needs read; switches, showcase accounts and blocks need write; publishing a snapshot and
 * switching the live version need their own publish permission. Visit records carry IP addresses, so they are never cached.
 */
@RestController
@ConditionalOnProperty(prefix = "app.integrations.closet", name = "enabled", havingValue = "true")
@RequestMapping("/api/v1/closet/guest")
public class ClosetGuestController {
    private final ClosetGuestService guest;
    public ClosetGuestController(ClosetGuestService guest) { this.guest = guest; }

    private static ResponseEntity<JsonNode> noStore(JsonNode body) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body); }

    @GetMapping("/settings") @PreAuthorize("hasAuthority('closet:guest:read')")
    public JsonNode settings() { return guest.settings(); }

    @PutMapping("/settings") @PreAuthorize("hasAuthority('closet:guest:write')")
    public JsonNode putSettings(@RequestBody ObjectNode request) { return guest.putSettings(request); }

    @GetMapping("/showcases") @PreAuthorize("hasAuthority('closet:guest:read')")
    public JsonNode showcases() { return guest.showcases(); }

    @PutMapping("/showcases/{variant}/account") @PreAuthorize("hasAuthority('closet:guest:write')")
    public JsonNode bind(@PathVariable String variant, @Valid @RequestBody ClosetGuestRequests.Bind request) { return guest.bind(variant, request); }

    @DeleteMapping("/showcases/{variant}/account") @PreAuthorize("hasAuthority('closet:guest:write')")
    public ResponseEntity<Void> unbind(@PathVariable String variant) { guest.unbind(variant); return ResponseEntity.noContent().build(); }

    @PostMapping("/preview") @PreAuthorize("hasAuthority('closet:guest:read')")
    public ResponseEntity<JsonNode> preview() { return noStore(guest.preview()); }

    @GetMapping("/preview/{draftId}/media/{file}") @PreAuthorize("hasAuthority('closet:guest:read')")
    public ResponseEntity<byte[]> previewMedia(@PathVariable String draftId, @PathVariable String file) {
        return ClosetRawImages.response(guest.previewMedia(draftId, file));
    }

    @PostMapping("/publish") @PreAuthorize("hasAuthority('closet:guest:publish')")
    public JsonNode publish() { return guest.publish(); }

    @GetMapping("/snapshots") @PreAuthorize("hasAuthority('closet:guest:read')")
    public JsonNode snapshots() { return guest.snapshots(); }

    @PostMapping("/snapshots/{version}/activate") @PreAuthorize("hasAuthority('closet:guest:publish')")
    public JsonNode activate(@PathVariable String version) { return guest.activate(version); }

    @GetMapping("/stats/overview") @PreAuthorize("hasAuthority('closet:guest:read')")
    public JsonNode overview(@RequestParam MultiValueMap<String, String> query) { return guest.overview(query); }

    @GetMapping("/stats/trend") @PreAuthorize("hasAuthority('closet:guest:read')")
    public JsonNode trend(@RequestParam MultiValueMap<String, String> query) { return guest.trend(query); }

    @GetMapping("/stats/breakdown") @PreAuthorize("hasAuthority('closet:guest:read')")
    public JsonNode breakdown(@RequestParam MultiValueMap<String, String> query) { return guest.breakdown(query); }

    @GetMapping("/visitors") @PreAuthorize("hasAuthority('closet:guest:read')")
    public ResponseEntity<JsonNode> visitors(@RequestParam MultiValueMap<String, String> query) { return noStore(guest.visitors(query)); }

    @GetMapping("/visitors/{visitorId}/events") @PreAuthorize("hasAuthority('closet:guest:read')")
    public ResponseEntity<JsonNode> visitorEvents(@PathVariable String visitorId) { return noStore(guest.visitorEvents(visitorId)); }

    @GetMapping("/ips") @PreAuthorize("hasAuthority('closet:guest:read')")
    public ResponseEntity<JsonNode> ips(@RequestParam MultiValueMap<String, String> query) { return noStore(guest.ips(query)); }

    @GetMapping("/blocks") @PreAuthorize("hasAuthority('closet:guest:read')")
    public ResponseEntity<JsonNode> blocks() { return noStore(guest.blocks()); }

    @PostMapping("/blocks") @PreAuthorize("hasAuthority('closet:guest:write')")
    public ResponseEntity<JsonNode> addBlock(@Valid @RequestBody ClosetGuestRequests.Block request) {
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(guest.addBlock(request));
    }

    @DeleteMapping("/blocks/{id}") @PreAuthorize("hasAuthority('closet:guest:write')")
    public ResponseEntity<Void> deleteBlock(@PathVariable String id) { guest.deleteBlock(id); return ResponseEntity.noContent().build(); }
}
