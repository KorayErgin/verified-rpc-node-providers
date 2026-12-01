package com.example.custody.auth.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(uniqueConstraints = @UniqueConstraint(columnNames = "client_id"))
public class ServiceClient {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "client_id", nullable = false, length = 120)
    private String clientId;
    @Column(nullable = false, length = 100)
    private String secretHash;
    @Column(nullable = false, length = 2000)
    private String scopes;
    private boolean enabled = true;

    public ServiceClient(String clientId, String secretHash, String scopes) {
        this.clientId = clientId;
        this.secretHash = secretHash;
        this.scopes = scopes;
    }
}
