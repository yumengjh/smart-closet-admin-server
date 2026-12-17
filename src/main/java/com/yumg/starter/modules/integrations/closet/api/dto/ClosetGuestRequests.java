package com.yumg.starter.modules.integrations.closet.api.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Bodies for the Fish Closet guest experience (smart-closet-server docs/design/2026-12-17-游客体验：先逛再注册与展柜账号设计.md).
 * The settings object is checked field by field in ClosetGuestService because it carries a key named {@code try}; the upstream
 * stays the authority on every rule.
 */
public final class ClosetGuestRequests {
    private ClosetGuestRequests() {}

    public record Bind(@NotBlank @Size(max = 80) String username, @NotBlank @Size(max = 200) String password, @NotNull Boolean rightsConfirmed) {
        /** The password never reaches a log line through a stray toString. */
        @Override public String toString() { return "Bind[username=" + username + ", password=***]"; }
    }

    public record Block(@NotBlank @Size(max = 64) @Pattern(regexp = "[0-9a-fA-F:.]+(/[0-9]{1,3})?") String cidr,
                        @NotBlank @Size(max = 200) String reason, @Min(0) Long expiresAtMs) {}
}
