package com.shop.application.auth.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "login_logs")
@Getter
@Setter
@NoArgsConstructor
public class LoginLog {

    public enum Step { PASSWORD, PIN }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "admin_id")
    private Long adminId;

    private String email;

    @Column(nullable = false)
    private String ip;

    @Column(nullable = false)
    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    private Step step;

    @Column(nullable = false)
    private boolean success;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public static LoginLog of(Long adminId, String email, String ip, Step step, boolean success, Instant at) {
        LoginLog l = new LoginLog();
        l.adminId = adminId;
        l.email = email;
        l.ip = ip;
        l.step = step;
        l.success = success;
        l.createdAt = at;
        return l;
    }
}
