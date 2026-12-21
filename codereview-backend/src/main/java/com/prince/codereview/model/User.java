package com.prince.codereview.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import java.time.LocalDateTime;

@Entity
@Table(name = "users", uniqueConstraints = {
        @UniqueConstraint(name = "uk_users_email_normalized", columnNames = "email_normalized"),
        @UniqueConstraint(name = "uk_users_github_user_id", columnNames = "github_user_id")
})
@Getter
@Setter
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true)
    private String githubUsername;

    @Column(nullable = false)
    private String email;

    @Column(name = "email_normalized", length = 320)
    private String emailNormalized;

    @Column(name = "password_hash", length = 100)
    private String passwordHash;

    @Column(name = "github_user_id")
    private Long githubUserId;

    @Column(length = 2048)
    private String encryptedPat;

    @Version
    @Column(nullable = false, columnDefinition = "bigint default 0")
    private Long version;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }
}
