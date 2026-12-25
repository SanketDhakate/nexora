package com.infralio.platform.identity;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public final class AuthDtos {
    private AuthDtos() {}

    public record RegisterRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(min = 10, max = 128, message = "must be 10-128 characters") String password,
            @NotBlank @Size(max = 120) String displayName) {}

    public record LoginRequest(@NotBlank @Email String email, @NotBlank String password, @Size(max = 32) String totpCode) {}
    public record RefreshRequest(@NotBlank String refreshToken) {}
    public record ForgotPasswordRequest(@NotBlank @Email String email) {}
    public record ResetPasswordRequest(@NotBlank String token,
            @NotBlank @Size(min = 10, max = 128, message = "must be 10-128 characters") String newPassword) {}

    public record UserView(UUID id, String email, String displayName) {}
    public record AuthResponse(String accessToken, String refreshToken, long expiresInSeconds, UserView user) {}
}
