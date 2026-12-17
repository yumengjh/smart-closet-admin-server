package com.yumg.starter.modules.integrations.closet.api;

import com.yumg.starter.modules.integrations.closet.api.dto.ClosetAnnouncementRequests;
import com.yumg.starter.modules.integrations.closet.application.ClosetAnnouncementService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.io.IOException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Fish Closet announcements: list, edit, test, publish, withdraw, image, stats, audience estimate and slot settings.
 * Publishing, withdrawing and deleting need their own permission; everything else that changes data needs write.
 */
@RestController
@ConditionalOnProperty(prefix = "app.integrations.closet", name = "enabled", havingValue = "true")
@RequestMapping("/api/v1/closet/announcements")
public class ClosetAnnouncementController {
    /** The upstream accepts 2MB; the same limit here keeps oversized bodies out of memory. */
    static final int IMAGE_LIMIT = 2 * 1024 * 1024;
    private final ClosetAnnouncementService announcements;
    public ClosetAnnouncementController(ClosetAnnouncementService announcements) { this.announcements = announcements; }

    @GetMapping @PreAuthorize("hasAuthority('closet:announcement:read')")
    public JsonNode list(@RequestParam MultiValueMap<String, String> query) { return announcements.list(query); }

    @PostMapping @PreAuthorize("hasAuthority('closet:announcement:write')")
    public ResponseEntity<JsonNode> create(@RequestBody ObjectNode request) {
        return ResponseEntity.status(201).body(announcements.create(request));
    }

    @GetMapping("/slots") @PreAuthorize("hasAuthority('closet:announcement:read')")
    public JsonNode slots() { return announcements.slots(); }

    @PutMapping("/slots/{slot}") @PreAuthorize("hasAuthority('closet:announcement:write')")
    public JsonNode putSlot(@PathVariable String slot, @Valid @RequestBody ClosetAnnouncementRequests.Slot request) {
        return announcements.putSlot(slot, request);
    }

    @PostMapping("/audience-count") @PreAuthorize("hasAuthority('closet:announcement:read')")
    public JsonNode audienceCount(@Valid @RequestBody ClosetAnnouncementRequests.AudienceCount request) { return announcements.audienceCount(request); }

    @GetMapping("/{id}") @PreAuthorize("hasAuthority('closet:announcement:read')")
    public JsonNode get(@PathVariable String id) { return announcements.get(id); }

    @PatchMapping("/{id}") @PreAuthorize("hasAuthority('closet:announcement:write')")
    public JsonNode edit(@PathVariable String id, @RequestBody ObjectNode request) { return announcements.edit(id, request); }

    @PostMapping("/{id}/test") @PreAuthorize("hasAuthority('closet:announcement:write')")
    public JsonNode test(@PathVariable String id, @Valid @RequestBody ClosetAnnouncementRequests.Revision request) { return announcements.test(id, request); }

    @PostMapping("/{id}/publish") @PreAuthorize("hasAuthority('closet:announcement:publish')")
    public JsonNode publish(@PathVariable String id, @Valid @RequestBody ClosetAnnouncementRequests.Revision request) { return announcements.publish(id, request); }

    @PostMapping("/{id}/withdraw") @PreAuthorize("hasAuthority('closet:announcement:publish')")
    public JsonNode withdraw(@PathVariable String id, @Valid @RequestBody ClosetAnnouncementRequests.Withdraw request) { return announcements.withdraw(id, request); }

    @DeleteMapping("/{id}") @PreAuthorize("hasAuthority('closet:announcement:publish')")
    public ResponseEntity<Void> delete(@PathVariable String id) { announcements.delete(id); return ResponseEntity.noContent().build(); }

    @GetMapping("/{id}/stats") @PreAuthorize("hasAuthority('closet:announcement:read')")
    public JsonNode stats(@PathVariable String id, @RequestParam MultiValueMap<String, String> query) { return announcements.stats(id, query); }

    @GetMapping("/{id}/image") @PreAuthorize("hasAuthority('closet:announcement:read')")
    public ResponseEntity<byte[]> image(@PathVariable String id) { return ClosetRawImages.response(announcements.image(id)); }

    @PutMapping("/{id}/image") @PreAuthorize("hasAuthority('closet:announcement:write')")
    public JsonNode uploadImage(@PathVariable String id, HttpServletRequest request) throws IOException {
        var upload = ClosetRawImages.read(request, IMAGE_LIMIT);
        return announcements.uploadImage(id, upload.bytes(), upload.type());
    }

    @DeleteMapping("/{id}/image") @PreAuthorize("hasAuthority('closet:announcement:write')")
    public JsonNode removeImage(@PathVariable String id) { return announcements.removeImage(id); }
}
