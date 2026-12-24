package com.shop.application.auth.controller;

import com.shop.application.auth.service.AdminSecurityGuardService;
import com.shop.common.ApiException;
import com.shop.config.security.AdminPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Admin security management: view/block/unblock IPs and force log out all sessions. */
@Tag(name = "Admin security")
@RestController
@RequestMapping("/api/admin/security")
@RequiredArgsConstructor
public class AdminSecurityController {

    private final AdminSecurityGuardService securityGuard;

    public record SecurityStatus(List<String> blockedIps) {
    }

    public record BlockIpRequest(@NotBlank @Size(max = 64) String ip, @Size(max = 120) String reason) {
    }

    public record ForceLogoutResult(int sessionsRevoked) {
    }

    @Operation(summary = "List currently blocked admin IPs")
    @GetMapping("/status")
    public SecurityStatus status() {
        return new SecurityStatus(securityGuard.listBlockedIps());
    }

    @Operation(summary = "Block an IP address from accessing /api/admin/**")
    @PostMapping("/block-ip")
    public SecurityStatus blockIp(@Valid @RequestBody BlockIpRequest req,
                                  @AuthenticationPrincipal AdminPrincipal admin) {
        String ip = req.ip().trim();
        if (!ip.matches("[0-9a-fA-F:.]{3,64}")) {
            throw ApiException.badRequest("INVALID_IP", "Enter a valid IPv4 or IPv6 address");
        }
        securityGuard.blockIp(ip, req.reason() == null ? "Blocked from Admin Settings" : req.reason(), admin.actorLabel());
        return status();
    }

    @Operation(summary = "Unblock a previously blocked IP address")
    @DeleteMapping("/block-ip")
    public SecurityStatus unblockIp(@RequestParam("ip") String ip,
                                    @AuthenticationPrincipal AdminPrincipal admin) {
        securityGuard.unblockIp(ip, admin.actorLabel());
        return status();
    }

    @Operation(summary = "Immediately force log out all admin devices")
    @PostMapping("/force-logout")
    public ForceLogoutResult forceLogoutAll(@AuthenticationPrincipal AdminPrincipal admin) {
        int count = securityGuard.forceLogoutAll("Triggered from Admin Settings", admin.actorLabel());
        return new ForceLogoutResult(count);
    }
}
