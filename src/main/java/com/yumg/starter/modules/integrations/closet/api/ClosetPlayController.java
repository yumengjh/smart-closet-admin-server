package com.yumg.starter.modules.integrations.closet.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.yumg.starter.common.api.ApiException;
import com.yumg.starter.modules.integrations.closet.application.ClosetTryContentService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import static com.yumg.starter.modules.integrations.closet.api.ClosetLookController.KEY;
import static com.yumg.starter.modules.integrations.closet.api.ClosetLookController.LINE;
import static com.yumg.starter.modules.integrations.closet.application.ClosetTryContentService.IMAGE_LIMIT;
import static com.yumg.starter.modules.integrations.closet.application.ClosetTryContentService.PLAY;
import static com.yumg.starter.modules.integrations.closet.application.ClosetTryContentService.PLAYS;
import static com.yumg.starter.modules.integrations.closet.application.ClosetTryContentService.PLAY_CATEGORIES;

/**
 * Mirror plays for live try-on (design 2026-12-22, section 7). Exact length and state rules belong to Fish
 * Closet; the gateway only allowlists fields, enums and identifiers and keeps generous size ceilings.
 * Prompts are forwarded but never audited.
 */
@RestController
@ConditionalOnProperty(prefix = "app.integrations.closet", name = "enabled", havingValue = "true")
@RequestMapping("/api/v1/closet")
public class ClosetPlayController {
    private final ClosetTryContentService service;
    public ClosetPlayController(ClosetTryContentService service) { this.service = service; }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CategoryCreate(@NotBlank @Pattern(regexp = KEY) String key,
                                 @NotBlank @Size(max = 32) @Pattern(regexp = LINE) String name,
                                 @Min(-1_000_000) @Max(1_000_000) Integer sort) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CategoryEdit(@Size(min = 1, max = 32) @Pattern(regexp = LINE) String name,
                               @Min(-1_000_000) @Max(1_000_000) Integer sort, Boolean enabled) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PlayCreate(@NotBlank @Size(max = 64) @Pattern(regexp = LINE) String name,
                             @NotBlank @Pattern(regexp = KEY) String category,
                             @NotBlank @Size(max = 2000) @Pattern(regexp = LINE) String prompt,
                             @Size(max = 240) @Pattern(regexp = LINE) String hint,
                             Boolean restoreFace, Boolean selfPhoto) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PlayEdit(@Size(min = 1, max = 64) @Pattern(regexp = LINE) String name,
                           @Pattern(regexp = KEY) String category,
                           @Size(min = 1, max = 2000) @Pattern(regexp = LINE) String prompt,
                           @Size(max = 240) @Pattern(regexp = LINE) String hint,
                           Boolean restoreFace, Boolean selfPhoto,
                           @Pattern(regexp = "DRAFT|LISTED|UNLISTED") String status,
                           @Min(-1_000_000) @Max(1_000_000) Integer sort,
                           @Min(0) Long startsAtMs, @Min(0) Long endsAtMs) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Batch(@NotNull @Size(min = 1, max = 200) List<@NotNull UUID> ids,
                        @NotBlank @Pattern(regexp = "LIST|UNLIST|REMOVE") String action) {}

    @GetMapping("/plays/categories") @PreAuthorize("hasAuthority('closet:plays:read')")
    public JsonNode categories() { return service.read(PLAY_CATEGORIES, Map.of()); }

    @PostMapping("/plays/categories") @PreAuthorize("hasAuthority('closet:plays:write')")
    public ResponseEntity<JsonNode> createCategory(@Valid @RequestBody CategoryCreate body) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(service.post(PLAY, "PLAY_CATEGORY_CREATE", body.key(), null, PLAY_CATEGORIES, body));
    }

    @PatchMapping("/plays/categories/{key}") @PreAuthorize("hasAuthority('closet:plays:write')")
    public JsonNode editCategory(@PathVariable String key, @Valid @RequestBody CategoryEdit body) {
        return service.patch(PLAY, "PLAY_CATEGORY_EDIT", key, category(key), body);
    }

    @DeleteMapping("/plays/categories/{key}") @PreAuthorize("hasAuthority('closet:plays:write')")
    public ResponseEntity<Void> removeCategory(@PathVariable String key) {
        service.delete(PLAY, "PLAY_CATEGORY_REMOVE", key, category(key));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/plays") @PreAuthorize("hasAuthority('closet:plays:read')")
    public JsonNode list(@RequestParam(required = false) @Pattern(regexp = "DRAFT|LISTED|UNLISTED") String status,
                         @RequestParam(required = false) @Pattern(regexp = KEY) String category,
                         @RequestParam(required = false) @Size(max = 64) String q,
                         @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "48") int size) {
        var filters = new LinkedHashMap<String, String>();
        filters.put("status", status);
        filters.put("category", category);
        filters.put("q", q);
        return service.page(PLAYS, page, size, filters);
    }

    @PostMapping("/plays") @PreAuthorize("hasAuthority('closet:plays:write')")
    public ResponseEntity<JsonNode> create(@Valid @RequestBody PlayCreate body) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(service.post(PLAY, "PLAY_CREATE", body.category(), null, PLAYS, body));
    }

    @PostMapping("/plays/batch") @PreAuthorize("hasAuthority('closet:plays:write')")
    public JsonNode batch(@Valid @RequestBody Batch body) {
        return service.post(PLAY, "PLAY_BATCH", "plays", body.action() + " " + body.ids().size(), PLAYS + "/batch", body);
    }

    @GetMapping("/plays/stats") @PreAuthorize("hasAuthority('closet:plays:read')")
    public JsonNode stats(@RequestParam(defaultValue = "30") @Min(1) @Max(90) int days) {
        return service.read(PLAYS + "/stats", Map.of("days", Integer.toString(days)));
    }

    @GetMapping("/plays/{id}/cover") @PreAuthorize("hasAuthority('closet:plays:read')")
    public ResponseEntity<byte[]> cover(@PathVariable UUID id) {
        return ClosetRawImages.response(service.image(play(id) + "/cover"));
    }

    @PutMapping("/plays/{id}/cover") @PreAuthorize("hasAuthority('closet:plays:write')")
    public JsonNode uploadCover(@PathVariable UUID id, HttpServletRequest request) throws IOException {
        var upload = ClosetRawImages.read(request, IMAGE_LIMIT);
        return service.putImage(PLAY, "PLAY_COVER_UPLOAD", id.toString(), play(id) + "/cover", upload.bytes(), upload.type());
    }

    @DeleteMapping("/plays/{id}/cover") @PreAuthorize("hasAuthority('closet:plays:write')")
    public JsonNode removeCover(@PathVariable UUID id) {
        return service.deleteWithResponse(PLAY, "PLAY_COVER_REMOVE", id.toString(), play(id) + "/cover");
    }

    @PatchMapping("/plays/{id}") @PreAuthorize("hasAuthority('closet:plays:write')")
    public JsonNode edit(@PathVariable UUID id, @Valid @RequestBody PlayEdit body) {
        return service.patch(PLAY, "PLAY_EDIT", id.toString(), play(id), body);
    }

    @DeleteMapping("/plays/{id}") @PreAuthorize("hasAuthority('closet:plays:write')")
    public ResponseEntity<Void> remove(@PathVariable UUID id) {
        service.delete(PLAY, "PLAY_REMOVE", id.toString(), play(id));
        return ResponseEntity.noContent().build();
    }

    private static String play(UUID id) { return PLAYS + "/" + id; }

    private static String category(String key) {
        if (key == null || !key.matches(KEY)) throw ApiException.invalidParameter();
        return PLAY_CATEGORIES + "/" + key;
    }
}
