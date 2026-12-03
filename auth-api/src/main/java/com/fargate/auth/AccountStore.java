package com.fargate.auth;

import java.util.List;
import java.util.Map;

// Almacenamiento de cuentas, implementado con SQLite (local) y DynamoDB (AWS).
public interface AccountStore {
    // Devuelve false si el usuario ya existe.
    boolean create(Account account) throws Exception;

    Account find(String username) throws Exception;

    List<Map<String, Object>> list() throws Exception;

    boolean delete(String username) throws Exception;

    String description();

    record Account(String username, String passwordHash, String salt, String createdAt) {
        Map<String, Object> publicView() {
            return Map.of("username", username, "created_at", createdAt);
        }
    }
}
