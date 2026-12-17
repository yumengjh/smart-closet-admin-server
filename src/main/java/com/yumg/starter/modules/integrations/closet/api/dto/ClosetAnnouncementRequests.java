package com.yumg.starter.modules.integrations.closet.api.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

/**
 * Bodies for Fish Closet announcements (smart-closet-server docs/design/2026-12-17-公告：投放位置、曝光与阅读统计设计.md §8).
 * The announcement fields themselves (create and patch) are whitelisted and size-checked in ClosetAnnouncementService because
 * a patch must tell an absent field from an explicit null.
 */
public final class ClosetAnnouncementRequests {
    private ClosetAnnouncementRequests() {}

    public record Revision(@NotNull @Min(0) Long revision) {}

    public record Withdraw(@NotNull @Min(0) Long revision, Boolean removeFromInbox) {}

    public record Slot(@NotNull @Min(0) Long revision, @NotNull Boolean enabled, @NotNull @Min(0) @Max(100) Integer maxItems,
                       @NotNull @Pattern(regexp = "ONCE|DAILY|EVERY_OPEN|UNTIL_CLOSED") String defaultFrequency,
                       @Size(max = 200) String note) {}

    /** The audience is passed through as written: unknown condition types are the upstream's call, not this platform's. */
    public record AudienceCount(@NotNull JsonNode audience) {}
}
