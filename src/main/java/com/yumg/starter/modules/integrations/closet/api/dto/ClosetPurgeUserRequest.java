package com.yumg.starter.modules.integrations.closet.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** The username typed once more; the closet compares it with the path. */
public record ClosetPurgeUserRequest(@NotBlank @Size(max = 80) String confirm) {}
