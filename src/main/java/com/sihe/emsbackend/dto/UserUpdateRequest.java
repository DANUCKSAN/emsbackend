package com.sihe.emsbackend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UserUpdateRequest(
        @NotBlank @Size(max = 100) String firstName,
        @NotBlank @Size(max = 100) String lastName,
        @NotBlank @Size(max = 100) String nickname,
        @NotBlank @Size(max = 30) String phone,
        @NotBlank @Size(max = 30) String gender
) {}
