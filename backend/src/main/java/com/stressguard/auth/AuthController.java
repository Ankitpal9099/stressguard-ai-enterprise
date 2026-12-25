package com.stressguard.auth;

import com.stressguard.auth.AuthDtos.ActivateRequest;
import com.stressguard.auth.AuthDtos.AuthResponse;
import com.stressguard.auth.AuthDtos.ChangePasswordRequest;
import com.stressguard.auth.AuthDtos.LoginRequest;
import com.stressguard.auth.AuthDtos.MeResponse;
import com.stressguard.auth.AuthDtos.RegisterRequest;
import com.stressguard.auth.AuthDtos.TokenRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Authentication")
public class AuthController {

    private final AuthService service;

    public AuthController(AuthService service) {
        this.service = service;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    @SecurityRequirements
    @Operation(summary = "Create an account: an individual (personal space) or a new organisation (you become its Org Admin)")
    public AuthResponse register(@Valid @RequestBody RegisterRequest request) {
        return service.register(request);
    }

    @PostMapping("/login")
    @SecurityRequirements
    @Operation(summary = "Sign in with e-mail and password")
    public AuthResponse login(@Valid @RequestBody LoginRequest request) {
        return service.login(request);
    }

    @PostMapping("/refresh")
    @SecurityRequirements
    @Operation(summary = "Exchange a refresh token for a new pair. The old refresh token stops working; using it twice ends the session.")
    public AuthResponse refresh(@Valid @RequestBody TokenRequest request) {
        return service.refresh(request.refreshToken());
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @SecurityRequirements
    @Operation(summary = "End the login session of a refresh token")
    public void logout(@Valid @RequestBody TokenRequest request) {
        service.logout(request.refreshToken());
    }

    @PostMapping("/activate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @SecurityRequirements
    @Operation(summary = "Finish an invitation: choose your password with the activation token")
    public void activate(@Valid @RequestBody ActivateRequest request) {
        service.activate(request);
    }

    @PostMapping("/change-password")
    @Operation(summary = "Change your password. Every other session ends; you get a fresh token pair.")
    public AuthResponse changePassword(@Valid @RequestBody ChangePasswordRequest request) {
        return service.changePassword(request);
    }

    @GetMapping("/me")
    @Operation(summary = "Who am I, and what am I allowed to do")
    public MeResponse me() {
        return service.me();
    }
}
